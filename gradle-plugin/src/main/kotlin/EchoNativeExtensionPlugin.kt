package dev.brahmkshatriya.echo.gradle

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.problems.Problems
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.TaskProvider
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.register
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.tasks.KotlinNativeCompile
import javax.inject.Inject

internal const val ECHO_NATIVE_ABI_STAMP: String = "echo-0.1.0-kt2.5.0-cmp1.14.0"

private data class DesktopNativePackageTarget(
    val kmpTarget: String,
    val platformKey: String,
    val archiveSlug: String,
    val archiveExt: String,
    val libPrefix: String,
    val libExt: String,
)

private val DESKTOP_NATIVE_PACKAGE_TARGETS = listOf(
    DesktopNativePackageTarget("linuxX64", "linux_x64", "linux-x64", "eso", "lib", "so"),
    DesktopNativePackageTarget("linuxArm64", "linux_arm64", "linux-arm64", "eso", "lib", "so"),
    DesktopNativePackageTarget("mingwX64", "windows_x64", "windows-x64", "edll", "", "dll"),
    DesktopNativePackageTarget("macosArm64", "macos_arm64", "macos-arm64", "edylib", "lib", "dylib"),
)

private val VALID_NATIVE_TARGET_HINT: String =
    "android, android-apk, eapk, android-dex, edex, linux, linuxX64, linuxArm64, windows, mingwX64, macos, macosArm64"

/**
 * Gradle plugin (`id("dev.brahmkshatriya.echo.native")`) for building trusted native Echo
 * extensions compiled against Echo's exact SDK and Compose ABI stamp.
 */
@Suppress("UnstableApiUsage")
class EchoNativeExtensionPlugin @Inject constructor(
    private val problems: Problems,
) : Plugin<Project> {
    override fun apply(project: Project): Unit = with(project) {
        val pluginSdkVersion = echoSdkVersion()
        val projectName = name
        pluginManager.apply("org.jetbrains.kotlin.multiplatform")
        pluginManager.apply("org.jetbrains.kotlin.plugin.serialization")

        val echoExt = extensions.create("echoExtensionRepo", EchoNativeExtensionRepo::class.java, objects)
        configureCommonEchoExtensionRepo(echoExt, problems)
        val snapshots = createExtensionSnapshotsProvider(echoExt)

        val kmp = extensions.getByType<KotlinMultiplatformExtension>()
        kmp.sourceSets.named("commonMain") {
            dependencies {
                implementation("dev.brahmkshatriya.echo:lib:$pluginSdkVersion")
            }
        }
        kmp.sourceSets.named("commonTest") {
            dependencies {
                implementation("dev.brahmkshatriya.echo:test:$pluginSdkVersion")
                implementation("org.jetbrains.kotlin:kotlin-test:2.5.0")
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
            }
        }

        val sourceDirs = objects.fileCollection()
        val assetDirs = defaultEchoAssetDirs()

        val generateBundle = tasks.register<GenerateEchoBundleTask>("generateEchoBundle") {
            group = "echo"
            description = "Scans @Extension declarations and generates GeneratedEchoBundle + native Runtime Loader entries."
            sourceDirectories.from(sourceDirs)
            declaredIds.set(snapshots.map { list -> list.map { it.id } })
            generateWasmBridge.set(false)
            generateNativeEntry.set(true)
            outputCommonDirectory.convention(layout.buildDirectory.dir("generated/echo/common/kotlin"))
            outputNativeDirectory.convention(layout.buildDirectory.dir("generated/echo/native/kotlin"))
            outputReportFile.convention(layout.buildDirectory.file("generated/echo/scanned-extensions.txt"))
        }

        kmp.sourceSets.named("commonMain") {
            kotlin.srcDir(generateBundle.flatMap { it.outputCommonDirectory })
        }
        val nativeEntrySourceSets = setOf(
            "linuxX64Main",
            "linuxArm64Main",
            "mingwX64Main",
            "macosArm64Main",
            "iosArm64Main",
            "iosSimulatorArm64Main",
        )
        kmp.sourceSets.matching { it.name in nativeEntrySourceSets }.configureEach {
            kotlin.srcDir(generateBundle.flatMap { it.outputNativeDirectory })
        }
        tasks.matching { it.name.startsWith("compileKotlin") || it.name == "compileAndroidMain" }.configureEach {
            dependsOn(generateBundle)
        }

        val generateManifest = registerManifestTask(
            taskName = "generateEchoManifest",
            description = "Generates native Echo manifest.json stamped with ABI version $ECHO_NATIVE_ABI_STAMP.",
            generateBundle = generateBundle,
            echoExt = echoExt,
            snapshots = snapshots,
            assetDirs = assetDirs,
            sdkVersion = pluginSdkVersion,
            outputRelativePath = "echo/manifest.json",
        )

        val baseName = snapshots.zip(echoExt.packageId.orElse(projectName)) { list, pkgId ->
            resolvePackageBaseName(pkgId, list.map { it.id }, projectName)
        }

        val echoPackage = tasks.register<DefaultTask>("echoPackage") {
            group = "echo"
            description = "Builds and packages all enabled native Echo extension archives (.eapk, .eso, .edll, .edylib)."
        }
        val echoPackageAllDesktop = tasks.register<DefaultTask>("echoPackageAllDesktop") {
            group = "echo"
            description = "Builds and packages all configured desktop native Echo extension archives (.eso, .edll, .edylib)."
        }

        tasks.register<CheckEchoExtensionTask>("echoCheck") {
            group = "verification"
            description = "Validates @Extension IDs against Gradle DSL, assets, and native manifest.json."
            dependsOn(generateManifest, generateBundle)
            manifestFile.set(generateManifest.flatMap { it.outputManifest })
            scanReportFile.set(generateBundle.flatMap { it.outputReportFile })
        }

        registerEchoDocsTask(pluginSdkVersion)

        gradle.projectsEvaluated {
            collectEchoUserSourceDirs(kmp, sourceDirs)
            val androidTask = configureAndroidPackaging(echoExt, snapshots, generateBundle, assetDirs, baseName, pluginSdkVersion)
            val desktopTasks = configureDesktopPackaging(echoExt, snapshots, generateBundle, assetDirs, baseName, pluginSdkVersion)
            wireUmbrellaPackageTasks(echoExt, echoPackage, echoPackageAllDesktop, androidTask, desktopTasks)
        }

        configureCleanTestLogging()
    }

    private fun Project.configureAndroidPackaging(
        echoExt: EchoNativeExtensionRepo,
        snapshots: Provider<List<EchoExtensionSnapshot>>,
        generateBundle: TaskProvider<GenerateEchoBundleTask>,
        assetDirs: ConfigurableFileCollection,
        baseName: Provider<String>,
        sdkVersion: String,
    ): TaskProvider<PackageEchoArchiveTask>? {
        val bundleClassesTask = tasks.findByName("bundleAndroidMainClassesToRuntimeJar") ?: return null
        val classesJarFile = layout.buildDirectory.file(
            "intermediates/runtime_library_classes_jar/androidMain/bundleAndroidMainClassesToRuntimeJar/classes.jar",
        )
        val signedApkTask = tasks.register<BuildEchoSignedApkTask>("buildEchoSignedApk") {
            group = "echo"
            description = "Compiles DEX and builds a signed Android APK for embedding inside .eapk."
            dependsOn(bundleClassesTask)
            rootDirectory.set(rootProject.layout.projectDirectory)
            classesJar.set(classesJarFile)
            configurations.findByName("androidMainCompileClasspath")?.let { classpathJars.from(it) }
            val resDir = layout.projectDirectory.dir("src/androidMain/res")
            if (resDir.asFile.isDirectory) {
                resDirectory.set(resDir)
            }
            packageId.set(echoExt.packageId)
            versionName.set(echoExt.version.orElse("0.0.0-unspecified"))
            versionCode.set(echoExt.versionCode)
            minSdk.set(echoExt.androidMinSdk)
            targetSdk.set(echoExt.androidTargetSdk)
            keystorePath.set(echoExt.androidKeystoreFile.map { raw -> layout.projectDirectory.file(raw.trim()) })
            keystorePassword.set(echoExt.androidKeystorePassword)
            keyAlias.set(echoExt.androidKeyAlias)
            keyPassword.set(echoExt.androidKeyPassword)
            outputApk.set(layout.buildDirectory.file("echo/android/extension.apk"))
        }

        val apkArchivePath = "artifacts/android/extension.apk"
        val androidManifest = registerManifestTask(
            taskName = "generateEchoManifestAndroid",
            description = "Generates native Android manifest.json with SHA-256 of the embedded signed APK.",
            generateBundle = generateBundle,
            echoExt = echoExt,
            snapshots = snapshots,
            assetDirs = assetDirs,
            sdkVersion = sdkVersion,
            outputRelativePath = "echo/android/manifest.json",
        )
        androidManifest.configure {
            dependsOn(signedApkTask)
            platformArtifactFiles.from(signedApkTask.flatMap { it.outputApk })
            platformArtifactSpecs.add(
                signedApkTask.flatMap { it.outputApk }.map { file ->
                    "android\t$apkArchivePath\t${file.asFile.absolutePath}"
                },
            )
        }

        val archiveFile = layout.buildDirectory.file(
            baseName.zip(echoExt.version.orElse("0.0.0-unspecified")) { base, ver -> "echo/$base-$ver.eapk" },
        )
        return tasks.register<PackageEchoArchiveTask>("echoPackageAndroid") {
            group = "echo"
            description = "Packages manifest.json, signed artifacts/android/extension.apk, and assets into .eapk."
            dependsOn(androidManifest, signedApkTask)
            manifestFile.set(androidManifest.flatMap { it.outputManifest })
            extraArchiveFiles.from(signedApkTask.flatMap { it.outputApk })
            extraArchiveEntries.add(
                signedApkTask.flatMap { it.outputApk }.map { file ->
                    "$apkArchivePath\t${file.asFile.absolutePath}"
                },
            )
            assetDirectories.from(assetDirs)
            outputArchive.set(archiveFile)
        }
    }

    private fun Project.configureDesktopPackaging(
        echoExt: EchoNativeExtensionRepo,
        snapshots: Provider<List<EchoExtensionSnapshot>>,
        generateBundle: TaskProvider<GenerateEchoBundleTask>,
        assetDirs: ConfigurableFileCollection,
        baseName: Provider<String>,
        sdkVersion: String,
    ): Map<String, TaskProvider<PackageEchoArchiveTask>> {
        val result = linkedMapOf<String, TaskProvider<PackageEchoArchiveTask>>()
        for (spec in DESKTOP_NATIVE_PACKAGE_TARGETS) {
            val suffix = spec.kmpTarget.replaceFirstChar(Char::uppercaseChar)
            val compileTask = tasks.findByName("compileKotlin$suffix") as? KotlinNativeCompile ?: continue
            val hostSdkProp = providers.gradleProperty("echoNativeHostSdk.${spec.kmpTarget}")
                .orElse(providers.gradleProperty("echoNativeHostSdk"))
                .orElse(echoExt.hostSdkDir)

            val libNameProvider = baseName.map { base -> "${spec.libPrefix}$base.${spec.libExt}" }
            val buildLibTask = tasks.register<BuildEchoNativeSharedLibTask>("buildEchoNativeLib$suffix") {
                group = "echo"
                description = "Builds and links the native shared library for ${spec.kmpTarget} against Echo's Host SDK."
                dependsOn(compileTask)
                moduleId.set(baseName)
                targetName.set(spec.kmpTarget)
                moduleKlib.from(compileTask.klibDirectory)
                hostSdkOverride.set(hostSdkProp)
                outputSharedLibrary.set(
                    layout.buildDirectory.file(libNameProvider.map { name -> "echo/native/${spec.kmpTarget}/$name" }),
                )
                outputSidecarManifest.set(
                    layout.buildDirectory.file(
                        libNameProvider.map { name -> "echo/native/${spec.kmpTarget}/$name.runtime-loader.properties" },
                    ),
                )
            }

            val libArchivePathProvider = libNameProvider.map { name -> "artifacts/${spec.platformKey}/$name" }
            val sidecarArchivePathProvider = libArchivePathProvider.map { "$it.runtime-loader.properties" }

            val targetManifest = registerManifestTask(
                taskName = "generateEchoManifest$suffix",
                description = "Generates native ${spec.kmpTarget} manifest.json with artifact SHA-256.",
                generateBundle = generateBundle,
                echoExt = echoExt,
                snapshots = snapshots,
                assetDirs = assetDirs,
                sdkVersion = sdkVersion,
                outputRelativePath = "echo/native/${spec.kmpTarget}/manifest.json",
            )
            targetManifest.configure {
                dependsOn(buildLibTask)
                platformArtifactFiles.from(buildLibTask.flatMap { it.outputSharedLibrary })
                platformArtifactSpecs.add(
                    libArchivePathProvider.zip(buildLibTask.flatMap { it.outputSharedLibrary }) { archivePath, file ->
                        "${spec.platformKey}\t$archivePath\t${file.asFile.absolutePath}"
                    },
                )
            }

            val archiveFile = layout.buildDirectory.file(
                baseName.zip(echoExt.version.orElse("0.0.0-unspecified")) { base, ver ->
                    "echo/$base-$ver-${spec.archiveSlug}.${spec.archiveExt}"
                },
            )
            val pkgTask = tasks.register<PackageEchoArchiveTask>("echoPackage$suffix") {
                group = "echo"
                description = "Packages ${spec.kmpTarget} native shared library + sidecar into .${spec.archiveExt}."
                dependsOn(targetManifest, buildLibTask)
                manifestFile.set(targetManifest.flatMap { it.outputManifest })
                extraArchiveFiles.from(
                    buildLibTask.flatMap { it.outputSharedLibrary },
                    buildLibTask.flatMap { it.outputSidecarManifest },
                )
                extraArchiveEntries.add(
                    libArchivePathProvider.zip(buildLibTask.flatMap { it.outputSharedLibrary }) { archivePath, file ->
                        "$archivePath\t${file.asFile.absolutePath}"
                    },
                )
                extraArchiveEntries.add(
                    sidecarArchivePathProvider.zip(buildLibTask.flatMap { it.outputSidecarManifest }) { archivePath, file ->
                        "$archivePath\t${file.asFile.absolutePath}"
                    },
                )
                assetDirectories.from(assetDirs)
                outputArchive.set(archiveFile)
            }
            result[spec.kmpTarget] = pkgTask
        }
        return result
    }

    private fun Project.wireUmbrellaPackageTasks(
        echoExt: EchoNativeExtensionRepo,
        echoPackage: TaskProvider<DefaultTask>,
        echoPackageAllDesktop: TaskProvider<DefaultTask>,
        androidTask: TaskProvider<PackageEchoArchiveTask>?,
        desktopTasks: Map<String, TaskProvider<PackageEchoArchiveTask>>,
    ) {
        desktopTasks.values.forEach { task ->
            echoPackageAllDesktop.configure { dependsOn(task) }
        }
        val explicitTarget = echoExt.nativeTarget.orNull
            ?: providers.gradleProperty("echoNativeTarget").orNull
        if (!explicitTarget.isNullOrBlank()) {
            val selectedTask = resolveExplicitNativeTargetTask(explicitTarget, androidTask, desktopTasks)
            echoPackage.configure { dependsOn(selectedTask) }
            return
        }

        androidTask?.let { echoPackage.configure { dependsOn(it) } }
        val hostDesktop = currentHostDesktopTargetName()
        if (hostDesktop != null) {
            val hostTask = desktopTasks[hostDesktop]
            val overridePath = providers.gradleProperty("echoNativeHostSdk.$hostDesktop").orNull
                ?: providers.gradleProperty("echoNativeHostSdk").orNull
                ?: echoExt.hostSdkDir.orNull
            if (hostTask != null && hasHostSdkProperties(hostDesktop, overridePath)) {
                echoPackage.configure { dependsOn(hostTask) }
            }
        }
    }

    private fun resolveExplicitNativeTargetTask(
        explicitTarget: String,
        androidTask: TaskProvider<PackageEchoArchiveTask>?,
        desktopTasks: Map<String, TaskProvider<PackageEchoArchiveTask>>,
    ): TaskProvider<PackageEchoArchiveTask> {
        val normalized = explicitTarget.trim().lowercase()
        val matched = when (normalized) {
            "android", "android-apk", "eapk", "apk", "android-dex", "edex", "dex" -> androidTask
            "linux", "linuxx64", "eso", "so" -> desktopTasks["linuxX64"]
            "linuxarm64" -> desktopTasks["linuxArm64"]
            "windows", "mingwx64", "win64", "edll", "dll" -> desktopTasks["mingwX64"]
            "macos", "macosarm64", "darwin", "edylib", "dylib" -> desktopTasks["macosArm64"]
            else -> throw GradleException(
                "Unknown Echo nativeTarget '$explicitTarget'. Valid values: $VALID_NATIVE_TARGET_HINT.",
            )
        }
        if (matched == null) {
            val available = buildList {
                if (androidTask != null) add("android")
                addAll(desktopTasks.keys)
            }
            throw GradleException(
                "Requested Echo nativeTarget '$explicitTarget' is not configured in this project. " +
                    "Available targets: ${available.ifEmpty { listOf("<none>") }.joinToString()}",
            )
        }
        return matched
    }

    private fun Project.registerManifestTask(
        taskName: String,
        description: String,
        generateBundle: TaskProvider<GenerateEchoBundleTask>,
        echoExt: EchoNativeExtensionRepo,
        snapshots: Provider<List<EchoExtensionSnapshot>>,
        assetDirs: ConfigurableFileCollection,
        sdkVersion: String,
        outputRelativePath: String,
    ): TaskProvider<GenerateEchoManifestTask> = tasks.register<GenerateEchoManifestTask>(taskName) {
        group = "echo"
        this.description = description
        dependsOn(generateBundle)
        packageId.set(echoExt.packageId)
        packageVersion.set(echoExt.version)
        versionCode.set(echoExt.versionCode)
        runtimeKind.set("native")
        minEchoVersion.set(echoExt.minEchoVersion)
        this.sdkVersion.set(sdkVersion)
        abiVersion.set(ECHO_NATIVE_ABI_STAMP)
        authors.set(echoExt.authors)
        repoUrl.set(echoExt.repoUrl)
        updateUrl.set(echoExt.updateUrl)
        license.set(echoExt.license)
        extensionSnapshots.set(snapshots)
        assetDirectories.from(assetDirs)
        outputManifest.convention(layout.buildDirectory.file(outputRelativePath))
    }

    private fun currentHostDesktopTargetName(): String? {
        val os = System.getProperty("os.name").lowercase()
        val arch = System.getProperty("os.arch").lowercase()
        val arm64 = arch in setOf("aarch64", "arm64")
        return when {
            "linux" in os -> if (arm64) "linuxArm64" else "linuxX64"
            "win" in os -> "mingwX64"
            "mac" in os || "darwin" in os -> "macosArm64"
            else -> null
        }
    }
}
