package dev.brahmkshatriya.echo.gradle

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.artifacts.type.ArtifactTypeDefinition
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.TaskProvider
import org.gradle.process.ExecOperations
import org.gradle.work.DisableCachingByDefault
import java.io.File
import java.io.FileOutputStream
import java.util.Properties
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.inject.Inject

private const val HOST_DRIVER_API_PREFIX = "dev/brahmkshatriya/echo/host/EchoAndroid"
private const val SERVICES_PREFIX = "META-INF/services/"
private const val R8_RULES_PREFIX = "META-INF/com.android.tools/r8"
private const val AGP_PROGUARD_PREFIX = "META-INF/com.android.tools/proguard/"
private const val LEGACY_PROGUARD_PREFIX = "META-INF/proguard/"

/**
 * Compiles an Android driver module and its runtime dependencies through R8 (`--release`) to
 * produce a shrunk, optimized, repackaged DEX `.jar` for bundling inside universal `.ewasm`
 * archives (`drivers { androidDex(...) }`).
 *
 * All bundled library classes (`kotlin.*`, `kotlinx.*`, `androidx.*`, etc.) are tree-shaken and
 * repackaged under [repackagePackage] so the driver has zero `DexClassLoader` collisions with
 * Echo's host APK (Debug or Release R8-minified) across future host upgrades.
 */
@DisableCachingByDefault(because = "Runs Android SDK R8 to shrink, repackage, and dex the driver JAR")
abstract class BuildAndroidDriverDexTask @Inject constructor(
    private val execOperations: ExecOperations,
) : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val driverClassesJar: RegularFileProperty

    @get:Classpath
    abstract val runtimeClasspath: ConfigurableFileCollection

    @get:Classpath
    abstract val hostApiClasspath: ConfigurableFileCollection

    @get:Input
    abstract val entryClass: Property<String>

    @get:Input
    abstract val repackagePackage: Property<String>

    @get:Input
    abstract val minSdk: Property<Int>

    @get:Input
    abstract val compileSdk: Property<Int>

    @get:Input
    @get:Optional
    abstract val androidSdkDir: Property<String>

    @get:Input
    @get:Optional
    abstract val rootProjectDirPath: Property<String>

    @get:Input
    abstract val extraProguardRules: ListProperty<String>

    @get:Classpath
    @get:Optional
    abstract val r8Classpath: ConfigurableFileCollection

    @get:OutputFile
    abstract val outputJar: RegularFileProperty

    init {
        rootProjectDirPath.convention(project.rootDir.absolutePath)
        findAgpR8Jar(project)?.let { r8Classpath.from(it) }
    }

    @TaskAction
    fun buildDex() {
        val sdkDir = resolveAndroidSdkDir()
        val androidJar = resolveAndroidJar(sdkDir, compileSdk.get())
        val r8Jars = r8Classpath.files.filter(File::isFile).ifEmpty { listOf(resolveR8Jar(sdkDir)) }
        val runnerCodeSource = runCatching {
            File(EchoR8Runner::class.java.protectionDomain.codeSource.location.toURI())
        }.getOrNull()?.takeIf(File::exists)
        val kotlinStdlibCodeSource = runCatching {
            File(Unit::class.java.protectionDomain.codeSource.location.toURI())
        }.getOrNull()?.takeIf(File::exists)
        val useEchoRunner = runnerCodeSource != null && kotlinStdlibCodeSource != null

        val workDir = File(temporaryDir, "r8-work").apply {
            deleteRecursively()
            mkdirs()
        }
        val hostApiJar = File(workDir, "host-driver-api.jar")
        extractHostDriverApiJar(hostApiClasspath.files, workDir, hostApiJar)

        val mergedProgramJar = File(workDir, "driver-merged.jar")
        val consumerRules = mergeProgramInputsAndRules(
            driverJar = driverClassesJar.get().asFile,
            runtimeFiles = runtimeClasspath.files,
            workDir = workDir,
            outputJar = mergedProgramJar,
        )

        val rulesFile = File(workDir, "driver-r8.pro")
        writeProguardRules(
            target = rulesFile,
            entryClassName = entryClass.get().trim(),
            repackagePkg = repackagePackage.get().trim(),
            consumerRules = consumerRules,
            extraRules = extraProguardRules.getOrElse(emptyList()),
        )

        val outFile = outputJar.get().asFile
        outFile.parentFile.mkdirs()
        if (outFile.exists()) outFile.delete()

        val r8Args = buildList {
            if (useEchoRunner && logger.isInfoEnabled) {
                add("--echo-verbose")
            }
            add("--release")
            add("--min-api")
            add(minSdk.get().toString())
            add("--pg-conf")
            add(rulesFile.absolutePath)
            add("--lib")
            add(androidJar.absolutePath)
            add("--lib")
            add(hostApiJar.absolutePath)
            add("--output")
            add(outFile.absolutePath)
            add(mergedProgramJar.absolutePath)
        }

        execOperations.javaexec {
            classpath(r8Jars)
            if (useEchoRunner) {
                classpath(runnerCodeSource, kotlinStdlibCodeSource)
                mainClass.set(EchoR8Runner::class.java.name)
            } else {
                mainClass.set("com.android.tools.r8.R8")
            }
            maxHeapSize = "2g"
            args(r8Args)
        }.assertNormalExitValue()

        if (!outFile.isFile || outFile.length() == 0L) {
            throw GradleException("R8 did not emit a valid DEX jar at $outFile")
        }
    }

    private fun resolveAndroidSdkDir(): File {
        val candidates = buildList {
            androidSdkDir.orNull?.takeIf(String::isNotBlank)?.let(::add)
            System.getenv("ANDROID_HOME")?.takeIf(String::isNotBlank)?.let(::add)
            System.getenv("ANDROID_SDK_ROOT")?.takeIf(String::isNotBlank)?.let(::add)
            readLocalPropertiesSdkDir()?.let(::add)
            System.getProperty("user.home")?.let { add("$it/Android/Sdk") }
        }
        return candidates.map(::File).firstOrNull(File::isDirectory)
            ?: throw GradleException(
                "Android SDK directory not found (checked local.properties, ANDROID_HOME, ANDROID_SDK_ROOT)",
            )
    }

    private fun readLocalPropertiesSdkDir(): String? {
        val rootPath = rootProjectDirPath.orNull?.takeIf(String::isNotBlank) ?: return null
        val file = File(rootPath, "local.properties")
        if (!file.isFile) return null
        val props = Properties().apply { file.inputStream().use(::load) }
        return props.getProperty("sdk.dir")?.takeIf(String::isNotBlank)
    }

    private fun resolveAndroidJar(sdkDir: File, targetApi: Int): File {
        val platformsDir = File(sdkDir, "platforms")
        val exactAndMinor = platformsDir.listFiles()
            ?.filter { it.isDirectory && (it.name == "android-$targetApi" || it.name.startsWith("android-$targetApi.")) }
            ?.sortedByDescending(::parseVersionKey)
            .orEmpty()
        for (dir in exactAndMinor) {
            val jar = File(dir, "android.jar")
            if (jar.isFile) return jar
        }
        val fallback = platformsDir.listFiles()
            ?.filter { it.isDirectory && it.name.startsWith("android-") && File(it, "android.jar").isFile }
            ?.maxByOrNull(::parseVersionKey)
            ?.let { File(it, "android.jar") }
        return fallback
            ?: throw GradleException("Could not locate android.jar under ${platformsDir.absolutePath}")
    }

    private fun findAgpR8Jar(project: Project): File? {
        val loaders = linkedSetOf<ClassLoader>()
        project.buildscript.classLoader?.let(loaders::add)
        project.rootProject.buildscript.classLoader?.let(loaders::add)
        BuildAndroidDriverDexTask::class.java.classLoader?.let(loaders::add)
        for (loader in loaders) {
            val r8Class = try {
                Class.forName("com.android.tools.r8.R8", false, loader)
            } catch (_: Throwable) {
                null
            } ?: continue
            val location = r8Class.protectionDomain?.codeSource?.location ?: continue
            val file = runCatching { File(location.toURI()) }.getOrNull()
            if (file != null && file.isFile) return file
        }
        return null
    }

    private fun resolveR8Jar(sdkDir: File): File {
        val buildToolsDir = File(sdkDir, "build-tools")
        val jar = buildToolsDir.listFiles()
            ?.filter { it.isDirectory && File(it, "lib/d8.jar").isFile }
            ?.maxByOrNull(::parseVersionKey)
            ?.let { File(it, "lib/d8.jar") }
        return jar
            ?: throw GradleException("Could not locate Android SDK build-tools lib/d8.jar under ${buildToolsDir.absolutePath}")
    }

    private fun parseVersionKey(dir: File): Long {
        val nums = Regex("""\d+""").findAll(dir.name).map { it.value.toLong() }.toList()
        var key = 0L
        for (i in 0 until 3) {
            key = key * 10_000L + (nums.getOrNull(i) ?: 0L)
        }
        return key
    }

    private fun extractHostDriverApiJar(inputs: Set<File>, workDir: File, targetJar: File) {
        val seen = hashSetOf<String>()
        val extractedHostAars = File(workDir, "host-api-aars").apply { mkdirs() }
        var aarIndex = 0
        ZipOutputStream(FileOutputStream(targetJar)).use { zos ->
            for (input in inputs.sortedBy(File::getAbsolutePath)) {
                if (!input.exists()) continue
                copyHostApiClassesFromInput(input, extractedHostAars, aarIndex++, zos, seen)
            }
        }
        if ("${HOST_DRIVER_API_PREFIX}Driver.class" !in seen) {
            throw GradleException(
                "EchoAndroidDriver.class not found in hostApiClasspath (${inputs.map(File::getName)})",
            )
        }
    }

    private fun copyHostApiClassesFromInput(
        input: File,
        extractedHostAars: File,
        aarIndex: Int,
        zos: ZipOutputStream,
        seen: MutableSet<String>,
    ) {
        when {
            input.isDirectory -> copyHostApiClassesFromDir(input, zos, seen)
            input.name.endsWith(".jar", ignoreCase = true) -> copyHostApiClassesFromJar(input, zos, seen)
            input.name.endsWith(".aar", ignoreCase = true) -> {
                for (innerJar in extractJarsFromAar(input, extractedHostAars, aarIndex)) {
                    copyHostApiClassesFromJar(innerJar, zos, seen)
                }
            }
        }
    }

    private fun copyHostApiClassesFromDir(root: File, zos: ZipOutputStream, seen: MutableSet<String>) {
        root.walkTopDown().filter(File::isFile).forEach { file ->
            val rel = file.relativeTo(root).invariantSeparatorsPath
            if (rel.startsWith(HOST_DRIVER_API_PREFIX) && rel.endsWith(".class") && seen.add(rel)) {
                zos.putNextEntry(ZipEntry(rel).apply { time = 0L })
                file.inputStream().use { it.copyTo(zos) }
                zos.closeEntry()
            }
        }
    }

    private fun copyHostApiClassesFromJar(jar: File, zos: ZipOutputStream, seen: MutableSet<String>) {
        ZipFile(jar).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                val name = entry.name
                if (!entry.isDirectory && name.startsWith(HOST_DRIVER_API_PREFIX) && name.endsWith(".class") && seen.add(name)) {
                    zos.putNextEntry(ZipEntry(name).apply { time = 0L })
                    zip.getInputStream(entry).use { it.copyTo(zos) }
                    zos.closeEntry()
                }
            }
        }
    }

    private fun mergeProgramInputsAndRules(
        driverJar: File,
        runtimeFiles: Set<File>,
        workDir: File,
        outputJar: File,
    ): List<String> {
        val jarsToMerge = mutableListOf(driverJar)
        val collectedRules = mutableListOf<String>()
        val extractedDir = File(workDir, "aar-jars").apply { mkdirs() }
        var aarIndex = 0

        for (file in runtimeFiles.sortedBy(File::getAbsolutePath)) {
            if (!file.isFile) continue
            when {
                file.name.endsWith(".jar", ignoreCase = true) -> {
                    jarsToMerge += file
                    collectedRules += extractConsumerRulesFromArchive(file)
                }
                file.name.endsWith(".aar", ignoreCase = true) -> {
                    collectedRules += extractConsumerRulesFromArchive(file)
                    jarsToMerge += extractJarsFromAar(file, extractedDir, aarIndex++)
                }
            }
        }

        val seenEntries = hashSetOf<String>()
        val services = linkedMapOf<String, LinkedHashSet<String>>()
        ZipOutputStream(FileOutputStream(outputJar)).use { zos ->
            zos.setLevel(Deflater.BEST_SPEED)
            for (jar in jarsToMerge) {
                mergeSingleJar(jar, zos, seenEntries, services)
            }
            for (entry in services.toSortedMap().entries) {
                zos.putNextEntry(ZipEntry(entry.key).apply { time = 0L })
                zos.write((entry.value.joinToString("\n") + "\n").encodeToByteArray())
                zos.closeEntry()
            }
        }
        return collectedRules
    }

    private fun extractJarsFromAar(aar: File, destDir: File, index: Int): List<File> {
        val out = mutableListOf<File>()
        ZipFile(aar).use { zip ->
            val entries = zip.entries()
            var jarIdx = 0
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                val name = entry.name
                val isClassesJar = name == "classes.jar" || (name.startsWith("libs/") && name.endsWith(".jar"))
                if (entry.isDirectory || !isClassesJar) continue
                val dest = File(destDir, "${index}_${jarIdx++}_${name.substringAfterLast('/')}")
                zip.getInputStream(entry).use { input ->
                    dest.outputStream().use { input.copyTo(it) }
                }
                out += dest
            }
        }
        return out
    }

    private fun extractConsumerRulesFromArchive(archive: File): List<String> {
        val r8Rules = mutableListOf<String>()
        val proguardRules = mutableListOf<String>()
        val aarProguardTxt = mutableListOf<String>()
        ZipFile(archive).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory) continue
                val name = entry.name
                when {
                    name == "proguard.txt" -> aarProguardTxt += zip.getInputStream(entry).readBytes().decodeToString()
                    name.startsWith(R8_RULES_PREFIX) && !name.contains("r8-upto-") -> {
                        r8Rules += zip.getInputStream(entry).readBytes().decodeToString()
                    }
                    name.startsWith(AGP_PROGUARD_PREFIX) || name.startsWith(LEGACY_PROGUARD_PREFIX) -> {
                        proguardRules += zip.getInputStream(entry).readBytes().decodeToString()
                    }
                }
            }
        }
        return buildList {
            addAll(aarProguardTxt)
            // Match AGP R8 precedence: modern R8 rules supersede legacy ProGuard rules from the same JAR.
            if (r8Rules.isNotEmpty()) {
                addAll(r8Rules)
            } else {
                addAll(proguardRules)
            }
        }
    }

    private fun mergeSingleJar(
        jar: File,
        zos: ZipOutputStream,
        seenEntries: MutableSet<String>,
        services: MutableMap<String, LinkedHashSet<String>>,
    ) {
        ZipFile(jar).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory) continue
                val name = entry.name
                if (name.startsWith(SERVICES_PREFIX) && name.length > SERVICES_PREFIX.length) {
                    val lines = zip.getInputStream(entry).bufferedReader().useLines { seq ->
                        seq.map { it.substringBefore('#').trim() }.filter(String::isNotEmpty).toList()
                    }
                    if (lines.isNotEmpty()) {
                        services.getOrPut(name) { linkedSetOf() }.addAll(lines)
                    }
                    continue
                }
                if (!name.endsWith(".class")) continue
                if (name == "module-info.class" || name.startsWith("META-INF/versions/")) continue
                if (name.startsWith(HOST_DRIVER_API_PREFIX)) continue
                if (!seenEntries.add(name)) continue
                zos.putNextEntry(ZipEntry(name).apply { time = 0L })
                zip.getInputStream(entry).use { it.copyTo(zos) }
                zos.closeEntry()
            }
        }
    }

    private fun sanitizeConsumerRuleForDexDriver(raw: String): String {
        val out = mutableListOf<String>()
        var skippingBlock = false
        for (line in raw.lines()) {
            val trimmed = line.trim()
            if (skippingBlock) {
                if ('}' in trimmed) skippingBlock = false
                continue
            }
            when {
                // DEX drivers have no merged AndroidManifest / androidx.startup provider.
                "androidx.startup.Initializer" in trimmed -> {
                    if ('{' in trimmed && '}' !in trimmed) skippingBlock = true
                }
                // Allow R8 to repackage Ktor ServiceLoader engines into the driver's private package
                // (R8 rewrites META-INF/services/* automatically), preventing host APK class collisions.
                trimmed.startsWith("-keep class io.ktor.client.engine.**") -> {
                    out += "-keep,allowobfuscation,allowaccessmodification class io.ktor.client.engine.** implements io.ktor.client.HttpClientEngineContainer { <init>(); }"
                }
                else -> out += line
            }
        }
        return out.joinToString("\n")
    }

    private fun writeProguardRules(
        target: File,
        entryClassName: String,
        repackagePkg: String,
        consumerRules: List<String>,
        extraRules: List<String>,
    ) {
        val text = buildString {
            appendLine("# Auto-generated R8 configuration for Echo Android DEX driver")
            appendLine("-keep public class $entryClassName {")
            appendLine("    public <init>();")
            appendLine("}")
            if (repackagePkg.isNotBlank()) {
                appendLine("-repackageclasses '$repackagePkg'")
            }
            appendLine("-allowaccessmodification")
            appendLine("-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,Exceptions")
            appendLine("-dontwarn java.lang.invoke.**")
            appendLine("-dontwarn org.jetbrains.annotations.**")
            appendLine("-dontwarn javax.annotation.**")
            appendLine("-dontwarn org.slf4j.**")
            appendLine("-dontwarn kotlin.annotations.jvm.**")
            appendLine("-dontwarn org.checkerframework.**")
            appendLine("-dontwarn com.google.errorprone.annotations.**")
            appendLine("-dontwarn com.google.j2objc.annotations.**")
            appendLine("-dontwarn org.codehaus.mojo.animal_sniffer.**")
            appendLine("-dontwarn java.lang.instrument.**")
            appendLine("-dontwarn sun.misc.**")
            appendLine("-dontwarn java.lang.ClassValue")
            appendLine("-dontwarn java.lang.SafeVarargs")
            appendLine("-dontwarn javax.lang.model.**")
            for (rule in consumerRules) {
                appendLine()
                appendLine(sanitizeConsumerRuleForDexDriver(rule))
            }
            for (rule in extraRules) {
                appendLine()
                appendLine(rule)
            }
        }
        target.writeText(text)
    }
}

/**
 * Convenience helper registering a [BuildAndroidDriverDexTask] for third-party Android DEX driver
 * modules (`com.android.kotlin.multiplatform.library` or `com.android.library`).
 *
 * The module should declare `compileOnly("dev.brahmkshatriya.echo:host:<sdkVersion>")` and implement
 * `dev.brahmkshatriya.echo.host.EchoAndroidDriver` in [entryClass]. Wire the produced [outputFileName]
 * into the sibling Wasm extension project with `echoExtensionRepo { drivers { androidDex(...) } }`.
 */
@Suppress("unused")
fun Project.registerEchoAndroidDriverDexTask(
    taskName: String = "buildAndroidDriverDex",
    entryClass: String,
    repackagePackage: String,
    minSdk: Int = 24,
    compileSdk: Int = 35,
    outputFileName: String = "$name.jar",
    extraProguardRules: List<String> = emptyList(),
    configure: BuildAndroidDriverDexTask.() -> Unit = {},
): TaskProvider<BuildAndroidDriverDexTask> =
    tasks.register(taskName, BuildAndroidDriverDexTask::class.java) {
        group = "echo"
        description = "Builds an R8-shrunk, repackaged Android DEX driver JAR for bundling into a .ewasm archive."
        this.entryClass.set(entryClass)
        this.repackagePackage.set(repackagePackage)
        this.minSdk.set(minSdk)
        this.compileSdk.set(compileSdk)
        this.extraProguardRules.set(extraProguardRules)
        this.outputJar.convention(layout.buildDirectory.file("echo-android-driver/$outputFileName"))
        val runtimeCfg = configurations.findByName("androidRuntimeClasspath")
            ?: configurations.findByName("releaseRuntimeClasspath")
            ?: configurations.findByName("debugRuntimeClasspath")
        runtimeCfg?.let { runtimeClasspath.from(it) }
        val compileCfg = configurations.findByName("androidCompileClasspath")
            ?: configurations.findByName("releaseCompileClasspath")
            ?: configurations.findByName("debugCompileClasspath")
        compileCfg?.let { cfg ->
            hostApiClasspath.from(
                cfg.incoming.artifactView {
                    attributes.attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, "android-classes-jar")
                }.files,
            )
        }
        val kmpBundleTask = tasks.findByName("bundleAndroidMainClassesToRuntimeJar")
        val agpReleaseBundleTask = tasks.findByName("bundleLibRuntimeToJarRelease")
        val agpDebugBundleTask = tasks.findByName("bundleLibRuntimeToJarDebug")
        when {
            kmpBundleTask != null -> {
                dependsOn(kmpBundleTask)
                driverClassesJar.convention(
                    layout.buildDirectory.file(
                        "intermediates/runtime_library_classes_jar/androidMain/bundleAndroidMainClassesToRuntimeJar/classes.jar",
                    ),
                )
            }
            agpReleaseBundleTask != null -> {
                dependsOn(agpReleaseBundleTask)
                driverClassesJar.convention(
                    layout.buildDirectory.file(
                        "intermediates/runtime_library_classes_jar/release/bundleLibRuntimeToJarRelease/classes.jar",
                    ),
                )
            }
            agpDebugBundleTask != null -> {
                dependsOn(agpDebugBundleTask)
                driverClassesJar.convention(
                    layout.buildDirectory.file(
                        "intermediates/runtime_library_classes_jar/debug/bundleLibRuntimeToJarDebug/classes.jar",
                    ),
                )
            }
        }
        configure()
    }
