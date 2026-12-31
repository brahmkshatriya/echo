package dev.brahmkshatriya.echo

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import dev.brahmkshatriya.echo.app.extensions.ExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.ExtensionComponentOwner
import dev.brahmkshatriya.echo.app.extensions.ExtensionPlaybackBridge
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionPlaybackBridge
import dev.brahmkshatriya.echo.app.extensions.MAX_ANDROID_EXTENSION_FILE_BYTES
import dev.brahmkshatriya.echo.app.extensions.EchoAndroidExtensions
import dev.brahmkshatriya.echo.app.extensions.PlatformLinkOpener
import dev.brahmkshatriya.echo.app.extensions.readAndroidUriBytesBounded
import dev.brahmkshatriya.echo.app.extensions.resolveAndroidDisplayName
import dev.brahmkshatriya.echo.app.platform.EXTRA_EXPAND_PLAYER
import dev.brahmkshatriya.echo.app.platform.LocalWindowAttentionRequester
import dev.brahmkshatriya.echo.app.platform.LocalWindowFullscreenControl
import dev.brahmkshatriya.echo.app.platform.PlaybackComponent
import dev.brahmkshatriya.echo.app.platform.PlaybackComponentOwner
import dev.brahmkshatriya.echo.app.platform.WindowAttentionRequester
import dev.brahmkshatriya.echo.app.platform.WindowFullscreenControl
import dev.brahmkshatriya.echo.app.platform.rememberAndroidFontAdapter
import dev.brahmkshatriya.echo.app.playback.LocalAudioFile
import dev.brahmkshatriya.echo.app.playback.isPlayableAudioFile
import dev.brahmkshatriya.echo.app.playback.playLocalAudioFiles
import dev.brahmkshatriya.echo.app.ui.App
import dev.brahmkshatriya.echo.app.ui.AppActivityStatusController
import dev.brahmkshatriya.echo.app.ui.LocalAppActivityStatus
import dev.brahmkshatriya.echo.app.ui.LocalPlaybackComponent
import dev.brahmkshatriya.echo.app.ui.shortcuts.EchoShortcutAction
import dev.brahmkshatriya.echo.app.ui.shortcuts.EchoShortcutController
import dev.brahmkshatriya.echo.app.ui.shortcuts.LocalEchoShortcutController
import dev.brahmkshatriya.echo.app.ui.theme.LocalFontAdapter
import dev.brahmkshatriya.echo.app.ui.theme.LocalOnDarkThemeChanged
import dev.brahmkshatriya.echo.app.ui.theme.LocalPlatformSystemTheme
import dev.brahmkshatriya.echo.app.ui.theme.LocalWindowBackgroundController
import dev.brahmkshatriya.echo.app.ui.theme.PlatformSystemTheme
import dev.brahmkshatriya.echo.app.ui.theme.WindowBackgroundController
import dev.brahmkshatriya.echo.host.EchoAndroidDocumentTreePicker
import dev.brahmkshatriya.echo.host.EchoAndroidDriverContext
import dev.brahmkshatriya.echo.manifest.EchoPackageFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent

private const val EXTENSIONS_LOG_TAG = "EchoExtensions"
private const val ATTENTION_CHANNEL_ID = "echo_extension_attention"
private const val ATTENTION_NOTIFICATION_ID = 4102
private const val MAX_OPENED_AUDIO_ART_FILES = 40
private const val MAX_OPENED_AUDIO_ART_AGE_MS = 7L * 24L * 60L * 60L * 1000L

class MainActivity : ComponentActivity() {
    private val shortcutController = EchoShortcutController(
        usesMeta = false,
        allowFullscreenShortcut = false,
        handlePointerHistoryNavigation = false,
    )
    private val windowAttentionRequester = object : WindowAttentionRequester {
        override fun requestAttention(reason: String?) {
            requestAndroidWindowAttention(reason)
        }

        override fun clearAttention() {
            clearAndroidAttentionNotification()
        }
    }
    private var lastAppliedDarkTheme: Boolean? = null
    private var lastAppliedWindowBgArgb: Int? = null
    private var isFullscreenMode: Boolean = false
    private var swallowingMouseHistoryTouch: Boolean = false
    private var registeredTreePicker: EchoAndroidDocumentTreePicker? = null
    private val openDocumentTreeLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        val app = application as? MainApplication
        val pending = app?.pendingFolderPick
        if (app != null && pending != null) {
            app.pendingFolderPick = null
            pending.complete(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as MainApplication
        val picker = EchoAndroidDocumentTreePicker { callback ->
            app.appScope.launch {
                val uri = try {
                    pickOfflineDocumentTree()
                } catch (c: CancellationException) {
                    callback.onResult(null)
                    throw c
                } catch (_: Throwable) {
                    null
                }
                callback.onResult(uri)
            }
        }
        registeredTreePicker = picker
        EchoAndroidDriverContext.documentTreePicker = picker
        shortcutController.onNavigateBack = {
            onBackPressedDispatcher.onBackPressed()
            true
        }
        handleNotificationIntent(intent)
        val darkMode =
            resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                    Configuration.UI_MODE_NIGHT_YES
        val transparentBarStyle =
            if (darkMode) SystemBarStyle.dark(Color.TRANSPARENT)
            else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(
            statusBarStyle = transparentBarStyle,
            navigationBarStyle = transparentBarStyle,
        )
        ensureSystemBarsVisibleIfNotFullscreen()
        setContent {
            val playback = (application as PlaybackComponentOwner).playbackComponent
            val extOwner = application as ExtensionComponentOwner
            val onDarkThemeChanged: (Boolean) -> Unit = remember(window) {
                { dark ->
                    if (lastAppliedDarkTheme != dark) {
                        lastAppliedDarkTheme = dark
                        val controller = WindowCompat.getInsetsController(window, window.decorView)
                        controller.isAppearanceLightStatusBars = !dark
                        controller.isAppearanceLightNavigationBars = !dark
                        ensureSystemBarsVisibleIfNotFullscreen()
                    }
                }
            }
            val windowBackgroundController = remember(window) {
                WindowBackgroundController { argb ->
                    if (lastAppliedWindowBgArgb != argb) {
                        lastAppliedWindowBgArgb = argb
                        window.setBackgroundDrawable(ColorDrawable(argb))
                        window.decorView.setBackgroundColor(argb)
                    }
                }
            }
            CompositionLocalProvider(
                LocalWindowFullscreenControl provides rememberWindowFullscreenControl(
                    window = window,
                    onFullscreenChanged = { isFullscreenMode = it },
                ),
                LocalWindowAttentionRequester provides windowAttentionRequester,
                LocalOnDarkThemeChanged provides onDarkThemeChanged,
                LocalWindowBackgroundController provides windowBackgroundController,
                LocalEchoShortcutController provides shortcutController,
                LocalAppActivityStatus provides app.activityStatus,
            ) {
                AppContent(
                    playback = playback,
                    extensions = extOwner.extensionComponent,
                    playbackBridge = extOwner.playbackBridge,
                )
            }
        }
        handleExtensionIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        (application as ExtensionComponentOwner).extensionComponent.setAppInForeground(true)
    }

    override fun onStop() {
        val extOwner = application as ExtensionComponentOwner
        extOwner.extensionComponent.setAppInForeground(false)
        (application as MainApplication).appScope.launch {
            extOwner.playbackBridge.flushPlaybackPosition()
        }
        super.onStop()
    }

    override fun onDestroy() {
        val app = application as? MainApplication
        val picker = registeredTreePicker
        registeredTreePicker = null
        if (!isChangingConfigurations) {
            if (picker != null && EchoAndroidDriverContext.documentTreePicker === picker) {
                EchoAndroidDriverContext.documentTreePicker = null
            }
            val pending = app?.pendingFolderPick
            if (app != null && pending != null) {
                app.pendingFolderPick = null
                pending.complete(null)
            }
        }
        super.onDestroy()
    }

    private suspend fun pickOfflineDocumentTree(): Uri? {
        val app = application as MainApplication
        return app.folderPickerLock.withLock {
            val deferred = CompletableDeferred<Uri?>()
            app.pendingFolderPick = deferred
            try {
                withContext(Dispatchers.Main) {
                    if (isFinishing || isDestroyed) {
                        deferred.complete(null)
                    } else {
                        openDocumentTreeLauncher.launch(null)
                    }
                }
                deferred.await()
            } finally {
                if (app.pendingFolderPick === deferred) {
                    app.pendingFolderPick = null
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        EchoAndroidExtensions.setCurrentActivity(this)
        ensureSystemBarsVisibleIfNotFullscreen()
        lifecycleScope.launch(Dispatchers.IO) {
            PlatformLinkOpener.refreshInstalledState()
        }
    }

    override fun onPause() {
        EchoAndroidExtensions.clearCurrentActivity(this)
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            clearAndroidAttentionNotification()
            ensureSystemBarsVisibleIfNotFullscreen()
        }
    }

    internal fun requestAndroidWindowAttention(reason: String?) {
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            window.decorView.requestFocus()
        }
        if (hasWindowFocus()) return
        postAndroidAttentionNotification(reason)
    }

    private fun postAndroidAttentionNotification(reason: String?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                ATTENTION_CHANNEL_ID,
                "Extension prompts",
                NotificationManager.IMPORTANCE_HIGH,
            )
            manager?.createNotificationChannel(channel)
        }
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            ATTENTION_NOTIFICATION_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val title = if (reason.isNullOrBlank()) {
            "Action required in Echo"
        } else {
            "$reason needs your attention"
        }
        val notification = NotificationCompat.Builder(this, ATTENTION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mono)
            .setContentTitle(title)
            .setContentText("Tap to return to Echo")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pendingIntent)
            .build()
        runCatching {
            NotificationManagerCompat.from(this).notify(ATTENTION_NOTIFICATION_ID, notification)
        }.let {}
    }

    internal fun clearAndroidAttentionNotification() {
        runCatching {
            NotificationManagerCompat.from(this).cancel(ATTENTION_NOTIFICATION_ID)
        }.let {}
    }

    private fun ensureSystemBarsVisibleIfNotFullscreen() {
        if (isFullscreenMode) return
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
        controller.show(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars())
    }

    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: AndroidKeyEvent): Boolean {
        val composeEvent = ComposeKeyEvent(event)
        return shortcutController.handlePreviewKeyEvent(composeEvent) ||
                super.dispatchKeyEvent(event) ||
                shortcutController.handleFallbackKeyEvent(composeEvent)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean =
        shouldSwallowAndroidMouseHistoryTouch(ev) || super.dispatchTouchEvent(ev)

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean =
        handleAndroidMouseHistoryMotionEvent(
            ev,
            shortcutController
        ) || super.dispatchGenericMotionEvent(ev)

    private fun shouldSwallowAndroidMouseHistoryTouch(ev: MotionEvent): Boolean =
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                swallowingMouseHistoryTouch = isPureMouseHistoryButtonDown(ev)
                swallowingMouseHistoryTouch
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val wasSwallowing = swallowingMouseHistoryTouch
                swallowingMouseHistoryTouch = false
                wasSwallowing
            }

            else -> swallowingMouseHistoryTouch
        }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleNotificationIntent(intent)
        handleExtensionIntent(intent)
    }

    private fun handleNotificationIntent(intent: Intent?) {
        if (intent == null) return
        val launchedFromHistory = (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0
        if (launchedFromHistory) {
            intent.removeExtra(EXTRA_EXPAND_PLAYER)
            return
        }
        if (!intent.getBooleanExtra(EXTRA_EXPAND_PLAYER, false)) return
        intent.removeExtra(EXTRA_EXPAND_PLAYER)
        (application as PlaybackComponentOwner).playbackComponent.session.requestExpandPlayer()
    }

    private fun handleExtensionIntent(intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_SEND || action == Intent.ACTION_SEND_MULTIPLE) {
            handleAndroidSendIntent(intent, action)
            return
        }
        if (action == Intent.ACTION_VIEW) {
            handleAndroidViewIntent(intent)
        }
    }

    private fun handleAndroidSendIntent(intent: Intent, action: String) {
        val app = application as MainApplication
        val extComponent = (application as ExtensionComponentOwner).extensionComponent
        if (action == Intent.ACTION_SEND && intent.type?.startsWith("text/") == true) {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
            val url = extractFirstUrl(sharedText) ?: return
            intent.removeExtra(Intent.EXTRA_TEXT)
            launchIncomingAndroidUrl(app, extComponent, url)
            return
        }
        val uris = extractSendStreamUris(intent, action)
        if (uris.isEmpty()) return
        intent.removeExtra(Intent.EXTRA_STREAM)
        val extensionItems = mutableListOf<Pair<Uri, String>>()
        val audioUris = mutableListOf<Uri>()
        for (uri in uris) {
            val fileName = resolveAndroidDisplayName(this, uri, fallback = null)
            if (fileName != null && EchoPackageFormat.fromFileName(fileName) != null) {
                extensionItems += uri to fileName
            } else {
                audioUris += uri
            }
        }
        if (extensionItems.isNotEmpty()) {
            installIncomingAndroidExtensions(extensionItems)
        }
        if (audioUris.isNotEmpty()) {
            playIncomingAndroidAudioUris(audioUris, intent.type)
        }
    }

    private fun extractSendStreamUris(intent: Intent, action: String): List<Uri> =
        if (action == Intent.ACTION_SEND_MULTIPLE) {
            IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                .orEmpty()
        } else {
            listOfNotNull(
                IntentCompat.getParcelableExtra(
                    intent,
                    Intent.EXTRA_STREAM,
                    Uri::class.java
                )
            )
        }

    private fun handleAndroidViewIntent(intent: Intent) {
        val uri = intent.data ?: return
        val app = application as MainApplication
        val extComponent = (application as ExtensionComponentOwner).extensionComponent
        if (uri.scheme.equals("echo", ignoreCase = true)) {
            intent.data = null
            launchIncomingAndroidUrl(app, extComponent, uri.toString())
            return
        }
        if (uri.scheme != "content" && uri.scheme != "file") return
        val fileName = resolveAndroidDisplayName(this, uri, fallback = null)
        if (fileName != null && EchoPackageFormat.fromFileName(fileName) != null) {
            intent.data = null
            installIncomingAndroidExtension(uri, fileName)
            return
        }
        val mimeType = intent.type ?: runCatching { contentResolver.getType(uri) }.getOrNull()
        if (isPlayableAudioFile(fileName.orEmpty(), mimeType)) {
            intent.data = null
            playIncomingAndroidAudioUris(listOf(uri), mimeType)
            return
        }
        intent.data = null
        val label = fileName ?: uri.lastPathSegment ?: "file"
        app.appScope.launch {
            extComponent.postMessage("echo", "Unsupported file: $label")
        }
    }

    private fun launchIncomingAndroidUrl(
        app: MainApplication,
        extComponent: ExtensionComponent,
        url: String,
    ) {
        app.appScope.launch {
            val result = app.activityStatus.runActivity("Opening link…") {
                extComponent.handleIncomingUrl(url)
            }
            result.onSuccess { resolved ->
                if (resolved == null) {
                    extComponent.postMessage("echo", "No extension could open this link")
                }
            }.onFailure { err ->
                Log.e(EXTENSIONS_LOG_TAG, "Failed to open incoming URL $url", err)
                extComponent.postMessage("echo", err.message ?: "Could not open link")
            }
        }
    }

    private fun playIncomingAndroidAudioUris(uris: List<Uri>, fallbackMimeType: String?) {
        val app = application as MainApplication
        val appContext = applicationContext
        val extComponent = (application as ExtensionComponentOwner).extensionComponent
        val session = (application as PlaybackComponentOwner).playbackComponent.session
        val playbackBridge = (application as ExtensionComponentOwner).playbackBridge
        app.appScope.launch(Dispatchers.IO) {
            val failureMessage = app.activityStatus.runActivity("Opening audio…") {
                val audioFiles = uris.mapNotNull { uri ->
                    buildAndroidLocalAudioFile(appContext, uri, fallbackMimeType)
                }
                if (audioFiles.isEmpty()) {
                    "Could not open audio file"
                } else {
                    playbackBridge.ensureReadyForPlayback()
                    val started = withContext(Dispatchers.Main) {
                        val ok = session.playLocalAudioFiles(audioFiles)
                        if (ok) session.requestExpandPlayer()
                        ok
                    }
                    if (started) null else "Could not start playback"
                }
            }
            if (failureMessage != null) {
                extComponent.postMessage("echo", failureMessage)
            }
        }
    }

    private fun buildAndroidLocalAudioFile(
        context: Context,
        uri: Uri,
        fallbackMimeType: String?,
    ): LocalAudioFile? {
        val fileName = resolveAndroidDisplayName(context, uri, fallback = null)
            ?: uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':')
            ?: "Audio"
        val mimeType =
            runCatching { context.contentResolver.getType(uri) }.getOrNull() ?: fallbackMimeType
        if (!isPlayableAudioFile(fileName, mimeType)) return null
        if (uri.scheme.equals("content", ignoreCase = true)) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }.let {}
        }
        return extractAndroidAudioMetadata(context, uri, fileName, mimeType)
    }

    private fun extractAndroidAudioMetadata(
        context: Context,
        uri: Uri,
        fileName: String,
        mimeType: String?,
    ): LocalAudioFile {
        var title: String? = null
        var artist = ""
        var album = ""
        var durationMs: Long? = null
        var artworkUri: String? = null
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                ?.trim()?.takeIf(String::isNotEmpty)
            artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ?.trim()?.takeIf(String::isNotEmpty)
                ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
                    ?.trim().orEmpty()
            album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                ?.trim().orEmpty()
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.takeIf { it > 0L }
            val artBytes = retriever.embeddedPicture
            if (artBytes != null && artBytes.isNotEmpty()) {
                val artDir = File(context.cacheDir, "opened-audio-art").apply { mkdirs() }
                val ext = if (
                    artBytes.size >= 4 &&
                    artBytes[0] == 0x89.toByte() &&
                    artBytes[1] == 0x50.toByte() &&
                    artBytes[2] == 0x4E.toByte() &&
                    artBytes[3] == 0x47.toByte()
                ) "png" else "jpg"
                val artFile =
                    File(artDir, "${uri.toString().hashCode().toUInt().toString(16)}.$ext")
                artFile.writeBytes(artBytes)
                pruneOpenedAudioArtCache(artDir)
                artworkUri = Uri.fromFile(artFile).toString()
            }
        } catch (_: Throwable) {
            // Fall back to filename-derived title when tags cannot be read.
        } finally {
            runCatching { retriever.release() }.let {}
        }
        return LocalAudioFile(
            uri = uri.toString(),
            fileName = fileName,
            mimeType = mimeType,
            title = title,
            artist = artist,
            album = album,
            artworkUri = artworkUri,
            durationMs = durationMs,
        )
    }

    private fun pruneOpenedAudioArtCache(artDir: File) {
        val files = artDir.listFiles()?.filter(File::isFile) ?: return
        val cutoffMs = System.currentTimeMillis() - MAX_OPENED_AUDIO_ART_AGE_MS
        val remaining = mutableListOf<File>()
        for (file in files) {
            if (file.lastModified() < cutoffMs) {
                file.delete()
            } else {
                remaining += file
            }
        }
        if (remaining.size <= MAX_OPENED_AUDIO_ART_FILES) return
        remaining.sortByDescending(File::lastModified)
        for (index in MAX_OPENED_AUDIO_ART_FILES until remaining.size) {
            remaining[index].delete()
        }
    }

    private fun installIncomingAndroidExtension(uri: Uri, fileName: String) {
        installIncomingAndroidExtensions(listOf(uri to fileName))
    }

    private data class QueuedAndroidInstall(
        val uri: Uri,
        val fileName: String,
        val token: AppActivityStatusController.ExtensionInstallToken,
    )

    private fun installIncomingAndroidExtensions(items: List<Pair<Uri, String>>) {
        if (items.isEmpty()) return
        val app = application as MainApplication
        val appContext = applicationContext
        val extComponent = (application as ExtensionComponentOwner).extensionComponent
        val queued = items.map { [uri, fileName] ->
            QueuedAndroidInstall(
                uri = uri,
                fileName = fileName,
                token = app.activityStatus.beginExtensionInstall(
                    label = fileName,
                    stage = "Queued",
                    isActive = false,
                ),
            )
        }
        app.appScope.launch(Dispatchers.IO) {
            runQueuedAndroidExtensionInstalls(app, appContext, extComponent, queued)
        }
    }

    private suspend fun runQueuedAndroidExtensionInstalls(
        app: MainApplication,
        appContext: Context,
        extComponent: ExtensionComponent,
        queued: List<QueuedAndroidInstall>,
    ) {
        try {
            app.extensionInstallLock.withLock {
                for (item in queued) {
                    try {
                        runAndroidExtensionInstall(appContext, extComponent, item.uri, item.fileName, item.token)
                    } finally {
                        item.token.finish()
                    }
                }
            }
        } finally {
            queued.forEach { it.token.finish() }
        }
    }

    private suspend fun runAndroidExtensionInstall(
        appContext: Context,
        extComponent: ExtensionComponent,
        uri: Uri,
        fileName: String,
        token: AppActivityStatusController.ExtensionInstallToken,
    ) {
        token.update(stage = "Reading file…", isActive = true)
        val bytes = runCatching {
            readAndroidUriBytesBounded(
                context = appContext,
                uri = uri,
                maxBytes = MAX_ANDROID_EXTENSION_FILE_BYTES,
                label = "extension file ($fileName)",
            )
        }.getOrElse { err ->
            Log.e(EXTENSIONS_LOG_TAG, "Failed to read $fileName from $uri", err)
            extComponent.postMessage("echo", "Failed to read $fileName: ${err.message}")
            return
        }
        token.update(stage = "Installing…", isActive = true)
        extComponent.installFromBytes(fileName, bytes)
            .onSuccess { loaded ->
                if (Log.isLoggable(EXTENSIONS_LOG_TAG, Log.INFO)) {
                    val names = loaded.joinToString { "${it.name} (${it.state})" }
                    Log.i(EXTENSIONS_LOG_TAG, "Installed $fileName -> $names")
                }
            }
            .onFailure { err ->
                Log.e(EXTENSIONS_LOG_TAG, "Failed to install $fileName", err)
                extComponent.postMessage("echo", "Install failed: ${err.message}")
            }
    }

    private fun extractFirstUrl(text: String): String? {
        if (text.isBlank()) return null
        val urlMatch = Regex("""[a-zA-Z][a-zA-Z0-9+.-]*://[^\s"'<>]+""").find(text)
        return urlMatch?.value?.trimEnd('.', ',', ';', ')', ']', '!')
    }
}

@Composable
internal fun rememberWindowFullscreenControl(
    window: Window,
    onFullscreenChanged: (Boolean) -> Unit = {},
): WindowFullscreenControl =
    remember(window) {
        val fullscreen = mutableStateOf(false)
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        val bars = WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars()
        WindowFullscreenControl(fullscreen) {
            val nextFullscreen = !fullscreen.value
            if (nextFullscreen) {
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(bars)
            } else {
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
                controller.show(bars)
            }
            fullscreen.value = nextFullscreen
            onFullscreenChanged(nextFullscreen)
        }
    }

@Composable
fun AppContent(
    playback: PlaybackComponent,
    extensions: ExtensionComponent,
    playbackBridge: ExtensionPlaybackBridge,
) {
    val systemTheme: PlatformSystemTheme? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val context = LocalContext.current
            val resources = LocalResources.current
            remember(context, resources) {
                PlatformSystemTheme(
                    primaryColor = ComposeColor(
                        resources.getColor(
                            android.R.color.system_accent1_500,
                            context.theme
                        )
                    ),
                    secondaryColor = ComposeColor(
                        resources.getColor(
                            android.R.color.system_accent2_500,
                            context.theme
                        )
                    ),
                    tertiaryColor = ComposeColor(
                        resources.getColor(
                            android.R.color.system_accent3_500,
                            context.theme
                        )
                    ),
                    colorScheme = { isDark ->
                        if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(
                            context
                        )
                    },
                )
            }
        } else {
            null
        }
    CompositionLocalProvider(
        LocalPlatformSystemTheme provides systemTheme,
        LocalFontAdapter provides rememberAndroidFontAdapter(),
        LocalPlaybackComponent provides playback,
        LocalExtensionComponent provides extensions,
        LocalExtensionPlaybackBridge provides playbackBridge,
    ) {
        App()
    }
}

internal fun isPureMouseHistoryButtonDown(ev: MotionEvent): Boolean {
    if (!ev.isFromSource(InputDevice.SOURCE_MOUSE)) return false
    val buttons = ev.buttonState
    val historyMask = MotionEvent.BUTTON_BACK or MotionEvent.BUTTON_FORWARD
    val otherMask = MotionEvent.BUTTON_PRIMARY or
            MotionEvent.BUTTON_SECONDARY or
            MotionEvent.BUTTON_TERTIARY
    return (buttons and historyMask) != 0 && (buttons and otherMask) == 0
}

internal fun handleAndroidMouseHistoryMotionEvent(
    ev: MotionEvent,
    shortcutController: EchoShortcutController,
): Boolean {
    val action = ev.actionMasked
    val isButtonEvent =
        action == MotionEvent.ACTION_BUTTON_PRESS || action == MotionEvent.ACTION_BUTTON_RELEASE
    return isButtonEvent && when (ev.actionButton) {
        MotionEvent.BUTTON_BACK -> {
            if (action == MotionEvent.ACTION_BUTTON_PRESS) {
                shortcutController.dispatch(EchoShortcutAction.NavigateBack)
            }
            true
        }

        MotionEvent.BUTTON_FORWARD -> {
            if (action == MotionEvent.ACTION_BUTTON_PRESS) {
                shortcutController.dispatch(EchoShortcutAction.NavigateForward)
            }
            true
        }

        else -> false
    }
}
