package dev.brahmkshatriya.echo.gradle

import dev.brahmkshatriya.wasmtime.gradle.WasmtimeExtensionPlugin
import dev.brahmkshatriya.wasmtime.gradle.WasmtimeExtensionSettings
import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.Configuration
import org.gradle.api.attributes.Category
import org.gradle.api.attributes.LibraryElements
import org.gradle.api.attributes.Usage
import org.gradle.api.attributes.java.TargetJvmEnvironment
import org.gradle.api.file.Directory
import org.gradle.api.problems.Problems
import org.gradle.api.provider.Provider
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.register
import org.gradle.process.ExecOperations
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import javax.inject.Inject

private const val KTOR_WASI_VERSION: String = "3.6.3"

private val KTOR_WASI_SUBSTITUTED_MODULES: List<String> = listOf(
    "ktor-client-core",
    "ktor-client-wasi",
    "ktor-network",
    "ktor-websockets",
    "ktor-http",
    "ktor-http-cio",
    "ktor-io",
    "ktor-utils",
    "ktor-events",
    "ktor-sse",
    "ktor-serialization",
    "ktor-websocket-serialization",
)

private fun wasmtimeSdkVersion(): String =
    WasmtimeExtensionPlugin::class.java.`package`?.implementationVersion ?: "0.4.5"

private fun currentWasmtimeNativeClassifier(): String? {
    val osName = System.getProperty("os.name").lowercase()
    val arch = System.getProperty("os.arch").lowercase()
    val isX64 = arch in setOf("amd64", "x86_64")
    val isArm64 = arch in setOf("aarch64", "arm64")
    return when {
        "linux" in osName -> when {
            isX64 -> "linux-x64"
            isArm64 -> "linux-arm64"
            else -> null
        }
        "mac" in osName || "darwin" in osName -> when {
            isArm64 -> "macos-arm64"
            isX64 -> "macos-x64"
            else -> null
        }
        "win" in osName -> if (isX64) "windows-x64" else null
        else -> null
    }
}

private fun Project.runnerHostClasspath(sdkVersion: String): Configuration =
    configurations.findByName("echoTestRunnerClasspath") ?: configurations.create("echoTestRunnerClasspath") {
        isCanBeConsumed = false
        isCanBeResolved = true
        description = "Classpath containing dev.brahmkshatriya.echo:host for headless echoTest smoke checks."
        attributes {
            attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage::class.java, Usage.JAVA_RUNTIME))
            attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category::class.java, Category.LIBRARY))
            attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements::class.java, LibraryElements.JAR))
            attribute(
                TargetJvmEnvironment.TARGET_JVM_ENVIRONMENT_ATTRIBUTE,
                objects.named(TargetJvmEnvironment::class.java, TargetJvmEnvironment.STANDARD_JVM),
            )
        }
    }.also { config ->
        dependencies.add(config.name, "dev.brahmkshatriya.echo:host:$sdkVersion")
        val classifier = currentWasmtimeNativeClassifier()
        if (classifier != null) {
            dependencies.add(config.name, "dev.brahmkshatriya.wasmtime:lib-jvm:${wasmtimeSdkVersion()}:$classifier")
        }
    }

/**
 * Gradle plugin (`id("dev.brahmkshatriya.echo.wasm")`) for authoring cross-platform sandboxed
 * Kotlin/Wasm-WASI Echo extensions.
 */
@Suppress("UnstableApiUsage")
class EchoWasmExtensionPlugin @Inject constructor(
    private val problems: Problems,
    private val execOperations: ExecOperations,
) : Plugin<Project> {
    override fun apply(project: Project): Unit = with(project) {
        val pluginSdkVersion = echoSdkVersion()
        val projectName = name
        pluginManager.apply("dev.brahmkshatriya.wasmtime.extension")
        pluginManager.apply("org.jetbrains.kotlin.plugin.serialization")

        val echoExt = extensions.create("echoExtensionRepo", EchoWasmExtensionRepo::class.java, objects)
        configureCommonEchoExtensionRepo(echoExt, problems)
        val snapshots = createExtensionSnapshotsProvider(echoExt)

        dependencies.add("commonMainImplementation", "dev.brahmkshatriya.echo:lib:$pluginSdkVersion")
        dependencies.add("commonMainImplementation", "org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
        dependencies.add("commonMainImplementation", "io.ktor:ktor-client-core:$KTOR_WASI_VERSION")
        dependencies.add("commonMainImplementation", "io.ktor:ktor-network:$KTOR_WASI_VERSION")
        dependencies.add("commonTestImplementation", "dev.brahmkshatriya.echo:test:$pluginSdkVersion")
        dependencies.add("commonTestImplementation", "org.jetbrains.kotlin:kotlin-test:2.5.0")
        dependencies.add("commonTestImplementation", "org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")

        configurations.matching { it.name.startsWith("wasmWasi") || it.name.startsWith("wasmtime") }.configureEach {
            resolutionStrategy.dependencySubstitution {
                for (artifact in KTOR_WASI_SUBSTITUTED_MODULES) {
                    substitute(module("io.ktor:$artifact"))
                        .using(module("dev.brahmkshatriya.ktorwasi:$artifact:$KTOR_WASI_VERSION"))
                        .because("Use Wasm/WASI-enabled Ktor artifacts bundled in the Echo Wasmtime host runtime")
                }
            }
        }

        val kmp = extensions.getByType<KotlinMultiplatformExtension>()
        val sourceDirs = objects.fileCollection()
        val assetDirs = defaultEchoAssetDirs()
        afterEvaluate {
            collectEchoUserSourceDirs(kmp, sourceDirs)
        }

        val generateBundle = tasks.register<GenerateEchoBundleTask>("generateEchoBundle") {
            group = "echo"
            description = "Scans @Extension declarations, enforces dual-match against Gradle, and generates EchoBundle + bridge."
            sourceDirectories.from(sourceDirs)
            declaredIds.set(snapshots.map { list -> list.map { it.id } })
            generateWasmBridge.set(true)
            outputCommonDirectory.convention(layout.buildDirectory.dir("generated/echo/common/kotlin"))
            outputWasmDirectory.convention(layout.buildDirectory.dir("generated/echo/wasm/kotlin"))
            outputReportFile.convention(layout.buildDirectory.file("generated/echo/scanned-extensions.txt"))
        }

        configureWasmtimeExtensionDsl(
            wasmtimeExt = extensions.getByType<WasmtimeExtensionSettings>(),
            projectName = projectName,
            echoExt = echoExt,
            snapshots = snapshots,
            generatedWasmDir = generateBundle.flatMap { it.outputWasmDirectory },
            generateTask = generateBundle,
        )

        kmp.sourceSets.named("commonMain") {
            kotlin.srcDir(generateBundle.flatMap { it.outputCommonDirectory })
        }

        tasks.matching { it.name.startsWith("compileKotlin") }.configureEach {
            dependsOn(generateBundle)
        }

        val exportWasmTask = tasks.named("exportWasmtimeExtension")
        val compiledWasmFile = layout.buildDirectory.file("wasmtime/extension/extension.wasm")

        val generateManifest = tasks.register<GenerateEchoManifestTask>("generateEchoManifest") {
            group = "echo"
            description = "Generates Echo extension manifest.json with SHA-256 digests and validated assets."
            dependsOn(exportWasmTask, generateBundle)
            packageId.set(echoExt.packageId)
            packageVersion.set(echoExt.version)
            versionCode.set(echoExt.versionCode)
            runtimeKind.set("wasm")
            minEchoVersion.set(echoExt.minEchoVersion)
            authors.set(echoExt.authors)
            repoUrl.set(echoExt.repoUrl)
            updateUrl.set(echoExt.updateUrl)
            license.set(echoExt.license)
            sharedStorage.set(echoExt.sharedPermissions.storage)
            sharedCredentials.set(echoExt.sharedPermissions.credentials)
            extensionSnapshots.set(snapshots)
            wasmFile.set(compiledWasmFile)
            assetDirectories.from(assetDirs)
            outputManifest.convention(layout.buildDirectory.file("echo/manifest.json"))
        }

        val baseName = snapshots.zip(echoExt.packageId.orElse(projectName)) { list, pkgId ->
            resolvePackageBaseName(pkgId, list.map { it.id }, projectName)
        }
        val archiveFile = layout.buildDirectory.file(
            baseName.zip(echoExt.version.orElse("0.0.0-unspecified")) { base, ver -> "echo/$base-$ver.ewasm" },
        )

        val packageTask = tasks.register<PackageEchoArchiveTask>("echoPackage") {
            group = "echo"
            description = "Packages manifest.json, assets, and compiled extension.wasm into a .ewasm ZIP archive."
            dependsOn(generateManifest, exportWasmTask)
            manifestFile.set(generateManifest.flatMap { it.outputManifest })
            wasmFile.set(compiledWasmFile)
            assetDirectories.from(assetDirs)
            outputArchive.set(archiveFile)
        }

        val runnerCp = runnerHostClasspath(pluginSdkVersion)
        tasks.register<CheckEchoExtensionTask>("echoCheck") {
            group = "verification"
            description = "Validates @Extension IDs against Gradle DSL, assets, manifest.json, and offline Wasm DSL instantiation."
            dependsOn(packageTask, generateManifest, generateBundle)
            manifestFile.set(generateManifest.flatMap { it.outputManifest })
            scanReportFile.set(generateBundle.flatMap { it.outputReportFile })
            echoPackage.set(packageTask.flatMap { it.outputArchive })
            runnerClasspath.from(runnerCp)
        }

        registerEchoDocsTask(pluginSdkVersion)

        tasks.register<EchoTestTask>("echoTest") {
            group = "verification"
            description = "Runs headless Echo host smoke tests against the built .ewasm package (use -PechoTestLive=true for network calls)."
            dependsOn(packageTask)
            echoPackage.set(packageTask.flatMap { it.outputArchive })
            runnerClasspath.from(runnerCp)
            liveMode.set(providers.gradleProperty("echoTestLive").map(String::toBoolean).orElse(false))
            searchQuery.set(providers.gradleProperty("echoTestQuery").orElse("electronic"))
        }

        configureCleanTestLogging()
        configureCleanWasmTestFailures(execOperations, runnerCp)
    }

    private fun Project.configureWasmtimeExtensionDsl(
        wasmtimeExt: WasmtimeExtensionSettings,
        projectName: String,
        echoExt: EchoWasmExtensionRepo,
        snapshots: Provider<List<EchoExtensionSnapshot>>,
        generatedWasmDir: Provider<Directory>,
        generateTask: Any,
    ) {
        wasmtimeExt.extensionId.set(echoExt.packageId.orElse(projectName))
        wasmtimeExt.displayName.set(snapshots.map { list -> list.firstOrNull()?.displayName ?: projectName })
        wasmtimeExt.extensionVersion.set(echoExt.version.orElse("0.0.0-unspecified"))
        wasmtimeExt.contractInterface.set("dev.brahmkshatriya.echo.protocol.EchoWasmBridge")
        wasmtimeExt.capabilities.set(
            snapshots.map { list ->
                buildList {
                    add("Logging")
                    add("HostResources")
                    if (list.any { it.http.isNotEmpty() }) add("Http")
                    if (list.any { it.webSocket.isNotEmpty() }) add("WebSockets")
                    if (list.any { it.tcp.isNotEmpty() }) add("Tcp")
                    if (list.any { it.udp.isNotEmpty() }) add("Udp")
                    if (list.any { it.credentials } || echoExt.sharedPermissions.credentials.get()) {
                        add("Http")
                        add("Credentials")
                    }
                }.distinct()
            },
        )
        wasmtimeExt.compileOnlyDependencies {
            add("dev.brahmkshatriya.ktorwasi:ktor-client-wasi:$KTOR_WASI_VERSION")
            add("dev.brahmkshatriya.ktorwasi:ktor-network:$KTOR_WASI_VERSION")
        }
        wasmtimeExt.generatedSource(generatedWasmDir, generateTask)

        if (!configurations.any { it.name == "wasmtimeExtensionCompiler" }) {
            throw GradleException("dev.brahmkshatriya.wasmtime.extension did not initialize cleanly")
        }
    }
}
