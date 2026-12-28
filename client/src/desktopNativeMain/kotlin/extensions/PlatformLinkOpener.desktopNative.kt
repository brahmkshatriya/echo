package dev.brahmkshatriya.echo.app.extensions

import dev.brahmkshatriya.echo.app.platform.desktopCachePath
import dev.brahmkshatriya.echo.app.platform.desktopDeleteQuietly
import dev.brahmkshatriya.echo.app.platform.desktopReadUtf8OrNull
import dev.brahmkshatriya.echo.app.platform.desktopWriteUtf8Atomic
import dev.brahmkshatriya.echo.manifest.EchoLinkRule
import dev.brahmkshatriya.echo.manifest.EchoPackageFormat
import dev.brahmkshatriya.linkopener.DesktopFileAssociation
import dev.brahmkshatriya.linkopener.DesktopLinkOpener
import dev.brahmkshatriya.linkopener.DesktopLinkOpenerConfig
import dev.brahmkshatriya.linkopener.LinkRule
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import dev.brahmkshatriya.linkopener.LinkOpenerStatus as LibraryLinkOpenerStatus

private val ECHO_DESKTOP_FILE_ASSOCIATIONS = listOf(
    DesktopFileAssociation(
        extensions = EchoPackageFormat.entries.map { it.fileExtension },
        mimeType = "application/x-echo-extension",
        description = "Echo Extension Package",
        uti = "dev.brahmkshatriya.echo.extension",
        utiConformsTo = listOf("public.data", "public.zip-archive"),
        setAsDefault = true,
    ),
    DesktopFileAssociation(
        extensions = listOf(
            "mp3", "flac", "ogg", "oga", "opus", "m4a", "m4b", "aac",
            "wav", "aif", "aiff", "webm", "mka", "wma", "wv", "ape",
        ),
        mimeType = "audio/mpeg",
        additionalMimeTypes = listOf(
            "audio/flac", "audio/ogg", "audio/opus", "audio/mp4",
            "audio/aac", "audio/wav", "audio/x-wav", "audio/aiff",
            "audio/webm", "audio/x-matroska", "audio/x-ms-wma",
        ),
        description = "Audio File",
        uti = "public.audio",
        setAsDefault = false,
    ),
)

actual object PlatformLinkOpener {
    private val delegate = DesktopLinkOpener(
        config = DesktopLinkOpenerConfig(
            appName = "Echo",
            appId = "echo",
            appComment = "Music, but better",
            desktopCategories = "AudioVideo;Audio;Player;",
            macOsBundleId = "dev.brahmkshatriya.echo.linkopener",
            macOsBundleName = "Echo Link Opener",
            macOsExecutableName = "echo-link-opener",
            macOsAppSupportDirName = "Echo",
            alwaysRegisteredSchemes = listOf("echo"),
            fileAssociations = ECHO_DESKTOP_FILE_ASSOCIATIONS,
            stateFilePath = desktopCachePath("registered-schemes.txt"),
        ),
    )

    private val _status = MutableStateFlow(delegate.status.value.toAppStatus())
    actual val status: StateFlow<LinkOpenerStatus> = _status.asStateFlow()

    actual suspend fun syncLinkRules(rules: List<EchoLinkRule>) {
        delegate.syncRules(rules.map { it.toLibraryRule() })
        _status.value = delegate.status.value.toAppStatus()
    }

    actual suspend fun installOrUpdate(): Result<Unit> = Result.success(Unit)

    actual fun openDefaultLinkSettings(packageName: String?): Result<Unit> = Result.success(Unit)

    actual suspend fun readClipboardUrlIfSupported(): String? = null

    actual fun refreshClipboardUrlHint() = Unit

    private fun LibraryLinkOpenerStatus.toAppStatus(): LinkOpenerStatus = LinkOpenerStatus(
        supported = true,
        requiresUserInstall = false,
        installed = installed,
        needsUpdate = needsUpdate,
        ruleCount = ruleCount,
        httpHosts = httpHosts,
        customSchemes = customSchemes,
    )

    private fun EchoLinkRule.toLibraryRule(): LinkRule =
        LinkRule(scheme = scheme, host = host, pathPrefix = pathPrefix)
}

internal fun readDesktopLinkIpcFile(fileName: String): String? =
    desktopReadUtf8OrNull(desktopCachePath(fileName))

internal fun writeDesktopLinkIpcFile(fileName: String, content: String) {
    desktopWriteUtf8Atomic(desktopCachePath(fileName), content, privateOwnerOnly = true)
}

internal fun deleteDesktopLinkIpcFileIfMatches(fileName: String, expectedContent: String) {
    val path = desktopCachePath(fileName)
    val current = desktopReadUtf8OrNull(path)?.trim()
    if (current == expectedContent) {
        desktopDeleteQuietly(path)
    }
}
