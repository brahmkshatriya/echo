package dev.brahmkshatriya.echo.core

import dev.brahmkshatriya.echo.app.platform.installFatalCrashHandler
import kotlin.system.exitProcess

/**
 * Entry point for the dedicated headless `echo-core` binary.
 *
 * Linked independently from `echoapp` with zero dependency on Compose UI, Material 3, Skia, or
 * SDL3. Uses native OS tray APIs directly (Linux StatusNotifierItem over D-Bus, Windows
 * Shell_NotifyIconW, macOS NSStatusBar).
 */
fun coreMain(args: Array<String>) {
    installFatalCrashHandler()
    coreConfigureProcessEnvironment(isCore = true)
    val enableTrayAtStartup = ECHO_CORE_NO_TRAY_ARG !in args
    EchoCoreServer.runBlockingMain(
        enableTrayAtStartup = enableTrayAtStartup,
        trayFactory = ::createPlatformCoreTrayBackend,
        shutdownSignalInstaller = ::installPlatformCoreShutdownSignals,
    )
    exitProcess(0)
}
