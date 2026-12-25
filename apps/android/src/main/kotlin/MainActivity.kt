package dev.brahmkshatriya.echo

import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent as AndroidKeyEvent
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.Wallpapers
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import dev.brahmkshatriya.echo.app.extensions.EchoAndroidExtensions
import dev.brahmkshatriya.echo.app.extensions.EchoAppRuntime
import dev.brahmkshatriya.echo.app.extensions.ExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.ExtensionComponentOwner
import dev.brahmkshatriya.echo.app.extensions.ExtensionPlaybackBridge
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionPlaybackBridge
import dev.brahmkshatriya.echo.app.extensions.MAX_ANDROID_EXTENSION_FILE_BYTES
import dev.brahmkshatriya.echo.app.extensions.PlatformLinkOpener
import dev.brahmkshatriya.echo.app.extensions.readAndroidUriBytesBounded
import dev.brahmkshatriya.echo.app.extensions.resolveAndroidDisplayName
import dev.brahmkshatriya.echo.extensions.kmplayer.kmplayerBuiltInExtension
import dev.brahmkshatriya.echo.offline.offlineBuiltInExtension
import dev.brahmkshatriya.echo.offline.source.OfflineAndroid
import dev.brahmkshatriya.echo.app.platform.LocalWindowFullscreenControl
import dev.brahmkshatriya.echo.app.platform.WindowFullscreenControl
import dev.brahmkshatriya.echo.app.platform.rememberAndroidFontAdapter
import dev.brahmkshatriya.echo.app.playback.EXTRA_EXPAND_PLAYER
import dev.brahmkshatriya.echo.app.playback.PlaybackComponent
import dev.brahmkshatriya.echo.app.playback.PlaybackComponentOwner
import dev.brahmkshatriya.echo.app.playback.createPlaybackComponent
import dev.brahmkshatriya.echo.app.ui.App
import dev.brahmkshatriya.echo.app.ui.LocalPlaybackComponent
import dev.brahmkshatriya.echo.app.ui.shortcuts.EchoShortcutController
import dev.brahmkshatriya.echo.app.ui.shortcuts.LocalEchoShortcutController
import dev.brahmkshatriya.echo.app.ui.theme.LocalFontAdapter
import dev.brahmkshatriya.echo.app.ui.theme.LocalOnDarkThemeChanged
import androidx.compose.ui.graphics.Color as ComposeColor
import dev.brahmkshatriya.echo.app.ui.theme.LocalPlatformSystemTheme
import dev.brahmkshatriya.echo.app.ui.theme.PlatformSystemTheme
import dev.brahmkshatriya.echo.manifest.EchoPackageFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private const val EXTENSIONS_LOG_TAG = "EchoExtensions"

class MainActivity : ComponentActivity() {
    private val shortcutController = EchoShortcutController(
        usesMeta = false,
        allowFullscreenShortcut = true,
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        shortcutController.onNavigateBack = {
            onBackPressedDispatcher.onBackPressed()
            true
        }
        handleNotificationIntent(intent)
        val darkMode =
            resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                    Configuration.UI_MODE_NIGHT_YES
        val transparentNavigationBar =
            if (darkMode) SystemBarStyle.dark(Color.TRANSPARENT)
            else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(navigationBarStyle = transparentNavigationBar)
        setContent {
            val playback = (application as PlaybackComponentOwner).playbackComponent
            val extOwner = application as ExtensionComponentOwner
            val onDarkThemeChanged: (Boolean) -> Unit = remember(window) {
                { dark ->
                    val controller = WindowCompat.getInsetsController(window, window.decorView)
                    controller.isAppearanceLightStatusBars = !dark
                    controller.isAppearanceLightNavigationBars = !dark
                }
            }
            CompositionLocalProvider(
                LocalWindowFullscreenControl provides rememberWindowFullscreenControl(window),
                LocalOnDarkThemeChanged provides onDarkThemeChanged,
                LocalEchoShortcutController provides shortcutController,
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

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch(Dispatchers.IO) {
            PlatformLinkOpener.refreshInstalledState()
        }
    }

    override fun dispatchKeyEvent(event: AndroidKeyEvent): Boolean {
        val composeEvent = ComposeKeyEvent(event)
        if (shortcutController.handlePreviewKeyEvent(composeEvent)) return true
        if (super.dispatchKeyEvent(event)) return true
        return shortcutController.handleFallbackKeyEvent(composeEvent)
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
        val app = application as MainApplication
        val appContext = applicationContext
        val extComponent = (application as ExtensionComponentOwner).extensionComponent

        if (action == Intent.ACTION_SEND && intent.type?.startsWith("text/") == true) {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
            val url = extractFirstUrl(sharedText) ?: return
            intent.removeExtra(Intent.EXTRA_TEXT)
            app.appScope.launch {
                extComponent.handleIncomingUrl(url)
            }
            return
        }

        if (action != Intent.ACTION_VIEW) return
        val uri = intent.data ?: return
        if (uri.scheme.equals("echo", ignoreCase = true)) {
            intent.data = null
            app.appScope.launch {
                extComponent.handleIncomingUrl(uri.toString())
            }
            return
        }

        if (uri.scheme != "content" && uri.scheme != "file") return
        val fileName = resolveAndroidDisplayName(this, uri, fallback = null) ?: return
        if (EchoPackageFormat.fromFileName(fileName) == null) return
        intent.data = null

        app.appScope.launch(Dispatchers.IO) {
            val bytesResult = runCatching {
                readAndroidUriBytesBounded(
                    context = appContext,
                    uri = uri,
                    maxBytes = MAX_ANDROID_EXTENSION_FILE_BYTES,
                    label = "extension file ($fileName)",
                )
            }
            val bytes = bytesResult.getOrElse { err ->
                Log.e(EXTENSIONS_LOG_TAG, "Failed to read $fileName from $uri", err)
                extComponent.postMessage("echo", "Failed to read $fileName: ${err.message}")
                return@launch
            }
            extComponent.installFromBytes(fileName, bytes)
                .onSuccess { loaded ->
                    if (Log.isLoggable(EXTENSIONS_LOG_TAG, Log.INFO)) {
                        val names = loaded.joinToString { "${it.name} (${it.state})" }
                        Log.i(EXTENSIONS_LOG_TAG, "Installed $fileName -> $names")
                    }
                    extComponent.postMessage("echo", "Installed ${loaded.joinToString { it.name }}")
                }
                .onFailure { err ->
                    Log.e(EXTENSIONS_LOG_TAG, "Failed to install $fileName", err)
                    extComponent.postMessage("echo", "Install failed: ${err.message}")
                }
        }
    }

    private fun extractFirstUrl(text: String): String? {
        if (text.isBlank()) return null
        val urlMatch = Regex("""[a-zA-Z][a-zA-Z0-9+.-]*://[^\s"'<>]+""").find(text)
        return urlMatch?.value?.trimEnd('.', ',', ';', ')', ']', '!')
    }
}

@Composable
internal fun rememberWindowFullscreenControl(window: Window): WindowFullscreenControl =
    remember(window) {
        val fullscreen = mutableStateOf(false)
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        val bars = WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars()
        var windowedBehavior = controller.systemBarsBehavior
        WindowFullscreenControl(fullscreen) {
            if (fullscreen.value) {
                controller.show(bars)
                controller.systemBarsBehavior = windowedBehavior
            } else {
                windowedBehavior = controller.systemBarsBehavior
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(bars)
            }
            fullscreen.value = !fullscreen.value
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
            remember(context) {
                PlatformSystemTheme(
                    primaryColor = ComposeColor(context.getColor(android.R.color.system_accent1_500)),
                    secondaryColor = ComposeColor(context.getColor(android.R.color.system_accent2_500)),
                    tertiaryColor = ComposeColor(context.getColor(android.R.color.system_accent3_500)),
                    colorScheme = { isDark ->
                        if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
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

@Preview(
    showBackground = false,
    wallpaper = Wallpapers.BLUE_DOMINATED_EXAMPLE,
    showSystemUi = false,
    uiMode = Configuration.UI_MODE_NIGHT_YES or Configuration.UI_MODE_TYPE_NORMAL,
    device = "spec:parent=pixel_5,navigation=buttons",
)
@Composable
fun AppAndroidPreview() {
    val context = LocalContext.current
    val runtime = remember(context) {
        EchoAndroidExtensions.init(context)
        OfflineAndroid.init(context)
        EchoAppRuntime.create(
            playback = createPlaybackComponent(context, R.drawable.ic_mono),
            builtInExtensions = listOf(
                kmplayerBuiltInExtension(),
                offlineBuiltInExtension(),
            ),
            initializeExtensions = false,
        )
    }
    DisposableEffect(runtime) {
        onDispose { runtime.close() }
    }
    AppContent(runtime.playback, runtime.extensions, runtime.playbackBridge)
}
