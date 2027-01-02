package dev.brahmkshatriya.echo.gradle

import dev.brahmkshatriya.nanowasm.gradle.NanoWasmExtensionPlugin
import dev.brahmkshatriya.nanowasm.gradle.NanoWasmExtensionSettings
import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.Configuration
import org.gradle.api.attributes.Attribute
import org.gradle.api.attributes.Category
import org.gradle.api.attributes.LibraryElements
import org.gradle.api.attributes.Usage
import org.gradle.api.attributes.java.TargetJvmEnvironment
import org.gradle.api.file.Directory
import org.gradle.api.file.FileCollection
import org.gradle.api.file.RegularFile
import org.gradle.api.problems.Problems
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.TaskProvider
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.register
import org.gradle.process.ExecOperations
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import javax.inject.Inject

internal const val ECHO_EXTENSION_PACKAGE_CATEGORY: String = "echo-extension-package"
internal val ECHO_EXTENSION_PLATFORM_ATTRIBUTE: Attribute<String> = Attribute.of(
    "dev.brahmkshatriya.echo.extension.platform",
    String::class.java,
)

internal data class EchoPlatformPackageTarget(
    val platformKey: String,
    val taskSuffix: String,
    val matchesDriver: (EchoDriverSpec) -> Boolean,
)

internal val ECHO_PLATFORM_PACKAGE_TARGETS: List<EchoPlatformPackageTarget> = listOf(
    EchoPlatformPackageTarget("android", "Android") { spec ->
        spec.platform == "android" || spec.platform.startsWith("android-")
    },
    EchoPlatformPackageTarget("linux-x64", "LinuxX64") { spec ->
        spec.platform == "linux-x64" || spec.platform == "linux"
    },
    EchoPlatformPackageTarget("linux-arm64", "LinuxArm64") { spec ->
        spec.platform == "linux-arm64" || spec.platform == "linux"
    },
    EchoPlatformPackageTarget("windows-x64", "WindowsX64") { spec ->
        spec.platform == "windows-x64" || spec.platform == "windows"
    },
    EchoPlatformPackageTarget("macos-arm64", "MacosArm64") { spec ->
        spec.platform == "macos-arm64" || spec.platform == "macos"
    },
    EchoPlatformPackageTarget("ios", "Ios") { spec ->
        spec.platform == "ios" || spec.platform.startsWith("ios-")
    },
    EchoPlatformPackageTarget("web", "Web") { spec ->
        spec.platform == "web" || spec.kind == "web-js"
    },
)

private const val KTOR_VERSION: String = "3.6.3"
private const val KTOR_WASI_VERSION: String = "3.6.3.1"
private const val KOTLINX_SERIALIZATION_VERSION: String = "1.13.0"
private const val KOTLINX_DATETIME_VERSION: String = "0.9.1"
private const val KOTLINX_DATETIME_ZONEINFO_VERSION: String = "2026f-spi.0.9.1"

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
        pluginManager.apply("dev.brahmkshatriya.nanowasm.extension")
        pluginManager.apply("org.jetbrains.kotlin.plugin.serialization")

        val echoExt = extensions.create("echoExtensionRepo", EchoWasmExtensionRepo::class.java, objects)
        configureCommonEchoExtensionRepo(echoExt, problems)
        val snapshots = createExtensionSnapshotsProvider(echoExt)

        dependencies.add("commonMainImplementation", "dev.brahmkshatriya.echo:lib:$pluginSdkVersion")
        dependencies.add("commonMainImplementation", "org.jetbrains.kotlinx:kotlinx-serialization-json:$KOTLINX_SERIALIZATION_VERSION")
        dependencies.add("commonMainImplementation", "org.jetbrains.kotlinx:kotlinx-datetime:$KOTLINX_DATETIME_VERSION")
        dependencies.add("commonMainImplementation", "io.ktor:ktor-client-core:$KTOR_VERSION")
        dependencies.add("commonMainImplementation", "io.ktor:ktor-network:$KTOR_VERSION")
        dependencies.add("commonTestImplementation", "dev.brahmkshatriya.echo:test:$pluginSdkVersion")
        dependencies.add("commonTestImplementation", "org.jetbrains.kotlin:kotlin-test:2.5.0")
        dependencies.add("commonTestImplementation", "org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
        dependencies.add(
            "wasmWasiTestImplementation",
            "org.jetbrains.kotlinx:kotlinx-datetime-zoneinfo:$KOTLINX_DATETIME_ZONEINFO_VERSION",
        )

        configureKtorWasiSubstitution(KTOR_WASI_VERSION)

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

        configureNanoWasmExtensionDsl(
            nanowasmExt = extensions.getByType<NanoWasmExtensionSettings>(),
            pluginSdkVersion = pluginSdkVersion,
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

        val exportWasmTask = tasks.named("exportNanowasmExtension")
        val compiledWasmFile = layout.buildDirectory.file("nanowasm/extension/extension.wasm")
        val baseName = snapshots.zip(echoExt.packageId.orElse(projectName)) { list, pkgId ->
            resolvePackageBaseName(pkgId, list.map { it.id }, projectName)
        }
        val archiveFile = layout.buildDirectory.file(
            baseName.zip(echoExt.version.orElse("0.0.0-unspecified")) { base, ver -> "echo/$base-$ver.ewasm" },
        )

        val runnerCp = runnerHostClasspath(pluginSdkVersion)

        val universalDriverSpecs = providers.provider {
            echoExt.drivers.specs.values
                .filterNot { it.platform in echoExt.drivers.universalExcludedPlatforms }
                .sortedBy { it.platform }
        }
        val universalBundle = registerFilteredPackageTasks(
            manifestTaskName = "generateEchoManifest",
            manifestDescription = "Generates Echo extension manifest.json with SHA-256 digests and validated assets.",
            manifestOutputPath = "echo/manifest.json",
            packageTaskName = "echoPackage",
            packageDescription = "Packages manifest.json, assets, and compiled extension.wasm into a .ewasm ZIP archive.",
            archiveOutput = archiveFile,
            echoExt = echoExt,
            pluginSdkVersion = pluginSdkVersion,
            snapshots = snapshots,
            exportWasmTask = exportWasmTask,
            generateBundle = generateBundle,
            compiledWasmFile = compiledWasmFile,
            assetDirs = assetDirs,
            driverSpecsProvider = universalDriverSpecs,
            runtimeCp = runnerCp,
        )
        val generateManifest = universalBundle.first
        val packageTask = universalBundle.second

        val portableDriverSpecs = providers.provider {
            echoExt.drivers.specs.values
                .filter { it.kind == "web-js" }
                .sortedBy { it.platform }
        }
        registerFilteredPackageTasks(
            manifestTaskName = "generateEchoManifestPortable",
            manifestDescription = "Generates portable manifest.json (Wasm + Web JS drivers only, without desktop executables).",
            manifestOutputPath = "echo/portable-manifest.json",
            packageTaskName = "echoPackagePortable",
            packageDescription = "Packages a lightweight portable .ewasm (Wasm + Web JS drivers only) for Android, Web, and iOS.",
            archiveOutput = layout.buildDirectory.file(baseName.map { base -> "echo/$base-portable.ewasm" }),
            echoExt = echoExt,
            pluginSdkVersion = pluginSdkVersion,
            snapshots = snapshots,
            exportWasmTask = exportWasmTask,
            generateBundle = generateBundle,
            compiledWasmFile = compiledWasmFile,
            assetDirs = assetDirs,
            driverSpecsProvider = portableDriverSpecs,
            runtimeCp = runnerCp,
        )

        registerPerPlatformPackageVariants(
            echoExt = echoExt,
            pluginSdkVersion = pluginSdkVersion,
            snapshots = snapshots,
            baseName = baseName,
            exportWasmTask = exportWasmTask,
            generateBundle = generateBundle,
            compiledWasmFile = compiledWasmFile,
            assetDirs = assetDirs,
            runtimeCp = runnerCp,
        )

        afterEvaluate {
            wireDriverTaskDependencies(echoExt, generateManifest, packageTask, universalDriverSpecs)
        }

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

    private fun Project.configureNanoWasmExtensionDsl(
        nanowasmExt: NanoWasmExtensionSettings,
        pluginSdkVersion: String,
        projectName: String,
        echoExt: EchoWasmExtensionRepo,
        snapshots: Provider<List<EchoExtensionSnapshot>>,
        generatedWasmDir: Provider<Directory>,
        generateTask: Any,
    ) {
        nanowasmExt.extensionId.set(echoExt.packageId.orElse(projectName))
        nanowasmExt.displayName.set(snapshots.map { list -> list.firstOrNull()?.displayName ?: projectName })
        nanowasmExt.extensionVersion.set(echoExt.version.orElse("0.0.0-unspecified"))
        nanowasmExt.contractInterface.set("dev.brahmkshatriya.echo.protocol.EchoWasmBridge")
        nanowasmExt.capabilities.set(
            snapshots.map { list ->
                buildList {
                    add("Logging")
                    add("HostResources")
                    if (list.any { it.http.isNotEmpty() }) add("Http")
                    if (list.any { it.webSocket.isNotEmpty() }) add("WebSockets")
                    if (list.any { it.tcp.isNotEmpty() }) add("Tcp")
                    if (list.any { it.udp.isNotEmpty() }) add("Udp")
                }.distinct()
            },
        )
        nanowasmExt.compileOnlyDependencies {
            add("dev.brahmkshatriya.echo:lib:$pluginSdkVersion")
            add("org.jetbrains.kotlinx:kotlinx-serialization-json:$KOTLINX_SERIALIZATION_VERSION")
            add("org.jetbrains.kotlinx:kotlinx-datetime:$KOTLINX_DATETIME_VERSION")
            add("org.jetbrains.kotlinx:kotlinx-datetime-zoneinfo:$KOTLINX_DATETIME_ZONEINFO_VERSION")
            add("dev.brahmkshatriya.ktorwasi:ktor-client-wasi:$KTOR_WASI_VERSION")
            add("dev.brahmkshatriya.ktorwasi:ktor-network:$KTOR_WASI_VERSION")
        }
        nanowasmExt.generatedSource(generatedWasmDir, generateTask)

        if (!configurations.any { it.name == "nanowasmExtensionCompiler" }) {
            throw GradleException("${NanoWasmExtensionPlugin::class.java.simpleName} did not initialize cleanly")
        }
    }

    private fun Project.registerFilteredPackageTasks(
        manifestTaskName: String,
        manifestDescription: String,
        manifestOutputPath: String,
        packageTaskName: String,
        packageDescription: String,
        archiveOutput: Provider<RegularFile>,
        echoExt: EchoWasmExtensionRepo,
        pluginSdkVersion: String,
        snapshots: Provider<List<EchoExtensionSnapshot>>,
        exportWasmTask: Any,
        generateBundle: Any,
        compiledWasmFile: Provider<RegularFile>,
        assetDirs: FileCollection,
        driverSpecsProvider: Provider<List<EchoDriverSpec>>,
        runtimeCp: FileCollection,
    ): Pair<TaskProvider<GenerateEchoManifestTask>, TaskProvider<PackageEchoArchiveTask>> {
        val driverFilesProvider = driverSpecsProvider.map { list ->
            list.flatMap { spec -> listOf(spec.sourcePath) + spec.extraFiles.values }.map(::file)
        }
        val driverArchiveEntriesProvider = driverSpecsProvider.map { list ->
            list.flatMap { spec ->
                listOf("${spec.archivePath}\t${spec.sourcePath}") +
                    spec.extraFiles.entries.sortedBy { it.key }.map { (k, v) -> "$k\t$v" }
            }
        }
        val manifestTask = tasks.register<GenerateEchoManifestTask>(manifestTaskName) {
            group = "echo"
            description = manifestDescription
            dependsOn(exportWasmTask, generateBundle)
            packageId.set(echoExt.packageId)
            packageVersion.set(echoExt.version)
            versionCode.set(echoExt.versionCode)
            runtimeKind.set("wasm")
            minEchoVersion.set(echoExt.minEchoVersion)
            sdkVersion.set(pluginSdkVersion)
            authors.set(echoExt.authors)
            repoUrl.set(echoExt.repoUrl)
            updateUrl.set(echoExt.updateUrl)
            license.set(echoExt.license)
            extensionSnapshots.set(snapshots)
            wasmFile.set(compiledWasmFile)
            driverSpecs.set(driverSpecsProvider)
            driverArtifactFiles.from(driverFilesProvider)
            assetDirectories.from(assetDirs)
            runtimeClasspath.from(runtimeCp)
            outputManifest.convention(layout.buildDirectory.file(manifestOutputPath))
        }
        val archiveTask = tasks.register<PackageEchoArchiveTask>(packageTaskName) {
            group = "echo"
            description = packageDescription
            dependsOn(manifestTask, exportWasmTask)
            manifestFile.set(manifestTask.flatMap { it.outputManifest })
            wasmFile.set(compiledWasmFile)
            extraArchiveEntries.set(driverArchiveEntriesProvider)
            extraArchiveFiles.from(driverFilesProvider)
            assetDirectories.from(assetDirs)
            outputArchive.set(archiveOutput)
        }
        return manifestTask to archiveTask
    }

    private fun Project.registerPerPlatformPackageVariants(
        echoExt: EchoWasmExtensionRepo,
        pluginSdkVersion: String,
        snapshots: Provider<List<EchoExtensionSnapshot>>,
        baseName: Provider<String>,
        exportWasmTask: Any,
        generateBundle: Any,
        compiledWasmFile: Provider<RegularFile>,
        assetDirs: FileCollection,
        runtimeCp: FileCollection,
    ) {
        for (target in ECHO_PLATFORM_PACKAGE_TARGETS) {
            val specsProvider = providers.provider {
                echoExt.drivers.specs.values
                    .filter(target.matchesDriver)
                    .sortedBy { it.platform }
            }
            val bundle = registerFilteredPackageTasks(
                manifestTaskName = "generateEchoManifest${target.taskSuffix}",
                manifestDescription = "Generates ${target.platformKey}-only manifest.json containing only matching drivers.",
                manifestOutputPath = "echo/platforms/${target.platformKey}/manifest.json",
                packageTaskName = "echoPackage${target.taskSuffix}",
                packageDescription = "Packages a ${target.platformKey}-specific .ewasm archive containing only matching drivers.",
                archiveOutput = layout.buildDirectory.file(
                    baseName.map { base -> "echo/platforms/${target.platformKey}/$base.ewasm" },
                ),
                echoExt = echoExt,
                pluginSdkVersion = pluginSdkVersion,
                snapshots = snapshots,
                exportWasmTask = exportWasmTask,
                generateBundle = generateBundle,
                compiledWasmFile = compiledWasmFile,
                assetDirs = assetDirs,
                driverSpecsProvider = specsProvider,
                runtimeCp = runtimeCp,
            )
            afterEvaluate {
                wireDriverTaskDependencies(echoExt, bundle.first, bundle.second, specsProvider)
            }
            configurations.create("echoExtensionPackage${target.taskSuffix}") {
                isCanBeConsumed = true
                isCanBeResolved = false
                description = "Platform-specific Echo extension archive (${target.platformKey}) for built-in app bundling."
                attributes {
                    attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category::class.java, ECHO_EXTENSION_PACKAGE_CATEGORY))
                    attribute(ECHO_EXTENSION_PLATFORM_ATTRIBUTE, target.platformKey)
                }
                outgoing.artifact(bundle.second.flatMap { it.outputArchive })
            }
        }
    }

    private fun wireDriverTaskDependencies(
        echoExt: EchoWasmExtensionRepo,
        manifestTask: TaskProvider<GenerateEchoManifestTask>,
        packageTask: TaskProvider<PackageEchoArchiveTask>,
        specsProvider: Provider<List<EchoDriverSpec>>,
    ) {
        val deps = specsProvider.get().flatMap { spec ->
            echoExt.drivers.taskDependencies[spec.platform].orEmpty()
        }
        if (deps.isEmpty()) return
        manifestTask.configure { dependsOn(deps) }
        packageTask.configure { dependsOn(deps) }
    }
}
