package dev.brahmkshatriya.echo.gradle

import dev.brahmkshatriya.runtimeloader.gradle.StandaloneNativeModulePipeline
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import java.io.File
import java.io.FileOutputStream
import java.util.Properties
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Compiles the extension's Android classes into `classes.dex` (against host classpath libraries so
 * Echo/Compose/stdlib are never duplicated), links a minimal Android APK via `aapt2`, aligns it
 * with `zipalign`, and signs it with `apksigner` for embedding inside `.eapk`.
 */
@DisableCachingByDefault(because = "Invokes local Android SDK d8/aapt2/zipalign/apksigner tools")
abstract class BuildEchoSignedApkTask : DefaultTask() {
    @get:Classpath
    abstract val classesJar: RegularFileProperty

    @get:Classpath
    abstract val classpathJars: ConfigurableFileCollection

    @get:InputDirectory
    @get:Optional
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val resDirectory: DirectoryProperty

    @get:Input
    abstract val packageId: Property<String>

    @get:Input
    abstract val versionName: Property<String>

    @get:Input
    abstract val versionCode: Property<Int>

    @get:Input
    abstract val minSdk: Property<Int>

    @get:Input
    abstract val targetSdk: Property<Int>

    @get:InputFile
    @get:Optional
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val keystorePath: RegularFileProperty

    @get:Internal
    abstract val keystorePassword: Property<String>

    @get:Input
    abstract val keyAlias: Property<String>

    @get:Internal
    abstract val keyPassword: Property<String>

    @get:Internal
    abstract val rootDirectory: DirectoryProperty

    @get:OutputFile
    abstract val outputApk: RegularFileProperty

    @TaskAction
    fun buildSignedApk() {
        val sdkDir = resolveAndroidSdkDir(rootDirectory.get().asFile)
        val buildToolsDir = newestBuildToolsDir(File(sdkDir, "build-tools"))
        val androidJar = newestAndroidPlatformJar(File(sdkDir, "platforms"))

        val d8 = requireTool(buildToolsDir, "d8")
        val aapt2 = requireTool(buildToolsDir, "aapt2")
        val zipalign = requireTool(buildToolsDir, "zipalign")
        val apksigner = requireTool(buildToolsDir, "apksigner")

        val workDir = File(temporaryDir, "apk-work").apply {
            deleteRecursively()
            mkdirs()
        }
        val dexDir = File(workDir, "dex").apply { mkdirs() }
        compileDex(d8, androidJar, dexDir)

        val manifestFile = File(workDir, "AndroidManifest.xml")
        writeMinimalAndroidManifest(manifestFile)

        val linkedApk = File(workDir, "linked.apk")
        linkBaseApk(aapt2, androidJar, manifestFile, workDir, linkedApk)

        val withDexApk = File(workDir, "with-dex.apk")
        injectDexIntoApk(linkedApk, dexDir, withDexApk)

        val alignedApk = File(workDir, "aligned.apk")
        execChecked(listOf(zipalign.absolutePath, "-f", "-p", "4", withDexApk.absolutePath, alignedApk.absolutePath))

        val keystore = resolveOrCreateKeystore()
        val finalApk = outputApk.get().asFile
        finalApk.parentFile.mkdirs()
        finalApk.delete()
        execChecked(
            command = listOf(
                apksigner.absolutePath,
                "sign",
                "--ks", keystore.absolutePath,
                "--ks-pass", "env:ECHO_KS_PASS",
                "--ks-key-alias", keyAlias.get(),
                "--key-pass", "env:ECHO_KEY_PASS",
                "--v1-signing-enabled", "true",
                "--v2-signing-enabled", "true",
                "--v3-signing-enabled", "true",
                "--out", finalApk.absolutePath,
                alignedApk.absolutePath,
            ),
            extraEnv = mapOf(
                "ECHO_KS_PASS" to keystorePassword.get(),
                "ECHO_KEY_PASS" to keyPassword.get(),
            ),
        )
        execChecked(listOf(apksigner.absolutePath, "verify", finalApk.absolutePath))
        logger.lifecycle("[echo] Signed Android extension APK: ${finalApk.absolutePath} (${finalApk.length()} bytes)")
    }

    private fun compileDex(d8: File, androidJar: File, dexDir: File) {
        val cmd = mutableListOf(
            d8.absolutePath,
            "--release",
            "--min-api", minSdk.get().toString(),
            "--lib", androidJar.absolutePath,
            "--output", dexDir.absolutePath,
        )
        classpathJars.files
            .distinctBy(File::getAbsolutePath)
            .filter { it.exists() && (it.isDirectory || it.extension.equals("jar", ignoreCase = true)) }
            .forEach { lib -> cmd += listOf("--classpath", lib.absolutePath) }
        cmd += classesJar.get().asFile.absolutePath
        execChecked(cmd)
    }

    private fun writeMinimalAndroidManifest(file: File) {
        val rawPkg = packageId.get().trim()
        if (!ANDROID_PACKAGE_NAME_REGEX.matches(rawPkg)) {
            throw GradleException(
                "Invalid Android package name '$rawPkg' for .eapk manifest. " +
                    "Expected dot-separated Java/Android identifiers (e.g. com.example.myextension).",
            )
        }
        val pkg = xmlEscape(rawPkg)
        val verName = xmlEscape(versionName.get().trim())
        val verCode = versionCode.get()
        file.writeText(
            """
            <?xml version="1.0" encoding="utf-8"?>
            <manifest xmlns:android="http://schemas.android.com/apk/res/android"
                package="$pkg"
                android:versionCode="$verCode"
                android:versionName="$verName">
                <uses-sdk
                    android:minSdkVersion="${minSdk.get()}"
                    android:targetSdkVersion="${targetSdk.get()}" />
                <application
                    android:hasCode="true"
                    android:extractNativeLibs="false" />
            </manifest>
            """.trimIndent() + "\n",
        )
    }

    private fun linkBaseApk(
        aapt2: File,
        androidJar: File,
        manifestFile: File,
        workDir: File,
        linkedApk: File,
    ) {
        val cmd = mutableListOf(
            aapt2.absolutePath,
            "link",
            "-I", androidJar.absolutePath,
            "--manifest", manifestFile.absolutePath,
            "--min-sdk-version", minSdk.get().toString(),
            "--target-sdk-version", targetSdk.get().toString(),
            "-o", linkedApk.absolutePath,
        )
        val resDir = resDirectory.orNull?.asFile
        if (resDir != null && resDir.isDirectory && resDir.walkTopDown().any(File::isFile)) {
            val compiledRes = File(workDir, "compiled-res.zip")
            execChecked(listOf(aapt2.absolutePath, "compile", "--dir", resDir.absolutePath, "-o", compiledRes.absolutePath))
            cmd += listOf("-R", compiledRes.absolutePath)
        }
        execChecked(cmd)
    }

    private fun injectDexIntoApk(baseApk: File, dexDir: File, outApk: File) {
        val dexFiles = dexDir.listFiles().orEmpty()
            .filter { it.isFile && it.extension.equals("dex", ignoreCase = true) }
            .sortedBy(File::getName)
        if (dexFiles.isEmpty()) {
            throw GradleException("d8 did not emit any .dex files under $dexDir")
        }
        ZipFile(baseApk).use { input ->
            ZipOutputStream(FileOutputStream(outApk)).use { output ->
                val entries = input.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    val bytes = input.getInputStream(entry).use { it.readBytes() }
                    writeZipEntry(output, entry.name, bytes, stored = entry.method == ZipEntry.STORED)
                }
                for (dex in dexFiles) {
                    writeZipEntry(output, dex.name, dex.readBytes(), stored = true)
                }
            }
        }
    }

    private fun writeZipEntry(zos: ZipOutputStream, name: String, bytes: ByteArray, stored: Boolean) {
        val entry = ZipEntry(name).apply {
            time = 0L
            if (stored) {
                method = ZipEntry.STORED
                size = bytes.size.toLong()
                compressedSize = bytes.size.toLong()
                crc = CRC32().apply { update(bytes) }.value
            } else {
                method = ZipEntry.DEFLATED
            }
        }
        zos.putNextEntry(entry)
        zos.write(bytes)
        zos.closeEntry()
    }

    private fun resolveOrCreateKeystore(): File {
        val configured = keystorePath.orNull?.asFile
        if (configured != null) {
            if (!configured.isFile) {
                throw GradleException("Configured Android signing keystore not found: $configured")
            }
            return configured
        }
        val defaultDebug = File(System.getProperty("user.home"), ".android/debug.keystore")
        if (defaultDebug.isFile) return defaultDebug

        val fallback = File(temporaryDir, "echo-debug.keystore")
        if (fallback.isFile) return fallback
        fallback.parentFile.mkdirs()
        val keytool = findJdkKeytool()
        execChecked(
            command = listOf(
                keytool.absolutePath,
                "-genkeypair",
                "-v",
                "-keystore", fallback.absolutePath,
                "-storepass:env", "ECHO_KS_PASS",
                "-alias", keyAlias.get(),
                "-keypass:env", "ECHO_KEY_PASS",
                "-keyalg", "RSA",
                "-keysize", "2048",
                "-validity", "10000",
                "-dname", "CN=Echo Extension Debug,O=Echo,C=US",
            ),
            extraEnv = mapOf(
                "ECHO_KS_PASS" to keystorePassword.get(),
                "ECHO_KEY_PASS" to keyPassword.get(),
            ),
        )
        return fallback
    }
}

/**
 * Compiles and links a Kotlin/Native desktop shared library (`.so`, `.dll`, or `.dylib`) and its
 * `.runtime-loader.properties` sidecar against Echo Desktop's open-world Runtime Loader Host SDK.
 */
@DisableCachingByDefault(because = "Invokes Kotlin/Native static_cache compilation and platform linker via Runtime Loader")
abstract class BuildEchoNativeSharedLibTask : DefaultTask() {
    @get:Input
    abstract val moduleId: Property<String>

    @get:Input
    abstract val targetName: Property<String>

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val moduleKlib: ConfigurableFileCollection

    @get:Input
    @get:Optional
    abstract val hostSdkOverride: Property<String>

    @get:OutputFile
    abstract val outputSharedLibrary: RegularFileProperty

    @get:OutputFile
    abstract val outputSidecarManifest: RegularFileProperty

    @TaskAction
    fun buildNativeLibrary() {
        val target = targetName.get()
        val sdkFile = resolveHostSdkProperties(target, hostSdkOverride.orNull)
        val klibFile = moduleKlib.files.singleOrNull()
            ?: throw GradleException("Expected a single compiled KLIB for $target, found ${moduleKlib.files}")
        val outLib = outputSharedLibrary.get().asFile
        val workDir = File(temporaryDir, "native-$target").apply { mkdirs() }

        val result = StandaloneNativeModulePipeline.build(
            hostSdkPropertiesFile = sdkFile,
            moduleId = moduleId.get(),
            moduleKlib = klibFile,
            outputFile = outLib,
            workDirectory = workDir,
            log = { logger.lifecycle("[echo-native:$target] $it") },
        )
        val expectedManifest = outputSidecarManifest.get().asFile
        if (result.manifest.canonicalFile != expectedManifest.canonicalFile) {
            expectedManifest.parentFile.mkdirs()
            result.manifest.copyTo(expectedManifest, overwrite = true)
        }
        logger.lifecycle("[echo] Built native library for $target: ${result.sharedLibrary.absolutePath}")
    }
}

internal fun resolveHostSdkProperties(targetName: String, overridePath: String?): File {
    val candidates = buildList {
        overridePath?.trim()?.takeIf(String::isNotEmpty)?.let { raw ->
            val f = File(raw)
            if (f.isFile) add(f)
            add(File(f, "$targetName/host-sdk.properties"))
            add(File(f, "host-sdk.properties"))
        }
        add(File(System.getProperty("user.home"), ".echo/native-host-sdk/$targetName/host-sdk.properties"))
    }
    return candidates.firstOrNull(File::isFile)
        ?: throw GradleException(
            "Echo Desktop Runtime Loader Host SDK for '$targetName' was not found. " +
                "Checked: ${candidates.joinToString { it.absolutePath }}. " +
                "Build Echo Desktop once with `./gradlew :apps:desktop:runtimeLoaderNativeBuild${targetName.replaceFirstChar(Char::uppercaseChar)}` " +
                "(or pass -PechoNativeHostSdk=<path>).",
        )
}

internal fun hasHostSdkProperties(targetName: String, overridePath: String?): Boolean =
    runCatching { resolveHostSdkProperties(targetName, overridePath) }.isSuccess

private fun resolveAndroidSdkDir(rootDir: File): File {
    val fromEnv = sequenceOf("ANDROID_SDK_ROOT", "ANDROID_HOME")
        .mapNotNull { System.getenv(it)?.takeIf(String::isNotBlank) }
        .map(::File)
        .firstOrNull(File::isDirectory)
    if (fromEnv != null) return fromEnv

    val localProps = File(rootDir, "local.properties")
    if (localProps.isFile) {
        val props = Properties().apply { localProps.inputStream().use(::load) }
        val sdk = props.getProperty("sdk.dir")?.let(::File)
        if (sdk?.isDirectory == true) return sdk
    }
    val defaultSdk = File(System.getProperty("user.home"), "Android/Sdk")
    if (defaultSdk.isDirectory) return defaultSdk
    throw GradleException("Android SDK not found. Set ANDROID_SDK_ROOT/ANDROID_HOME or sdk.dir in local.properties")
}

private fun newestBuildToolsDir(parent: File): File = parent.listFiles().orEmpty()
    .filter(File::isDirectory)
    .maxWithOrNull(compareBy { versionSortKey(it.name) })
    ?: throw GradleException("No Android SDK build-tools found under $parent")

private fun newestAndroidPlatformJar(platformsDir: File): File = platformsDir.listFiles().orEmpty()
    .filter { it.isDirectory && it.name.startsWith("android-") }
    .mapNotNull { dir ->
        dir.name.removePrefix("android-").substringBefore('.').toIntOrNull()
            ?.let { it to File(dir, "android.jar") }
    }
    .filter { it.second.isFile }
    .maxByOrNull { it.first }
    ?.second
    ?: throw GradleException("No Android platform android.jar found under $platformsDir")

private fun requireTool(buildToolsDir: File, baseName: String): File {
    val windows = System.getProperty("os.name").startsWith("Windows", ignoreCase = true)
    val candidates = if (windows) listOf("$baseName.bat", "$baseName.cmd", "$baseName.exe", baseName) else listOf(baseName)
    return candidates.asSequence()
        .map { File(buildToolsDir, it) }
        .firstOrNull(File::isFile)
        ?: throw GradleException("Android build-tools tool '$baseName' not found in $buildToolsDir")
}

private fun findJdkKeytool(): File {
    val name = if (System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) "keytool.exe" else "keytool"
    return File(System.getProperty("java.home"), "bin/$name")
}

private fun versionSortKey(value: String): String = value.split('.', '-', '_')
    .joinToString(".") { it.toIntOrNull()?.toString()?.padStart(6, '0') ?: it }

private val ANDROID_PACKAGE_NAME_REGEX: Regex =
    Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")

private fun xmlEscape(value: String): String = value
    .replace("&", "&amp;")
    .replace("\"", "&quot;")
    .replace("'", "&apos;")
    .replace("<", "&lt;")
    .replace(">", "&gt;")

private fun redactSensitiveArgs(command: List<String>): String {
    val redacted = mutableListOf<String>()
    var redactNext = false
    for (arg in command) {
        when {
            redactNext -> {
                redacted += "<redacted>"
                redactNext = false
            }
            arg == "-storepass" || arg == "-keypass" || arg == "--ks-pass" || arg == "--key-pass" -> {
                redacted += arg
                redactNext = true
            }
            arg.startsWith("pass:") -> redacted += "pass:<redacted>"
            else -> redacted += arg
        }
    }
    return redacted.joinToString(" ")
}

private fun execChecked(command: List<String>, extraEnv: Map<String, String> = emptyMap()) {
    val builder = ProcessBuilder(command).redirectErrorStream(true)
    val javaHome = System.getProperty("java.home")
    builder.environment()["JAVA_HOME"] = javaHome
    builder.environment()["PATH"] = "$javaHome/bin${File.pathSeparator}${builder.environment()["PATH"].orEmpty()}"
    builder.environment().putAll(extraEnv)
    val process = builder.start()
    val output = process.inputStream.readBytes().toString(Charsets.UTF_8)
    val code = process.waitFor()
    if (code != 0) {
        throw GradleException("Command failed ($code): ${redactSensitiveArgs(command)}\n$output")
    }
}
