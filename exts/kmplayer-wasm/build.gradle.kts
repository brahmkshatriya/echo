plugins {
    id("dev.brahmkshatriya.echo.wasm")
}

group = property("GROUP").toString() + ".extensions"
version = property("VERSION").toString()

val hostOs = System.getProperty("os.name").orEmpty().lowercase()
val hostArch = System.getProperty("os.arch").orEmpty().lowercase()
val driverProject = project(":exts:kmplayer-driver")
val driverBuildDir = driverProject.layout.buildDirectory

val linuxX64DriverBin = driverBuildDir.file("native-driver/linux-x64/kmplayer-driver")
val linuxArm64DriverBin = driverBuildDir.file("native-driver/linux-arm64/kmplayer-driver")
val windowsX64DriverBin = driverBuildDir.file("native-driver/windows-x64/kmplayer-driver.exe")
val macosArm64DriverBin = driverBuildDir.file("bin/macosArm64/releaseExecutable/kmplayer-driver.kexe")
val androidDriverDex = driverBuildDir.file("echo-android-driver/kmplayer-driver.jar")

val bundleAndroidDriver = providers.gradleProperty("echoBundleAndroidDriver").orNull != "false"

val bundleLinuxX64Driver = hostOs.contains("linux") && hostArch in setOf("amd64", "x86_64")
val bundleLinuxArm64Driver = hostOs.contains("linux") && (
    hostArch in setOf("aarch64", "arm64") ||
        providers.gradleProperty("echoBundleLinuxArm64Driver").orNull == "true"
    )
val bundleWindowsX64Driver = hostOs.contains("win") || providers.gradleProperty("echoBundleWindowsDriver").orNull == "true"
val bundleMacosArm64Driver = (hostOs.contains("mac") || hostOs.contains("darwin")) && hostArch in setOf("aarch64", "arm64")

echoExtensionRepo {
    packageId = "dev.brahmkshatriya.echo.kmplayer"
    version = "0.1.0"
    versionCode = 1
    minEchoVersion = "0.0.1"
    author("Echo Team")
    repoUrl = "https://github.com/brahmkshatriya/kmplayer"
    license = "GPL-3.0"

    extension("kmplayer") {
        name = "KMPlayer"
        description = "Audio, video & HLS"
        icon = "icon.png"
        tags("Player", "Audio", "Video", "HLS")
        permissions {
            nativeDriver()
        }
    }

    drivers {
        webJs(
            platform = "web",
            file = layout.projectDirectory.file("drivers/web/kmplayer-driver.mjs").asFile,
        )
        androidDex(
            platform = "android",
            file = androidDriverDex.get().asFile,
            entryClass = "dev.brahmkshatriya.echo.extensions.kmplayer.driver.KmPlayerAndroidDriver",
            builtBy = ":exts:kmplayer-driver:buildAndroidDriverDex",
            includeInUniversal = bundleAndroidDriver,
        )
        desktopProcess(
            platform = "linux-x64",
            executable = linuxX64DriverBin.get().asFile,
            builtBy = ":exts:kmplayer-driver:buildNativeDriverLinuxX64",
            includeInUniversal = bundleLinuxX64Driver,
        )
        desktopProcess(
            platform = "linux-arm64",
            executable = linuxArm64DriverBin.get().asFile,
            builtBy = ":exts:kmplayer-driver:buildNativeDriverLinuxArm64",
            includeInUniversal = bundleLinuxArm64Driver,
        )
        desktopProcess(
            platform = "windows-x64",
            executable = windowsX64DriverBin.get().asFile,
            builtBy = ":exts:kmplayer-driver:buildNativeDriverWindowsX64",
            includeInUniversal = bundleWindowsX64Driver,
        )
        desktopProcess(
            platform = "macos-arm64",
            executable = macosArm64DriverBin.get().asFile,
            builtBy = ":exts:kmplayer-driver:linkReleaseExecutableMacosArm64",
            includeInUniversal = bundleMacosArm64Driver,
        )
    }
}
