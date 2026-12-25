@file:OptIn(ExperimentalForeignApi::class, ExperimentalNativeApi::class)

package dev.brahmkshatriya.echo.app.extensions

import dev.brahmkshatriya.echo.app.platform.desktopCacheDir
import dev.brahmkshatriya.echo.app.platform.desktopCachePath
import dev.brahmkshatriya.echo.app.platform.desktopDeleteQuietly
import dev.brahmkshatriya.echo.app.platform.desktopEnsureDirectories
import dev.brahmkshatriya.echo.app.platform.desktopEnv
import dev.brahmkshatriya.echo.app.platform.desktopIsExistingRegularFile
import dev.brahmkshatriya.echo.app.platform.desktopReadUtf8OrNull
import dev.brahmkshatriya.echo.app.platform.desktopWriteUtf8Atomic
import dev.brahmkshatriya.echo.app.platform.generateDesktopCsprngHex
import dev.brahmkshatriya.echo.manifest.EchoLinkRule
import dev.brahmkshatriya.echo.manifest.canonicalizeLinkRules
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.OsFamily
import kotlin.native.Platform as NativePlatform
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.toKString
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path.Companion.toPath
import platform.posix.getpid
import platform.posix.system
import sdl3.SDL_GetBasePath

private val VALID_SCHEME_REGEX = Regex("^[a-z][a-z0-9+.-]{0,63}$")

private fun sanitizeValidSchemes(rawSchemes: Iterable<String>): List<String> =
    rawSchemes
        .map { it.trim().lowercase() }
        .filter { VALID_SCHEME_REGEX.matches(it) }
        .distinct()

actual object PlatformLinkOpener {
    private val _status = MutableStateFlow(
        LinkOpenerStatus(
            supported = true,
            requiresUserInstall = false,
            installed = true,
            customSchemes = listOf("echo"),
        ),
    )
    actual val status: StateFlow<LinkOpenerStatus> = _status.asStateFlow()

    actual suspend fun syncLinkRules(rules: List<EchoLinkRule>) {
        val canonical = canonicalizeLinkRules(rules)
        // Desktop OS integration handles echo:// + validated custom:// schemes only (never http/https).
        val customSchemes = canonical
            .filter { !it.isHttpOrHttps }
            .map { it.scheme }
        val schemesToRegister = sanitizeValidSchemes(listOf("echo") + customSchemes)

        withContext(Dispatchers.IO) {
            when (NativePlatform.osFamily) {
                OsFamily.LINUX -> registerLinuxDesktopSchemes(schemesToRegister)
                OsFamily.WINDOWS -> registerWindowsRegistrySchemes(schemesToRegister)
                OsFamily.MACOSX -> registerMacOsBundleSchemes(schemesToRegister)
                else -> Unit
            }
        }

        _status.value = LinkOpenerStatus(
            supported = true,
            requiresUserInstall = false,
            installed = true,
            needsUpdate = false,
            ruleCount = canonical.size,
            httpHosts = emptyList(),
            customSchemes = schemesToRegister,
        )
    }

    actual suspend fun installOrUpdate(): Result<Unit> = Result.success(Unit)

    actual fun openDefaultLinkSettings(packageName: String?): Result<Unit> = Result.success(Unit)

    actual suspend fun readClipboardUrlIfSupported(): String? = null

    actual fun refreshClipboardUrlHint() = Unit
}

private fun registerLinuxDesktopSchemes(rawSchemes: List<String>) {
    val schemes = sanitizeValidSchemes(rawSchemes)
    if (schemes.isEmpty()) return
    val home = desktopEnv("HOME")?.trimEnd('/') ?: return
    val appsDir = desktopEnv("XDG_DATA_HOME")?.trimEnd('/')?.let { "$it/applications" }
        ?: "$home/.local/share/applications"
    desktopEnsureDirectories(appsDir)

    val exePath = readLinuxSelfExe() ?: "echo"
    val mimeTypes = schemes.joinToString(";") { "x-scheme-handler/$it" } + ";"
    val desktopContent = buildString {
        appendLine("[Desktop Entry]")
        appendLine("Type=Application")
        appendLine("Name=Echo")
        appendLine("Comment=Music, but better")
        appendLine("Exec=${escapeDesktopExecArg(exePath)} %u")
        appendLine("Terminal=false")
        appendLine("NoDisplay=true")
        appendLine("Categories=AudioVideo;Audio;Player;")
        appendLine("MimeType=$mimeTypes")
    }
    val desktopFile = "$appsDir/echo-link-opener.desktop"
    desktopWriteUtf8Atomic(desktopFile, desktopContent)

    system("update-desktop-database ${shellQuote(appsDir)} >/dev/null 2>&1")
    for (scheme in schemes) {
        system("xdg-mime default echo-link-opener.desktop ${shellQuote("x-scheme-handler/$scheme")} >/dev/null 2>&1")
    }
}

private fun readLinuxSelfExe(): String? = runCatching {
    FileSystem.SYSTEM.canonicalize("/proc/self/exe".toPath()).toString().takeIf(String::isNotBlank)
}.getOrNull()

private fun registerWindowsRegistrySchemes(rawSchemes: List<String>) {
    val schemes = sanitizeValidSchemes(rawSchemes)
    if (schemes.isEmpty()) return
    val statePath = desktopCachePath("registered-schemes.txt")
    val previous = desktopReadUtf8OrNull(statePath)
        ?.lineSequence()
        ?.let { seq -> sanitizeValidSchemes(seq.asIterable()) }
        ?.toSet()
        ?: emptySet()

    val desired = schemes.toSet()
    for (removed in previous - desired) {
        if (removed == "echo") continue
        system("reg delete \"HKCU\\Software\\Classes\\$removed\" /f >nul 2>&1")
    }

    val exePath = readWindowsSelfExe() ?: "echo.exe"
    val openCmd = "\"$exePath\" \"%1\""
    for (scheme in schemes) {
        val base = "HKCU\\Software\\Classes\\$scheme"
        system("reg add \"$base\" /ve /d \"URL:Echo Protocol\" /f >nul 2>&1")
        system("reg add \"$base\" /v \"URL Protocol\" /d \"\" /f >nul 2>&1")
        system("reg add \"$base\\shell\\open\\command\" /ve /d \"${openCmd.replace("\"", "\\\"")}\" /f >nul 2>&1")
    }

    desktopEnsureDirectories(desktopCacheDir())
    desktopWriteUtf8Atomic(statePath, schemes.joinToString("\n"))
}

private fun readWindowsSelfExe(): String? {
    val baseDir = SDL_GetBasePath()?.toKString()?.trimEnd('/', '\\')?.takeIf(String::isNotBlank)
    if (baseDir != null) {
        for (name in listOf("echo.exe", "Echo.exe", "desktop.exe")) {
            val candidate = "$baseDir\\$name"
            if (desktopIsExistingRegularFile(candidate)) return candidate
        }
    }
    desktopEnsureDirectories(desktopCacheDir())
    val pid = getpid()
    val tmp = desktopCachePath("self-exe-$pid-${generateDesktopCsprngHex(8)}.tmp")
    return try {
        system("powershell -NoProfile -Command \"(Get-Process -Id $pid).Path\" > \"$tmp\" 2>nul")
        desktopReadUtf8OrNull(tmp)?.trim()?.takeIf(String::isNotEmpty)
    } finally {
        desktopDeleteQuietly(tmp)
    }
}

private fun registerMacOsBundleSchemes(rawSchemes: List<String>) {
    val schemes = sanitizeValidSchemes(rawSchemes)
    if (schemes.isEmpty()) return
    val home = desktopEnv("HOME")?.trimEnd('/') ?: return
    val appDir = "$home/Library/Application Support/Echo/Echo Link Opener.app"
    val contentsDir = "$appDir/Contents"
    val macOsDir = "$contentsDir/MacOS"
    desktopEnsureDirectories(macOsDir)

    val schemeItems = schemes.joinToString("\n") { s -> "                <string>$s</string>" }
    val infoPlist = """
        <?xml version="1.0" encoding="UTF-8"?>
        <!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
        <plist version="1.0">
        <dict>
            <key>CFBundleIdentifier</key>
            <string>dev.brahmkshatriya.echo.linkopener</string>
            <key>CFBundleName</key>
            <string>Echo Link Opener</string>
            <key>CFBundleExecutable</key>
            <string>echo-link-opener</string>
            <key>CFBundlePackageType</key>
            <string>APPL</string>
            <key>LSBackgroundOnly</key>
            <true/>
            <key>CFBundleURLTypes</key>
            <array>
                <dict>
                    <key>CFBundleURLName</key>
                    <string>dev.brahmkshatriya.echo.links</string>
                    <key>CFBundleURLSchemes</key>
                    <array>
        $schemeItems
                    </array>
                </dict>
            </array>
        </dict>
        </plist>
    """.trimIndent()
    desktopWriteUtf8Atomic("$contentsDir/Info.plist", infoPlist)

    val exeScript = """
        #!/bin/sh
        open -a Echo "$@"
    """.trimIndent() + "\n"
    val scriptPath = "$macOsDir/echo-link-opener"
    desktopWriteUtf8Atomic(scriptPath, exeScript)
    system("chmod +x ${shellQuote(scriptPath)} >/dev/null 2>&1")
    val lsregister = "/System/Library/Frameworks/CoreServices.framework/Frameworks/LaunchServices.framework/Support/lsregister"
    system("${shellQuote(lsregister)} -f ${shellQuote(appDir)} >/dev/null 2>&1")
}

private fun shellQuote(arg: String): String = "'" + arg.replace("'", "'\\''") + "'"

private fun escapeDesktopExecArg(arg: String): String =
    if (arg.any { it.isWhitespace() || it == '"' || it == '\\' }) {
        "\"" + arg.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    } else {
        arg
    }

internal fun readDesktopLinkIpcFile(fileName: String): String? =
    desktopReadUtf8OrNull(desktopCachePath(fileName))

internal fun writeDesktopLinkIpcFile(fileName: String, content: String) {
    desktopEnsureDirectories(desktopCacheDir())
    desktopWriteUtf8Atomic(desktopCachePath(fileName), content, privateOwnerOnly = true)
}

internal fun deleteDesktopLinkIpcFileIfMatches(fileName: String, expectedContent: String) {
    val path = desktopCachePath(fileName)
    val current = desktopReadUtf8OrNull(path)?.trim()
    if (current == expectedContent) {
        desktopDeleteQuietly(path)
    }
}
