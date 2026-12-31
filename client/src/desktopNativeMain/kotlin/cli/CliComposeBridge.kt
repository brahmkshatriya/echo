package dev.brahmkshatriya.echo.app.cli

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import dev.brahmkshatriya.echo.app.extensions.ActiveWebViewRequest
import dev.brahmkshatriya.echo.app.extensions.ExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.extensions.awaitDesktopFolderDialog
import dev.brahmkshatriya.echo.app.extensions.createExtensionComponent
import dev.brahmkshatriya.echo.app.playback.MediaKind
import dev.brahmkshatriya.echo.app.playback.VideoScale
import dev.brahmkshatriya.echo.app.ui.components.MaterialGroupDefaults
import dev.brahmkshatriya.echo.app.ui.extensions.ExtensionDeclarativeUiSection
import dev.brahmkshatriya.echo.app.ui.extensions.ExtensionWebViewOverlay
import dev.brahmkshatriya.echo.app.ui.extensions.rememberExtensionWebViewController
import dev.brahmkshatriya.echo.core.CoreEvent
import dev.brahmkshatriya.echo.core.EchoCoreClient
import dev.brahmkshatriya.echo.core.RemoteShmVideoEngine
import dev.brahmkshatriya.echo.core.coreCacheDir
import dev.brahmkshatriya.echo.core.coreCurrentExecutablePath
import dev.brahmkshatriya.echo.core.coreCurrentPid
import dev.brahmkshatriya.echo.core.coreDeleteFile
import dev.brahmkshatriya.echo.core.coreHasGraphicalDisplay
import dev.brahmkshatriya.echo.core.coreReadTextFile
import dev.brahmkshatriya.echo.core.coreSpawnDetached
import dev.brahmkshatriya.echo.core.coreWriteTextFileAtomic
import dev.brahmkshatriya.echo.models.WebViewResult
import dev.brahmkshatriya.echo.models.WebViewTask
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import dev.brahmkshatriya.ktui.cli.CliConsole
import dev.brahmkshatriya.webview.WebView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private const val CLI_WINDOW_ARG = "--cli-window"

private val CliWindowJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    classDiscriminator = "#class"
}

@Serializable
private data class CliWebViewHelperPayload(
    val requestId: Long,
    val extensionId: String,
    val extensionName: String,
    val preferredBackendId: String? = null,
    val task: WebViewTask,
)

/**
 * On-demand Compose Native graphical bridge for `echoapp --cli`.
 *
 * Asynchronous graphical requests (WebViews, hidden WebViews, standalone SDL3 folder pickers,
 * video playback windows, and TUI-triggered declarative UI) launch isolated `--cli-window` helper
 * processes so SDL3/Skia/AppKit ALWAYS initialize on the helper's main OS thread while the CLI/TUI
 * process remains 100% headless and responsive.
 */
object CliComposeBridge {
    fun isCliWindowMode(args: Array<String>): Boolean =
        args.firstOrNull() == CLI_WINDOW_ARG

    fun hasDisplay(): Boolean = coreHasGraphicalDisplay()

    /**
     * Entrypoint executed directly on `main()`'s OS main thread for `echoapp --cli-window <kind> ...`.
     */
    fun runCliWindowMain(rawArgs: Array<String>): Int {
        val kind = rawArgs.getOrNull(1)?.lowercase() ?: return 2
        val rest = rawArgs.drop(2)
        if (!hasDisplay()) return 1
        return when (kind) {
            "webview" -> runWebViewHelperMain(rest)
            "pick-folder" -> runPickFolderHelperMain(rest)
            "video" -> runVideoHelperMain(rest)
            "ui" -> runDeclarativeUiHelperMain(rest)
            else -> 2
        }
    }

    internal fun spawnWebViewHelper(
        event: CoreEvent.WebViewRequested,
        extensionName: String,
        preferredBackendId: String?,
        coreClient: EchoCoreClient,
        console: CliConsole,
    ) {
        if (!hasDisplay()) {
            console.error("Need a display for $extensionName's browser window.")
            coreClient.sendWebViewReply(
                requestId = event.requestId,
                ok = false,
                cancelled = true,
                errorMessage = "Display required to run WebView",
            )
            return
        }
        val exe = coreCurrentExecutablePath()
        val taskPath = "${coreCacheDir()}/cli_wv_${coreCurrentPid()}_${event.requestId}.json"
        val payload = CliWebViewHelperPayload(
            requestId = event.requestId,
            extensionId = event.extensionId,
            extensionName = extensionName,
            preferredBackendId = preferredBackendId,
            task = event.task,
        )
        val written = exe != null && coreWriteTextFileAtomic(
            path = taskPath,
            content = CliWindowJson.encodeToString(payload),
            privateOwnerOnly = true,
        )
        val spawned = written && coreSpawnDetached(
            executablePath = exe,
            args = listOf(CLI_WINDOW_ARG, "webview", "--task-file", taskPath),
        )
        if (!spawned) {
            coreDeleteFile(taskPath)
            coreClient.sendWebViewReply(
                requestId = event.requestId,
                ok = false,
                errorMessage = "Failed to launch on-demand WebView window",
            )
        }
    }

    internal fun spawnPickFolderHelper(
        event: CoreEvent.PickFolderRequested,
        coreClient: EchoCoreClient,
        console: CliConsole,
    ) {
        if (!hasDisplay()) {
            console.error("No display for folder picker. Pass a path directly instead.")
            coreClient.sendPickFolderReply(
                requestId = event.requestId,
                cancelled = true,
                errorMessage = "Display required for folder picker",
            )
            return
        }
        val exe = coreCurrentExecutablePath()
        val args = buildList {
            add(CLI_WINDOW_ARG)
            add("pick-folder")
            add("--request-id")
            add(event.requestId.toString())
            event.initialPath?.takeIf(String::isNotBlank)?.let {
                add("--initial-path")
                add(it)
            }
        }
        if (exe == null || !coreSpawnDetached(exe, args)) {
            coreClient.sendPickFolderReply(
                requestId = event.requestId,
                errorMessage = "Failed to launch native folder picker window",
            )
        }
    }

    internal fun spawnVideoHelper(
        title: String,
        console: CliConsole,
    ): Boolean {
        if (!hasDisplay()) {
            console.error("No display for video, playing audio only.")
            return false
        }
        val exe = coreCurrentExecutablePath() ?: return false
        return coreSpawnDetached(exe, listOf(CLI_WINDOW_ARG, "video", "--title", title))
    }

    internal fun spawnDeclarativeUiHelper(
        extension: ManagedExtension,
        surfaceId: String,
        title: String,
        console: CliConsole,
    ): Boolean {
        if (!hasDisplay()) {
            console.error("Need a display to show ${extension.name}'s UI.")
            return false
        }
        val exe = coreCurrentExecutablePath() ?: return false
        return coreSpawnDetached(
            exe,
            listOf(
                CLI_WINDOW_ARG,
                "ui",
                "--ext-id",
                extension.id,
                "--surface-id",
                surfaceId,
                "--title",
                title,
            ),
        )
    }

    /**
     * Opens a Declarative UI window directly on the caller's main thread (for one-shot `echoapp --cli ext ui`).
     * Inline-handles SDL3 folder pickers and WebViews on that same Compose main thread.
     */
    internal fun openDeclarativeUiWindowOnMainThread(
        extension: ManagedExtension,
        surfaceId: String,
        ctx: CliRuntimeContext,
        title: String,
    ): Boolean {
        if (!hasDisplay()) {
            ctx.console.error("Need a display to show ${extension.name}'s UI.")
            return false
        }
        ctx.inlineWindowOwnsRelays = true
        try {
            runDeclarativeUiApplication(
                extension = extension,
                surfaceId = surfaceId,
                extensionComponent = ctx.extensions,
                coreClient = ctx.client,
                title = title,
                onMessage = { msg -> if (!ctx.options.json) ctx.console.println(msg) },
            )
        } finally {
            ctx.inlineWindowOwnsRelays = false
        }
        return true
    }

    private fun runWebViewHelperMain(args: List<String>): Int {
        val taskPath = parseFlagValue(args, "--task-file") ?: return 2
        val raw = coreReadTextFile(taskPath)
        coreDeleteFile(taskPath)
        val payload = raw?.let {
            runCatching { CliWindowJson.decodeFromString<CliWebViewHelperPayload>(it) }.getOrNull()
        } ?: return 1

        val coreClient = runBlocking { EchoCoreClient.connectExisting() } ?: return 1
        try {
            runWebViewApplication(payload, coreClient)
        } finally {
            coreClient.close()
        }
        return 0
    }

    private fun runPickFolderHelperMain(args: List<String>): Int {
        val requestId = parseFlagValue(args, "--request-id")?.toLongOrNull() ?: return 2
        val initialPath = parseFlagValue(args, "--initial-path")
        val coreClient = runBlocking { EchoCoreClient.connectExisting() } ?: return 1
        var replied = false
        try {
            application {
                CliPickFolderWindow(
                    requestId = requestId,
                    initialPath = initialPath,
                    coreClient = coreClient,
                    onReplied = { replied = true },
                    onExit = ::exitApplication,
                )
            }
            if (!replied) {
                coreClient.sendPickFolderReply(requestId = requestId, cancelled = true)
            }
        } finally {
            coreClient.close()
        }
        return 0
    }

    private fun runVideoHelperMain(args: List<String>): Int {
        val initialTitle = parseFlagValue(args, "--title") ?: "Echo"
        val conn = runBlocking { EchoCoreClient.attachExistingCli(canRenderUi = true) } ?: return 1
        val coreClient = conn.client
        try {
            application {
                CliVideoWindow(
                    initialTitle = initialTitle,
                    coreClient = coreClient,
                    onExit = ::exitApplication,
                )
            }
        } finally {
            coreClient.detachVideo()
            coreClient.close()
        }
        return 0
    }

    private fun runDeclarativeUiHelperMain(args: List<String>): Int {
        val extId = parseFlagValue(args, "--ext-id") ?: return 2
        val requestedSurfaceId = parseFlagValue(args, "--surface-id")
        val title = parseFlagValue(args, "--title") ?: extId
        val conn = runBlocking { EchoCoreClient.attachExistingCli(canRenderUi = true) } ?: return 1
        val coreClient = conn.client
        val extensions = createExtensionComponent(
            dispatcher = Dispatchers.Default,
            uiDispatcher = Dispatchers.Default,
            platformWasmLoaderFactory = null,
            watchDirectories = false,
            autoCheckUpdates = false,
            initialForeground = true,
            remoteHost = coreClient,
        ).also { it.applyRemoteSnapshot(conn.initialState.extensions) }
        try {
            val ext = extensions.get(extId) ?: return 1
            val surfaceId = requestedSurfaceId?.takeIf(String::isNotBlank)
                ?: ext.firstCustomSettingSurfaceId()
                ?: return 1
            runDeclarativeUiApplication(
                extension = ext,
                surfaceId = surfaceId,
                extensionComponent = extensions,
                coreClient = coreClient,
                title = title,
                onMessage = {},
            )
        } finally {
            extensions.close()
            coreClient.close()
        }
        return 0
    }

    private fun runWebViewApplication(
        payload: CliWebViewHelperPayload,
        coreClient: EchoCoreClient,
    ) {
        var replied = false
        fun replyOnce(
            ok: Boolean,
            result: WebViewResult? = null,
            cancelled: Boolean = false,
            errorMessage: String? = null,
        ) {
            if (replied) return
            replied = true
            coreClient.sendWebViewReply(payload.requestId, ok, result, cancelled, errorMessage)
        }
        val activeReq = ActiveWebViewRequest(
            id = payload.requestId,
            extensionId = payload.extensionId,
            task = payload.task,
            deferred = CompletableDeferred(),
            isCookieUrlAllowed = { true },
        )
        application {
            val interactive = payload.task.interactive
            val windowState = rememberWindowState(
                size = if (interactive) DpSize(960.dp, 700.dp) else DpSize(240.dp, 180.dp),
            )
            Window(
                onCloseRequest = {
                    replyOnce(ok = false, cancelled = true)
                    exitApplication()
                },
                state = windowState,
                visible = interactive,
                title = "${payload.extensionName} - WebView",
            ) {
                CliWebViewWindowContent(
                    interactive = interactive,
                    request = activeReq,
                    extensionName = payload.extensionName,
                    preferredBackendId = payload.preferredBackendId,
                    onComplete = { res ->
                        replyOnce(ok = true, result = res)
                        exitApplication()
                    },
                    onCancel = {
                        replyOnce(ok = false, cancelled = true)
                        exitApplication()
                    },
                    onFail = { err ->
                        replyOnce(ok = false, errorMessage = err.message ?: "WebView failed")
                        exitApplication()
                    },
                )
            }
        }
        if (!replied) {
            replyOnce(ok = false, cancelled = true)
        }
    }

    private fun runDeclarativeUiApplication(
        extension: ManagedExtension,
        surfaceId: String,
        extensionComponent: ExtensionComponent,
        coreClient: EchoCoreClient,
        title: String,
        onMessage: (String) -> Unit,
    ) {
        application {
            CliDeclarativeUiWindow(
                extension = extension,
                surfaceId = surfaceId,
                extensionComponent = extensionComponent,
                coreClient = coreClient,
                title = title,
                onMessage = onMessage,
                onExit = ::exitApplication,
            )
        }
    }

    internal suspend fun handleInlineFolderPick(
        event: CoreEvent.PickFolderRequested,
        coreClient: EchoCoreClient,
    ) {
        val result = runCatchingNonCancellation {
            awaitDesktopFolderDialog(defaultLocation = event.initialPath)
        }
        result.fold(
            onSuccess = { paths ->
                val picked = paths.firstOrNull()
                coreClient.sendPickFolderReply(
                    requestId = event.requestId,
                    path = picked,
                    cancelled = picked == null,
                )
            },
            onFailure = { err ->
                coreClient.sendPickFolderReply(
                    requestId = event.requestId,
                    errorMessage = err.message ?: "Folder picker failed",
                )
            },
        )
    }

    private fun parseFlagValue(args: List<String>, flag: String): String? {
        val idx = args.indexOf(flag)
        return if (idx >= 0 && idx + 1 < args.size) args[idx + 1] else null
    }
}

@Composable
private fun CliPickFolderWindow(
    requestId: Long,
    initialPath: String?,
    coreClient: EchoCoreClient,
    onReplied: () -> Unit,
    onExit: () -> Unit,
) {
    val windowState = rememberWindowState(size = DpSize(1.dp, 1.dp))
    Window(
        onCloseRequest = onExit,
        state = windowState,
        visible = false,
        title = "Echo Folder Picker",
    ) {
        LaunchedEffect(Unit) {
            val result = runCatchingNonCancellation {
                awaitDesktopFolderDialog(defaultLocation = initialPath)
            }
            onReplied()
            sendFolderDialogReply(requestId, result, coreClient)
            onExit()
        }
    }
}

private fun sendFolderDialogReply(
    requestId: Long,
    result: Result<List<String>>,
    coreClient: EchoCoreClient,
) {
    result.fold(
        onSuccess = { paths ->
            val picked = paths.firstOrNull()
            coreClient.sendPickFolderReply(
                requestId = requestId,
                path = picked,
                cancelled = picked == null,
            )
        },
        onFailure = { err ->
            coreClient.sendPickFolderReply(
                requestId = requestId,
                errorMessage = err.message ?: "Folder picker failed",
            )
        },
    )
}

@Composable
private fun CliVideoWindow(
    initialTitle: String,
    coreClient: EchoCoreClient,
    onExit: () -> Unit,
) {
    val videoEngine = remember(coreClient) { RemoteShmVideoEngine(coreClient) }
    val windowState = rememberWindowState(size = DpSize(960.dp, 540.dp))
    var windowTitle by remember { mutableStateOf("Echo Video - $initialTitle") }

    LaunchedEffect(coreClient) {
        coreClient.events.collect { event ->
            handleVideoHelperEvent(event, onTitle = { windowTitle = it }, onExit = onExit)
        }
    }
    DisposableEffect(coreClient) {
        onDispose { coreClient.detachVideo() }
    }
    Window(
        onCloseRequest = {
            coreClient.detachVideo()
            onExit()
        },
        state = windowState,
        title = windowTitle,
    ) {
        CliComposeTheme {
            Box(modifier = Modifier.fillMaxSize()) {
                videoEngine.VideoSurface(
                    deck = videoEngine.dummyDeck,
                    scale = VideoScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

private fun handleVideoHelperEvent(
    event: CoreEvent,
    onTitle: (String) -> Unit,
    onExit: () -> Unit,
) {
    if (event == CoreEvent.QuitRequested) {
        onExit()
        return
    }
    val snap = (event as? CoreEvent.PlaybackSnapshot)?.snapshot ?: return
    val entry = snap.queues.asSequence()
        .flatMap { it.entries.asSequence() }
        .firstOrNull { it.id == snap.currentEntryId }
    if (entry != null && entry.media.kind == MediaKind.Video.name) {
        onTitle("Echo Video - ${entry.media.title}")
    } else if (!snap.isLoading) {
        onExit()
    }
}

@Composable
private fun CliDeclarativeUiWindow(
    extension: ManagedExtension,
    surfaceId: String,
    extensionComponent: ExtensionComponent,
    coreClient: EchoCoreClient,
    title: String,
    onMessage: (String) -> Unit,
    onExit: () -> Unit,
) {
    val windowState = rememberWindowState(size = DpSize(640.dp, 680.dp))
    var inlineWebView by remember { mutableStateOf<ActiveWebViewRequest?>(null) }
    val uiScope = rememberCoroutineScope()

    LaunchedEffect(coreClient) {
        coreClient.events.collect { event ->
            when (event) {
                CoreEvent.QuitRequested -> onExit()
                is CoreEvent.ExtensionsSnapshot -> extensionComponent.applyRemoteSnapshot(event.snapshot)
                is CoreEvent.ExtensionEmittedEvent ->
                    extensionComponent.emitRemoteEvent(event.extensionId, event.event)
                is CoreEvent.PickFolderRequested -> uiScope.launch {
                    CliComposeBridge.handleInlineFolderPick(event, coreClient)
                }
                is CoreEvent.WebViewRequested -> {
                    inlineWebView = ActiveWebViewRequest(
                        id = event.requestId,
                        extensionId = event.extensionId,
                        task = event.task,
                        deferred = CompletableDeferred(),
                        isCookieUrlAllowed = { true },
                    )
                }
                else -> Unit
            }
        }
    }

    Window(
        onCloseRequest = {
            inlineWebView?.let { req ->
                coreClient.sendWebViewReply(req.id, ok = false, cancelled = true)
            }
            onExit()
        },
        state = windowState,
        title = title,
    ) {
        val activeWv = inlineWebView
        if (activeWv != null) {
            CliInlineWebViewPane(
                activeWv = activeWv,
                extensionComponent = extensionComponent,
                coreClient = coreClient,
                onDismiss = { inlineWebView = null },
            )
        } else {
            CliDeclarativeUiWindowContent(
                extension = extension,
                surfaceId = surfaceId,
                extensionComponent = extensionComponent,
                onMessage = onMessage,
                onClose = onExit,
            )
        }
    }
}

@Composable
private fun CliInlineWebViewPane(
    activeWv: ActiveWebViewRequest,
    extensionComponent: ExtensionComponent,
    coreClient: EchoCoreClient,
    onDismiss: () -> Unit,
) {
    val extName = extensionComponent.get(activeWv.extensionId)?.name ?: activeWv.extensionId
    CliWebViewWindowContent(
        interactive = activeWv.task.interactive,
        request = activeWv,
        extensionName = extName,
        preferredBackendId = extensionComponent.preferredWebViewBackendId,
        onComplete = { res ->
            onDismiss()
            coreClient.sendWebViewReply(activeWv.id, ok = true, result = res)
        },
        onCancel = {
            onDismiss()
            coreClient.sendWebViewReply(activeWv.id, ok = false, cancelled = true)
        },
        onFail = { err ->
            onDismiss()
            coreClient.sendWebViewReply(
                activeWv.id,
                ok = false,
                errorMessage = err.message ?: "WebView failed",
            )
        },
    )
}

@Composable
private fun CliWebViewWindowContent(
    interactive: Boolean,
    request: ActiveWebViewRequest,
    extensionName: String,
    preferredBackendId: String?,
    onComplete: (WebViewResult) -> Unit,
    onCancel: () -> Unit,
    onFail: (Throwable) -> Unit,
) {
    CliComposeTheme {
        if (interactive) {
            ExtensionWebViewOverlay(
                request = request,
                extensionName = extensionName,
                preferredBackendId = preferredBackendId,
                onComplete = onComplete,
                onCancel = onCancel,
                onFail = onFail,
            )
        } else {
            HiddenWebViewHost(
                request = request,
                preferredBackendId = preferredBackendId,
                onComplete = onComplete,
                onFail = onFail,
            )
        }
    }
}

@Composable
private fun CliDeclarativeUiWindowContent(
    extension: ManagedExtension,
    surfaceId: String,
    extensionComponent: ExtensionComponent,
    onMessage: (String) -> Unit,
    onClose: () -> Unit,
) {
    CliComposeTheme {
        Surface(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = MaterialGroupDefaults.HorizontalPadding, vertical = 8.dp),
            ) {
                ExtensionDeclarativeUiSection(
                    extension = extension,
                    surfaceId = surfaceId,
                    extensionComponent = extensionComponent,
                    onMessage = onMessage,
                    onClose = onClose,
                    showLoadingPlaceholder = true,
                    showErrorState = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun HiddenWebViewHost(
    request: ActiveWebViewRequest,
    preferredBackendId: String?,
    onComplete: (WebViewResult) -> Unit,
    onFail: (Throwable) -> Unit,
) {
    val controller = rememberExtensionWebViewController(
        request = request,
        preferredBackendId = preferredBackendId,
        onComplete = onComplete,
        onFail = onFail,
    ) ?: return
    LaunchedEffect(controller) {}
    WebView(
        controller = controller,
        modifier = Modifier.fillMaxSize(),
    )
}

@Composable
private fun CliComposeTheme(content: @Composable () -> Unit) {
    val scheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()
    MaterialTheme(colorScheme = scheme, content = content)
}
