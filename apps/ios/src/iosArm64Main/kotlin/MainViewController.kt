package dev.brahmkshatriya.echo

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.window.ComposeUIViewController
import dev.brahmkshatriya.echo.app.extensions.EchoAppRuntime
import dev.brahmkshatriya.echo.app.extensions.ExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.ExtensionPlaybackBridge
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionPlaybackBridge
import dev.brahmkshatriya.echo.app.extensions.PlatformLinkOpener
import dev.brahmkshatriya.echo.app.platform.IosApp
import dev.brahmkshatriya.echo.app.platform.LocalWindowFullscreenControl
import dev.brahmkshatriya.echo.app.platform.PlaybackComponent
import dev.brahmkshatriya.echo.app.platform.WindowFullscreenControl
import dev.brahmkshatriya.echo.app.platform.createPlaybackComponent
import dev.brahmkshatriya.echo.app.platform.installFatalCrashHandler
import dev.brahmkshatriya.echo.app.playback.LocalAudioFile
import dev.brahmkshatriya.echo.app.playback.guessAudioMimeType
import dev.brahmkshatriya.echo.app.playback.isPlayableAudioFile
import dev.brahmkshatriya.echo.app.playback.playLocalAudioFiles
import dev.brahmkshatriya.echo.app.ui.AppActivityStatusController
import dev.brahmkshatriya.echo.app.ui.LocalAppActivityStatus
import dev.brahmkshatriya.echo.app.ui.LocalPlaybackComponent
import dev.brahmkshatriya.echo.app.ui.shortcuts.EchoKeyStroke
import dev.brahmkshatriya.echo.app.ui.shortcuts.EchoShortcutController
import dev.brahmkshatriya.echo.app.ui.shortcuts.LocalEchoShortcutController
import dev.brahmkshatriya.echo.extensions.kmplayer.driver.createKmPlayerIosDriverHost
import dev.brahmkshatriya.echo.manifest.EchoPackageFormat
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path.Companion.toPath
import platform.Foundation.NSFileManager
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUUID
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationWillEnterForegroundNotification
import platform.UIKit.UIKeyModifierAlternate
import platform.UIKit.UIKeyModifierCommand
import platform.UIKit.UIKeyModifierControl
import platform.UIKit.UIKeyModifierShift
import platform.UIKit.UIPress
import platform.UIKit.UIPressPhase.UIPressPhaseBegan
import platform.UIKit.UIPressPhase.UIPressPhaseCancelled
import platform.UIKit.UIPressPhase.UIPressPhaseEnded
import platform.UIKit.UIPressTypeDownArrow
import platform.UIKit.UIPressTypeLeftArrow
import platform.UIKit.UIPressTypeMenu
import platform.UIKit.UIPressTypePageDown
import platform.UIKit.UIPressTypePageUp
import platform.UIKit.UIPressTypePlayPause
import platform.UIKit.UIPressTypeRightArrow
import platform.UIKit.UIPressTypeSelect
import platform.UIKit.UIPressTypeUpArrow
import platform.UIKit.UIPressesEvent
import platform.UIKit.UIViewAutoresizingFlexibleHeight
import platform.UIKit.UIViewAutoresizingFlexibleWidth
import platform.UIKit.UIViewController
import platform.UIKit.addChildViewController
import platform.UIKit.didMoveToParentViewController

/** Retained by the SwiftUI application, independently of its view controllers. */
class EchoApplication : AutoCloseable {
    init {
        installFatalCrashHandler()
    }

    private val runtime = EchoAppRuntime.create(
        playback = createPlaybackComponent(),
        inProcessDrivers = mapOf(
            "kmplayer" to ::createKmPlayerIosDriverHost,
        ),
    )

    val playback: PlaybackComponent get() = runtime.playback
    val extensions: ExtensionComponent get() = runtime.extensions
    val playbackBridge: ExtensionPlaybackBridge get() = runtime.playbackBridge
    val activityStatus = AppActivityStatusController()

    private val backgroundObserver = NSNotificationCenter.defaultCenter.addObserverForName(
        name = UIApplicationDidEnterBackgroundNotification,
        `object` = null,
        queue = NSOperationQueue.mainQueue,
    ) { _ ->
        extensions.setAppInForeground(false)
        playback.session.scope.launch {
            playbackBridge.flushPlaybackPosition()
        }
    }

    private val foregroundObserver = NSNotificationCenter.defaultCenter.addObserverForName(
        name = UIApplicationWillEnterForegroundNotification,
        `object` = null,
        queue = NSOperationQueue.mainQueue,
    ) { _ ->
        extensions.setAppInForeground(true)
    }

    @Suppress("unused")
    fun handleIncomingUrl(url: String) {
        playback.session.scope.launch {
            if (url.startsWith("file://", ignoreCase = true)) {
                handleIncomingFileUrl(url)
            } else {
                val result = activityStatus.runActivity("Opening link…") {
                    extensions.handleIncomingUrl(url)
                }
                result.onSuccess { resolved ->
                    if (resolved == null) {
                        extensions.postMessage("echo", "No extension could open this link")
                    }
                }.onFailure { err ->
                    extensions.postMessage("echo", err.message ?: "Could not open link")
                }
            }
        }
    }

    @OptIn(ExperimentalForeignApi::class)
    private suspend fun handleIncomingFileUrl(urlString: String) {
        val sourceUrl = NSURL.URLWithString(urlString) ?: return
        val accessed = sourceUrl.startAccessingSecurityScopedResource()
        val copied = try {
            withContext(Dispatchers.IO) { copyIncomingIosFile(sourceUrl) }
        } finally {
            if (accessed) sourceUrl.stopAccessingSecurityScopedResource()
        } ?: return

        if (EchoPackageFormat.fromFileName(copied.fileName) != null) {
            val token = activityStatus.beginExtensionInstall(
                label = copied.fileName,
                stage = "Reading file…",
                isActive = true,
            )
            val result = try {
                val bytes = runCatching {
                    withContext(Dispatchers.IO) {
                        FileSystem.SYSTEM.read(copied.destPath.toPath()) { readByteArray() }
                    }
                }.getOrNull() ?: return
                token.update(stage = "Installing…", isActive = true)
                extensions.installFromBytes(copied.fileName, bytes)
            } finally {
                token.finish()
            }
            result.onFailure { err ->
                extensions.postMessage("echo", "Install failed: ${err.message}")
            }
            return
        }
        if (isPlayableAudioFile(copied.fileName)) {
            activityStatus.runActivity("Opening audio…") {
                playbackBridge.ensureReadyForPlayback()
                playback.session.playLocalAudioFiles(
                    listOf(
                        LocalAudioFile(
                            uri = copied.destUri,
                            fileName = copied.fileName,
                            mimeType = guessAudioMimeType(copied.fileName),
                        ),
                    ),
                )
            }
        }
    }

    @OptIn(ExperimentalForeignApi::class)
    private fun copyIncomingIosFile(sourceUrl: NSURL): CopiedIncomingIosFile? {
        val fileManager = NSFileManager.defaultManager
        val baseDir = "${NSTemporaryDirectory().trimEnd('/')}/echo-open"
        fileManager.createDirectoryAtPath(
            path = baseDir,
            withIntermediateDirectories = true,
            attributes = null,
            error = null,
        )
        val rawName = sourceUrl.lastPathComponent?.takeIf(String::isNotBlank) ?: "audio"
        val safeName = rawName.replace('/', '_').replace('\\', '_')
        val destPath = "$baseDir/${NSUUID().UUIDString.take(8)}-$safeName"
        val destUrl = NSURL.fileURLWithPath(destPath)
        if (!fileManager.copyItemAtURL(sourceUrl, toURL = destUrl, error = null)) return null
        val uri = destUrl.absoluteString ?: "file://$destPath"
        return CopiedIncomingIosFile(fileName = safeName, destPath = destPath, destUri = uri)
    }

    private data class CopiedIncomingIosFile(
        val fileName: String,
        val destPath: String,
        val destUri: String,
    )

    @Suppress("unused")
    fun refreshClipboardUrlHint() {
        PlatformLinkOpener.refreshClipboardUrlHint()
    }

    override fun close() {
        val center = NSNotificationCenter.defaultCenter
        center.removeObserver(backgroundObserver)
        center.removeObserver(foregroundObserver)
        runtime.close()
    }
}

fun interface IosFullscreenListener {
    fun fullscreenChanged(isFullscreen: Boolean)
}

@Suppress("unused", "FunctionName")
fun MainViewController(
    application: EchoApplication,
    fullscreenListener: IosFullscreenListener,
): UIViewController {
    val fullscreen = mutableStateOf(false)
    val fullscreenControl = WindowFullscreenControl(fullscreen) {
        fullscreen.value = !fullscreen.value
        fullscreenListener.fullscreenChanged(fullscreen.value)
    }
    val shortcutController = EchoShortcutController(
        usesMeta = true,
        allowFullscreenShortcut = true,
        observeComposeConsumption = true,
    )
    val composeController = ComposeUIViewController {
        CompositionLocalProvider(
            LocalPlaybackComponent provides application.playback,
            LocalExtensionComponent provides application.extensions,
            LocalExtensionPlaybackBridge provides application.playbackBridge,
            LocalWindowFullscreenControl provides fullscreenControl,
            LocalEchoShortcutController provides shortcutController,
            LocalAppActivityStatus provides application.activityStatus,
        ) {
            IosApp()
        }
    }
    return EchoShortcutHostViewController(composeController, shortcutController)
}

@OptIn(ExperimentalForeignApi::class)
private class EchoShortcutHostViewController(
    private val composeController: UIViewController,
    private val shortcutController: EchoShortcutController,
) : UIViewController(nibName = null, bundle = null) {
    override fun viewDidLoad() {
        super.viewDidLoad()
        addChildViewController(composeController)
        composeController.view.setFrame(view.bounds)
        composeController.view.autoresizingMask =
            UIViewAutoresizingFlexibleWidth or UIViewAutoresizingFlexibleHeight
        view.addSubview(composeController.view)
        composeController.didMoveToParentViewController(this)
    }

    override fun pressesBegan(presses: Set<*>, withEvent: UIPressesEvent?) {
        if (!handleIosPresses(presses)) {
            super.pressesBegan(presses, withEvent)
        }
    }

    override fun pressesEnded(presses: Set<*>, withEvent: UIPressesEvent?) {
        if (!handleIosPresses(presses)) {
            super.pressesEnded(presses, withEvent)
        }
    }

    private fun handleIosPresses(presses: Set<*>): Boolean {
        var handled = false
        presses.forEach { item ->
            val press = item as? UIPress ?: return@forEach
            val stroke = press.toEchoKeyStroke() ?: return@forEach
            val consumedByFocusedChild = shortcutController.consumeWasHandledByFocusedChild(stroke)
            if (shortcutController.handlePreviewKeyStroke(stroke)) {
                handled = true
            } else if (!consumedByFocusedChild && shortcutController.handleFallbackKeyStroke(stroke)) {
                handled = true
            }
        }
        return handled
    }
}

private fun UIPress.toEchoKeyStroke(): EchoKeyStroke? {
    val eventType = when (phase) {
        UIPressPhaseBegan -> KeyEventType.KeyDown
        UIPressPhaseEnded, UIPressPhaseCancelled -> KeyEventType.KeyUp
        else -> return null
    }
    val mappedKey = when (type) {
        UIPressTypeUpArrow -> Key.DirectionUp
        UIPressTypeDownArrow -> Key.DirectionDown
        UIPressTypeLeftArrow -> Key.DirectionLeft
        UIPressTypeRightArrow -> Key.DirectionRight
        UIPressTypeSelect -> Key.DirectionCenter
        UIPressTypeMenu -> Key.Menu
        UIPressTypePlayPause -> Key.MediaPlayPause
        UIPressTypePageDown -> Key.PageDown
        UIPressTypePageUp -> Key.PageUp
        else -> key?.keyCode?.let { Key(it) } ?: return null
    }
    val flags = key?.modifierFlags ?: 0L
    return EchoKeyStroke(
        key = mappedKey,
        type = eventType,
        isCtrlPressed = flags and UIKeyModifierControl != 0L,
        isMetaPressed = flags and UIKeyModifierCommand != 0L,
        isAltPressed = flags and UIKeyModifierAlternate != 0L,
        isShiftPressed = flags and UIKeyModifierShift != 0L,
    )
}
