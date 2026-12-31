package dev.brahmkshatriya.echo.buildlogic

import org.gradle.api.DefaultTask
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.Configuration
import org.gradle.api.attributes.Attribute
import org.gradle.api.attributes.Category
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.plugins.ExtensionAware
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.TaskProvider
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.register
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import java.io.File

private const val ECHO_EXTENSION_PACKAGE_CATEGORY: String = "echo-extension-package"
private val ECHO_EXTENSION_PLATFORM_ATTRIBUTE: Attribute<String> = Attribute.of(
    "dev.brahmkshatriya.echo.extension.platform",
    String::class.java,
)

/**
 * Gradle DSL registered by `dev.brahmkshatriya.echo.bundled-extensions` allowing a KMP host
 * module (such as `:client`) to bundle built-in Echo `.ewasm` extensions with a single line each,
 * automatically resolving only each target platform's native driver payload.
 *
 * ```kotlin
 * echoBundledExtensions {
 *     include(projects.exts.offline)
 *     include(projects.exts.kmplayerWasm)
 * }
 * ```
 */
open class EchoBundledExtensionsSettings {
    internal val dependencies: MutableList<Any> = mutableListOf()
    internal var resourceSubdir: String = "files/extensions"

    private var onIncludeAdded: ((Any) -> Unit)? = null

    fun include(extensionProject: Any) {
        dependencies += extensionProject
        onIncludeAdded?.invoke(extensionProject)
    }

    internal fun attachListener(listener: (Any) -> Unit) {
        onIncludeAdded = listener
        dependencies.forEach(listener)
    }
}

@CacheableTask
abstract class BundleEchoBuiltInExtensionsTask : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val extensionArchives: ConfigurableFileCollection

    @get:Input
    abstract val resourceSubdir: Property<String>

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun bundle() {
        val rootDir = outputDirectory.get().asFile
        if (rootDir.exists()) {
            rootDir.deleteRecursively()
        }
        val cleanSubdir = resourceSubdir.get().trim('/')
        val extDir = if (cleanSubdir.isEmpty()) rootDir else File(rootDir, cleanSubdir)
        extDir.mkdirs()

        val sortedFiles = extensionArchives.files
            .filter(File::isFile)
            .sortedBy(File::getName)
        val indexLines = mutableListOf<String>()
        for (source in sortedFiles) {
            source.copyTo(File(extDir, source.name), overwrite = true)
            indexLines += source.name
        }
        File(extDir, "index.txt").writeText(
            if (indexLines.isEmpty()) "" else indexLines.joinToString("\n") + "\n",
        )
    }
}

private data class EchoKmpTargetPlatformMapping(
    val sourceSetName: String,
    val platformKey: String,
    val taskSuffix: String,
)

private fun resolveTargetPlatformMapping(targetName: String): EchoKmpTargetPlatformMapping? = when (targetName) {
    "android" -> EchoKmpTargetPlatformMapping("androidMain", "android", "Android")
    "linuxX64" -> EchoKmpTargetPlatformMapping("linuxX64Main", "linux-x64", "LinuxX64")
    "linuxArm64" -> EchoKmpTargetPlatformMapping("linuxArm64Main", "linux-arm64", "LinuxArm64")
    "mingwX64" -> EchoKmpTargetPlatformMapping("mingwX64Main", "windows-x64", "WindowsX64")
    "macosArm64" -> EchoKmpTargetPlatformMapping("macosArm64Main", "macos-arm64", "MacosArm64")
    "iosArm64" -> EchoKmpTargetPlatformMapping("iosArm64Main", "ios", "IosArm64")
    "iosSimulatorArm64" -> EchoKmpTargetPlatformMapping("iosSimulatorArm64Main", "ios", "IosSimulatorArm64")
    "wasmJs" -> EchoKmpTargetPlatformMapping("wasmJsMain", "web", "WasmJs")
    else -> null
}

/**
 * Gradle plugin (`id("dev.brahmkshatriya.echo.bundled-extensions")`) that resolves per-platform
 * `.ewasm` archives for each KMP target and feeds them into that target's Compose Multiplatform
 * resource directory (`files/extensions/` + `files/extensions/index.txt`).
 */
class EchoBundledExtensionsPlugin : Plugin<Project> {
    override fun apply(project: Project): Unit = with(project) {
        val settings = extensions.create(
            "echoBundledExtensions",
            EchoBundledExtensionsSettings::class.java,
        )
        val perTargetConfigs = mutableListOf<Configuration>()
        val configuredTargets = mutableSetOf<String>()

        settings.attachListener { dep ->
            perTargetConfigs.forEach { cfg -> dependencies.add(cfg.name, dep) }
        }

        pluginManager.withPlugin("org.jetbrains.kotlin.multiplatform") {
            val kmp = extensions.getByType<KotlinMultiplatformExtension>()
            kmp.targets.configureEach {
                val mapping = resolveTargetPlatformMapping(name) ?: return@configureEach
                if (!configuredTargets.add(mapping.sourceSetName)) return@configureEach
                val config = createPerTargetConfiguration(mapping)
                perTargetConfigs += config
                settings.dependencies.forEach { dep -> dependencies.add(config.name, dep) }
                val bundleTask = registerPerTargetBundleTask(mapping, config, settings)
                wireComposeTargetCustomDirectory(mapping.sourceSetName, bundleTask)
            }
        }
    }

    private fun Project.createPerTargetConfiguration(
        mapping: EchoKmpTargetPlatformMapping,
    ): Configuration = configurations.create("echoBundledExtensions${mapping.taskSuffix}") {
        isCanBeConsumed = false
        isCanBeResolved = true
        description = "Resolves ${mapping.platformKey}-only built-in Echo extension archives for ${mapping.sourceSetName}."
        attributes {
            attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category::class.java, ECHO_EXTENSION_PACKAGE_CATEGORY))
            attribute(ECHO_EXTENSION_PLATFORM_ATTRIBUTE, mapping.platformKey)
        }
    }

    private fun Project.registerPerTargetBundleTask(
        mapping: EchoKmpTargetPlatformMapping,
        config: Configuration,
        settings: EchoBundledExtensionsSettings,
    ): TaskProvider<BundleEchoBuiltInExtensionsTask> =
        tasks.register<BundleEchoBuiltInExtensionsTask>("bundleEchoBuiltInExtensions${mapping.taskSuffix}") {
            group = "echo"
            description = "Bundles ${mapping.platformKey}-only built-in Echo .ewasm extensions for ${mapping.sourceSetName}."
            extensionArchives.from(config)
            resourceSubdir.set(providers.provider { settings.resourceSubdir })
            outputDirectory.set(layout.buildDirectory.dir("generated/echoBundledExtensions/${mapping.sourceSetName}"))
        }

    private fun Project.wireComposeTargetCustomDirectory(
        sourceSetName: String,
        bundleTask: TaskProvider<BundleEchoBuiltInExtensionsTask>,
    ) {
        if (providers.systemProperty("idea.sync.active").orNull == "true") return
        pluginManager.withPlugin("org.jetbrains.compose") {
            val compose = extensions.findByName("compose") as? ExtensionAware ?: return@withPlugin
            val resources = compose.extensions.findByName("resources") ?: return@withPlugin
            val method = resources.javaClass.methods.firstOrNull { candidate ->
                candidate.name == "customDirectory" && candidate.parameterTypes.size == 2
            } ?: return@withPlugin
            method.invoke(resources, sourceSetName, bundleTask.flatMap { it.outputDirectory })
        }
    }
}
