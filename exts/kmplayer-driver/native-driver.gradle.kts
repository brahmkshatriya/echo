import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipFile
import javax.inject.Inject

/**
 * Self-contained native C KMPlayer driver build task for Linux (`linux-x64`, `linux-arm64`)
 * and Windows (`windows-x64`).
 */
@CacheableTask
abstract class BuildNativeKmPlayerDriverTask : DefaultTask() {
    @get:Inject
    protected abstract val execOperations: ExecOperations

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val nativeSourceDir: DirectoryProperty

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val bridgeKlibFiles: ConfigurableFileCollection

    @get:Input
    abstract val targetPlatform: Property<String>

    @get:Input
    abstract val konanDirPath: Property<String>

    @get:OutputFile
    abstract val outputBinary: RegularFileProperty

    @TaskAction
    fun build() {
        val target = targetPlatform.get()
        val srcDir = nativeSourceDir.get().asFile
        val outFile = outputBinary.get().asFile
        outFile.parentFile.mkdirs()

        val workDir = temporaryDir.apply {
            deleteRecursively()
            mkdirs()
        }
        val bridgeArchive = extractBridgeArchive(target, workDir)
        val konanDeps = File(konanDirPath.get(), "dependencies")

        when (target) {
            "linux-x64" -> buildLinuxDriver(
                srcDir = srcDir,
                bridgeArchive = bridgeArchive,
                workDir = workDir,
                outFile = outFile,
                konanDeps = konanDeps,
                triple = "x86_64-unknown-linux-gnu",
                gccPrefix = "x86_64-unknown-linux-gnu-gcc-",
            )
            "linux-arm64" -> buildLinuxDriver(
                srcDir = srcDir,
                bridgeArchive = bridgeArchive,
                workDir = workDir,
                outFile = outFile,
                konanDeps = konanDeps,
                triple = "aarch64-unknown-linux-gnu",
                gccPrefix = "aarch64-unknown-linux-gnu-gcc-",
            )
            "windows-x64" -> buildWindowsDriver(
                srcDir = srcDir,
                bridgeArchive = bridgeArchive,
                workDir = workDir,
                outFile = outFile,
                konanDeps = konanDeps,
            )
            else -> throw GradleException("Unsupported native driver target '$target'")
        }
        outFile.setExecutable(true, false)
    }

    private fun extractBridgeArchive(target: String, workDir: File): File {
        val bridgeEntry = when (target) {
            "linux-x64" -> "default/targets/linux_x64/included/libkmplayer_gst_bridge.a" to "libkmplayer_gst_bridge.a"
            "linux-arm64" -> "default/targets/linux_arm64/included/libkmplayer_gst_bridge.a" to "libkmplayer_gst_bridge.a"
            "windows-x64" -> "default/targets/mingw_x64/included/libkmplayer_mf_bridge.a" to "libkmplayer_mf_bridge.a"
            else -> throw GradleException("No bridge entry mapping for '$target'")
        }
        val entryPath = bridgeEntry.first
        val fileName = bridgeEntry.second
        val klib = bridgeKlibFiles.files.firstOrNull(File::isFile)
            ?: throw GradleException("Missing KMPlayer cinterop klib for $target")
        val dest = File(workDir, fileName)
        ZipFile(klib).use { zip ->
            val entry = zip.getEntry(entryPath)
                ?: throw GradleException("Missing '$entryPath' inside ${klib.name}")
            zip.getInputStream(entry).use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
            }
        }
        return dest
    }

    private fun buildLinuxDriver(
        srcDir: File,
        bridgeArchive: File,
        workDir: File,
        outFile: File,
        konanDeps: File,
        triple: String,
        gccPrefix: String,
    ) {
        val sources = linuxSourceFiles(srcDir)
        val includeFlags = listOf("-I${srcDir.absolutePath}", "-I${File(srcDir, "include").absolutePath}")
        val konanClang = findKonanTool(konanDeps, Regex("llvm-\\d+-x86_64-linux-essentials-.*"), "bin/clang")
        val konanGccDir = findKonanDir(konanDeps, gccPrefix)
        val sysroot = konanGccDir?.resolve("$triple/sysroot")?.takeIf(File::isDirectory)

        if (konanClang != null && konanGccDir != null && sysroot != null) {
            val baseFlags = listOf(
                konanClang.absolutePath,
                "--target=$triple",
                "--gcc-toolchain=${konanGccDir.absolutePath}",
                "--sysroot=${sysroot.absolutePath}",
                "-fuse-ld=lld",
            )
            val nmTool = konanGccDir.resolve("bin/$triple-nm").takeIf(File::isFile)?.absolutePath ?: "nm"
            val stubDir = generateGStreamerStubs(bridgeArchive, nmTool, baseFlags, File(workDir, "stubs"))
            runCmd(
                baseFlags + listOf(
                    "-std=c11", "-O2", "-fPIE", "-Wall", "-Wextra", "-Werror",
                    "-ffunction-sections", "-fdata-sections",
                ) + includeFlags + sources.map(File::getAbsolutePath) + listOf(
                    bridgeArchive.absolutePath,
                    "-L${stubDir.absolutePath}",
                    "-pie",
                    "-Wl,--gc-sections", "-Wl,--as-needed", "-Wl,--strip-all",
                    "-lgstapp-1.0", "-lgstvideo-1.0", "-lgstreamer-1.0", "-lgobject-2.0", "-lglib-2.0",
                    "-lm", "-lpthread", "-ldl",
                    "-o", outFile.absolutePath,
                ),
            )
            return
        }

        val hostOs = System.getProperty("os.name").orEmpty().lowercase()
        val hostArch = System.getProperty("os.arch").orEmpty().lowercase()
        val matchesHost = hostOs.contains("linux") && (
            (triple.startsWith("x86_64") && hostArch in setOf("amd64", "x86_64")) ||
                (triple.startsWith("aarch64") && hostArch in setOf("aarch64", "arm64"))
            )
        if (!matchesHost) {
            throw GradleException(
                "No Konan Linux toolchain found for $triple in ${konanDeps.absolutePath} and host cannot build natively.",
            )
        }
        runCmd(
            listOf(
                "cc", "-std=c11", "-O2", "-fPIE", "-Wall", "-Wextra", "-Werror",
                "-ffunction-sections", "-fdata-sections",
            ) + includeFlags + sources.map(File::getAbsolutePath) + listOf(
                bridgeArchive.absolutePath,
                "-pie",
                "-Wl,--gc-sections", "-Wl,--as-needed", "-Wl,--strip-all",
                "-lgstapp-1.0", "-lgstvideo-1.0", "-lgstreamer-1.0", "-lgobject-2.0", "-lglib-2.0",
                "-lm", "-lpthread", "-ldl",
                "-o", outFile.absolutePath,
            ),
        )
    }

    private fun generateGStreamerStubs(
        bridgeArchive: File,
        nmTool: String,
        clangBase: List<String>,
        stubDir: File,
    ): File {
        stubDir.mkdirs()
        val nmOutput = ByteArrayOutputStream()
        execOperations.exec {
            commandLine(nmTool, "-u", bridgeArchive.absolutePath)
            standardOutput = nmOutput
        }.assertNormalExitValue()

        val undefinedSyms = nmOutput.toString(Charsets.UTF_8)
            .lineSequence()
            .map(String::trim)
            .filter { it.startsWith("U ") }
            .map { it.substringAfterLast(' ').trim() }
            .filter(String::isNotEmpty)
            .toSortedSet()

        val buckets = linkedMapOf(
            "libgstapp-1.0.so.0" to mutableListOf<String>(),
            "libgstvideo-1.0.so.0" to mutableListOf<String>(),
            "libgstreamer-1.0.so.0" to mutableListOf<String>(),
            "libgobject-2.0.so.0" to mutableListOf<String>(),
            "libglib-2.0.so.0" to mutableListOf<String>(),
        )
        for (sym in undefinedSyms) {
            val lib = classifyGStreamerSymbol(sym) ?: continue
            buckets.getValue(lib).add(sym)
        }
        for (soname in buckets.keys) {
            val syms = buckets.getValue(soname)
            val srcFile = File(stubDir, "$soname.c")
            srcFile.writeText(syms.joinToString("\n") { "void $it(void) {}" } + "\n")
            val soFile = File(stubDir, soname)
            runCmd(
                clangBase + listOf(
                    "-shared", "-fPIC", "-Wl,-soname,$soname",
                    "-o", soFile.absolutePath, srcFile.absolutePath,
                ),
            )
            val linkName = File(stubDir, soname.removeSuffix(".0"))
            linkName.delete()
            soFile.copyTo(linkName, overwrite = true)
        }
        return stubDir
    }

    private fun classifyGStreamerSymbol(sym: String): String? = when {
        sym.startsWith("gst_app_") -> "libgstapp-1.0.so.0"
        sym.startsWith("gst_video_") -> "libgstvideo-1.0.so.0"
        sym.startsWith("gst_") || sym.startsWith("_gst_") -> "libgstreamer-1.0.so.0"
        sym.startsWith("g_object_") || sym.startsWith("g_signal_") ||
            sym.startsWith("g_type_") || sym.startsWith("g_value_") || sym.startsWith("g_param_") -> "libgobject-2.0.so.0"
        sym.startsWith("g_") -> "libglib-2.0.so.0"
        else -> null
    }

    private fun buildWindowsDriver(
        srcDir: File,
        bridgeArchive: File,
        workDir: File,
        outFile: File,
        konanDeps: File,
    ) {
        val sources = windowsSourceFiles(srcDir)
        val objDir = File(workDir, "obj").apply { mkdirs() }
        val includeFlags = listOf("-I${srcDir.absolutePath}", "-I${File(srcDir, "include").absolutePath}")
        val hostOs = System.getProperty("os.name").orEmpty().lowercase()
        val isWindowsHost = hostOs.contains("win")
        val mingwSysroot = findKonanDir(konanDeps, "msys2-mingw-w64-x86_64-")
        var extraPathDir: File? = null

        val toolchain = if (isWindowsHost) {
            val konanClang = findKonanTool(konanDeps, Regex("llvm-\\d+-x86_64-windows-.*"), "bin/clang.exe")
            val konanClangxx = konanClang?.parentFile?.resolve("clang++.exe")?.takeIf(File::isFile)
            val konanLld = konanClang?.parentFile?.resolve("ld.lld.exe")?.takeIf(File::isFile)
            val mingwGcc = mingwSysroot?.resolve("bin/gcc.exe")?.takeIf(File::isFile)
            val mingwGxx = mingwSysroot?.resolve("bin/g++.exe")?.takeIf(File::isFile)
            when {
                konanClang != null && konanClangxx != null && konanLld != null && mingwSysroot != null -> {
                    val flags = listOf("--target=x86_64-w64-windows-gnu", "--sysroot=${mingwSysroot.absolutePath}")
                    (listOf(konanClang.absolutePath) + flags) to (listOf(konanClangxx.absolutePath) + flags + listOf("-fuse-ld=lld"))
                }
                mingwGcc != null && mingwGxx != null -> {
                    extraPathDir = mingwGcc.parentFile
                    listOf(mingwGcc.absolutePath) to listOf(mingwGxx.absolutePath)
                }
                else -> {
                    listOf("clang", "--target=x86_64-w64-windows-gnu") to
                        listOf("clang++", "--target=x86_64-w64-windows-gnu")
                }
            }
        } else {
            val clang = findKonanTool(konanDeps, Regex("llvm-\\d+-x86_64-linux-essentials-.*"), "bin/clang")
                ?: throw GradleException("No Konan LLVM clang found in ${konanDeps.absolutePath} for Windows cross-compile")
            val clangxx = File(clang.parentFile, "clang++")
            val sysroot = mingwSysroot
                ?: throw GradleException("No Konan MinGW sysroot found in ${konanDeps.absolutePath}")
            val flags = listOf("--target=x86_64-w64-windows-gnu", "--sysroot=${sysroot.absolutePath}")
            (listOf(clang.absolutePath) + flags) to (listOf(clangxx.absolutePath) + flags + listOf("-fuse-ld=lld"))
        }
        val cCompiler = toolchain.first
        val cxxLinker = toolchain.second

        val objFiles = sources.map { src ->
            val obj = File(objDir, "${src.nameWithoutExtension}.o")
            runCmd(
                cCompiler + listOf(
                    "-std=c11", "-O2", "-Wall", "-Wextra", "-Werror",
                    "-ffunction-sections", "-fdata-sections",
                    "-D_WIN32_WINNT=0x0A00", "-DWINVER=0x0A00", "-DWIN32_LEAN_AND_MEAN",
                ) + includeFlags + listOf("-c", src.absolutePath, "-o", obj.absolutePath),
                extraPathDir = extraPathDir,
            )
            obj
        }

        runCmd(
            cxxLinker + objFiles.map(File::getAbsolutePath) + listOf(
                bridgeArchive.absolutePath,
                "-Wl,--gc-sections", "-s", "-static",
                "-lmfplat", "-lmfuuid", "-luuid", "-lole32", "-loleaut32",
                "-ld3d11", "-ldxgi", "-lwinhttp", "-lws2_32", "-lpthread",
                "-o", outFile.absolutePath,
            ),
            extraPathDir = extraPathDir,
        )
    }

    private fun linuxSourceFiles(srcDir: File): List<File> = listOf(
        "driver_cbor.c",
        "driver_audio_info.c",
        "driver_platform_common.c",
        "driver_platform_posix.c",
        "driver_fft.c",
        "driver_shm_linux.c",
        "driver_backend_common.c",
        "driver_backend_gst.c",
        "driver_main.c",
    ).map { File(srcDir, it) }

    private fun windowsSourceFiles(srcDir: File): List<File> = listOf(
        "driver_cbor.c",
        "driver_audio_info.c",
        "driver_platform_common.c",
        "driver_platform_win.c",
        "driver_fft.c",
        "driver_shm_stub.c",
        "driver_backend_common.c",
        "driver_backend_mf.c",
        "driver_main.c",
    ).map { File(srcDir, it) }

    private fun findKonanDir(konanDeps: File, prefix: String): File? =
        konanDeps.listFiles()
            ?.filter { it.isDirectory && it.name.startsWith(prefix) }
            ?.maxByOrNull(File::getName)

    private fun findKonanTool(konanDeps: File, dirPattern: Regex, relPath: String): File? =
        konanDeps.listFiles()
            ?.filter { it.isDirectory && dirPattern.matches(it.name) }
            ?.sortedByDescending(File::getName)
            ?.map { it.resolve(relPath) }
            ?.firstOrNull(File::isFile)

    private fun runCmd(args: List<String>, extraPathDir: File? = null) {
        execOperations.exec {
            commandLine(args)
            if (extraPathDir != null) {
                val pathKey = System.getenv().keys.firstOrNull { it.equals("PATH", ignoreCase = true) } ?: "PATH"
                val currentPath = System.getenv(pathKey).orEmpty()
                val newPath = if (currentPath.isEmpty()) {
                    extraPathDir.absolutePath
                } else {
                    "${extraPathDir.absolutePath}${File.pathSeparator}$currentPath"
                }
                environment(pathKey, newPath)
            }
        }.assertNormalExitValue()
    }
}

val kmplayerVersion = extensions.getByType<VersionCatalogsExtension>()
    .named("libs")
    .findVersion("kmplayer")
    .get()
    .requiredVersion
val konanDirProvider = providers.environmentVariable("KONAN_DATA_DIR")
    .orElse(File(System.getProperty("user.home"), ".konan").absolutePath)

data class NativeKmPlayerTargetSpec(
    val configName: String,
    val taskName: String,
    val platform: String,
    val taskDescription: String,
    val klibArtifact: String,
    val outputPath: String,
    val konanPrepTask: String,
)

val nativeKmPlayerTargets = listOf(
    NativeKmPlayerTargetSpec(
        configName = "kmplayerBridgeLinuxX64",
        taskName = "buildNativeDriverLinuxX64",
        platform = "linux-x64",
        taskDescription = "Builds the thin C KMPlayer driver executable for Linux x64.",
        klibArtifact = "dev.brahmkshatriya.kmplayer:kmplayer-linuxx64:$kmplayerVersion:cinterop-KMPlayerGStreamer@klib",
        outputPath = "native-driver/linux-x64/kmplayer-driver",
        konanPrepTask = ":core:compileKotlinLinuxX64",
    ),
    NativeKmPlayerTargetSpec(
        configName = "kmplayerBridgeLinuxArm64",
        taskName = "buildNativeDriverLinuxArm64",
        platform = "linux-arm64",
        taskDescription = "Builds the thin C KMPlayer driver executable for Linux ARM64.",
        klibArtifact = "dev.brahmkshatriya.kmplayer:kmplayer-linuxarm64:$kmplayerVersion:cinterop-KMPlayerGStreamer@klib",
        outputPath = "native-driver/linux-arm64/kmplayer-driver",
        konanPrepTask = ":core:compileKotlinLinuxArm64",
    ),
    NativeKmPlayerTargetSpec(
        configName = "kmplayerBridgeWindowsX64",
        taskName = "buildNativeDriverWindowsX64",
        platform = "windows-x64",
        taskDescription = "Builds the thin C KMPlayer driver executable for Windows x64.",
        klibArtifact = "dev.brahmkshatriya.kmplayer:kmplayer-mingwx64:$kmplayerVersion:cinterop-KMPlayerMediaFoundation@klib",
        outputPath = "native-driver/windows-x64/kmplayer-driver.exe",
        konanPrepTask = ":core:compileKotlinMingwX64",
    ),
)

for ((configName, taskName, platform, taskDescription, klibArtifact, outputPath, konanPrepTask) in nativeKmPlayerTargets) {
    val cfg = configurations.create(configName) {
        isCanBeConsumed = false
        isCanBeResolved = true
        isTransitive = false
    }
    dependencies.add(cfg.name, klibArtifact)
    tasks.register<BuildNativeKmPlayerDriverTask>(taskName) {
        group = "echo"
        description = taskDescription
        dependsOn(konanPrepTask)
        nativeSourceDir.set(layout.projectDirectory.dir("src/native"))
        bridgeKlibFiles.from(cfg)
        targetPlatform.set(platform)
        konanDirPath.set(konanDirProvider)
        outputBinary.set(layout.buildDirectory.file(outputPath))
    }
}
