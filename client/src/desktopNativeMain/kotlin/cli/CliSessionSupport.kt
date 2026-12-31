package dev.brahmkshatriya.echo.app.cli

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import dev.brahmkshatriya.echo.app.extensions.ECHO_CLI_COMMAND
import dev.brahmkshatriya.echo.app.extensions.ExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.extensions.createExtensionComponent
import dev.brahmkshatriya.echo.app.playback.MediaKind
import dev.brahmkshatriya.echo.app.settings.AppSettingsSnapshot
import dev.brahmkshatriya.echo.core.CoreEvent
import dev.brahmkshatriya.echo.core.CorePlayableMediaDto
import dev.brahmkshatriya.echo.core.CorePlaybackSnapshotDto
import dev.brahmkshatriya.echo.core.CoreQueueEntryDto
import dev.brahmkshatriya.echo.core.EchoCoreClient
import dev.brahmkshatriya.echo.core.EchoCoreConnection
import dev.brahmkshatriya.echo.core.coreHasGraphicalDisplay
import dev.brahmkshatriya.echo.dsl.EchoCliSession
import dev.brahmkshatriya.echo.models.CliChoiceOption
import dev.brahmkshatriya.echo.models.CliCommandInput
import dev.brahmkshatriya.echo.models.CliCommandSpec
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import dev.brahmkshatriya.ktui.cli.CliChoice
import dev.brahmkshatriya.ktui.cli.CliConsole
import dev.brahmkshatriya.ktui.style.TuiColor
import dev.brahmkshatriya.ktui.style.TuiStyle
import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal val CliOutputJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    prettyPrint = true
    classDiscriminator = "#class"
}

internal data class CliGlobalOptions(
    val json: Boolean = false,
    val keepBackground: Boolean? = null,
    val extensionId: String? = null,
    val showHelp: Boolean = false,
    val subcommandArgs: List<String> = emptyList(),
)

internal data class PendingTuiSnackbar(
    val messageId: Long,
    val extensionId: String,
    val text: String,
    val actionLabel: String?,
)

/**
 * Shared headless client session wrapping an [EchoCoreClient] connection and a remote
 * [ExtensionComponent] (running on `Dispatchers.Default`, with zero Skia/SDL3 startup).
 */
internal class CliRuntimeContext(
    val connection: EchoCoreConnection,
    val spawnedNewCore: Boolean,
    val options: CliGlobalOptions,
    val console: CliConsole,
    val interactiveTuiMode: Boolean,
) : AutoCloseable {
    val client: EchoCoreClient = connection.client
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val extensions: ExtensionComponent = createExtensionComponent(
        dispatcher = Dispatchers.Default,
        uiDispatcher = Dispatchers.Default,
        platformWasmLoaderFactory = null,
        watchDirectories = false,
        autoCheckUpdates = false,
        initialForeground = true,
        remoteHost = client,
    ).also { it.applyRemoteSnapshot(connection.initialState.extensions) }

    var playback: CorePlaybackSnapshotDto by mutableStateOf(connection.initialState.playback)
        private set
    var positionMs: Long by mutableLongStateOf(connection.initialState.playback.positionMs)
        private set
    var durationMs: Long by mutableLongStateOf(connection.initialState.playback.durationMs)
        private set
    private var anchorPositionMs: Long = connection.initialState.playback.positionMs
    private var anchorMark: TimeMark = TimeSource.Monotonic.markNow()
    private var anchorPlaying by mutableStateOf(connection.initialState.playback.backendPlaying)
    private var anchorSpeed: Double = connection.initialState.playback.speed
    var beatLevel: Float by mutableFloatStateOf(0f)
        private set
    var appSettings: AppSettingsSnapshot by mutableStateOf(connection.initialState.settings)
        private set
    var statusNotice: String? by mutableStateOf(null)
    var pendingSnackbar: PendingTuiSnackbar? by mutableStateOf(null)
    var traySupported: Boolean = connection.initialState.traySupported
    var trayActive: Boolean = connection.initialState.trayActive
    var explicitTrayOverride: Boolean? = null
    var keepCoreRunningOnExit: Boolean =
        !spawnedNewCore || options.keepBackground == true
    @Volatile
    var inlineWindowOwnsRelays: Boolean = false

    private var lastAutoVideoEntryId: Int = -1
    private var eventJob: Job? = null
    private var tuiClockJob: Job? = null

    init {
        startEventRelay()
        if (interactiveTuiMode) {
            startTuiClockLoop()
        }
    }

    private fun updatePositionAnchor(
        posMs: Long,
        playing: Boolean,
        speed: Double,
        durMs: Long? = null,
    ) {
        anchorPositionMs = posMs.coerceAtLeast(0L)
        anchorMark = TimeSource.Monotonic.markNow()
        anchorPlaying = playing
        anchorSpeed = speed.takeIf { it.isFinite() && it > 0.0 } ?: 1.0
        positionMs = anchorPositionMs
        durMs?.let { durationMs = it }
    }

    fun livePositionMs(): Long {
        if (!anchorPlaying) return anchorPositionMs
        val elapsedMs = anchorMark.elapsedNow().inWholeNanoseconds / 1_000_000.0
        val estimated = (anchorPositionMs + elapsedMs * anchorSpeed).toLong().coerceAtLeast(0L)
        val maxMs = durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE
        return estimated.coerceAtMost(maxMs)
    }

    private fun startTuiClockLoop() {
        tuiClockJob = scope.launch {
            snapshotFlow { anchorPlaying }
                .distinctUntilChanged()
                .collectLatest { playing ->
                    if (!playing) return@collectLatest
                    while (isActive) {
                        positionMs = livePositionMs()
                        delay(200.milliseconds)
                    }
                }
        }
    }

    val currentEntry: CoreQueueEntryDto?
        get() {
            val id = playback.currentEntryId
            if (id < 0) return null
            return playback.queues.asSequence().flatMap { it.entries.asSequence() }.firstOrNull { it.id == id }
        }

    val currentMedia: CorePlayableMediaDto?
        get() = currentEntry?.media

    val isCurrentRealVideo: Boolean
        get() = currentMedia?.kind == MediaKind.Video.name

    fun resolveTargetExtension(overrideId: String? = options.extensionId): ManagedExtension? {
        val wanted = overrideId?.trim()?.takeIf(String::isNotEmpty)
            ?: extensions.selectedContentExtensionId
        if (wanted != null) {
            extensions.extensions.firstOrNull { it.id == wanted }?.let { return it }
            extensions.extensions.firstOrNull { it.name.equals(wanted, ignoreCase = true) }?.let { return it }
        }
        return extensions.extensions.firstOrNull { it.hasContentCapabilities && it.enabled }
            ?: extensions.extensions.firstOrNull { it.enabled }
    }

    suspend fun refreshStatusFromCore() {
        val status = runCatchingNonCancellation { client.getRuntimeStatus() }.getOrNull() ?: return
        playback = status.playback
        updatePositionAnchor(
            posMs = status.playback.positionMs,
            playing = status.playback.backendPlaying,
            speed = status.playback.speed,
            durMs = status.playback.durationMs,
        )
        traySupported = status.traySupported
        trayActive = status.trayActive
        extensions.applyRemoteSnapshot(status.extensions)
    }

    fun emitJsonOk(action: String, fields: Map<String, Any?> = emptyMap()) {
        if (!options.json) return
        val obj: JsonObject = buildJsonObject {
            put("ok", true)
            put("action", action)
            for ([k, v] in fields) {
                when (v) {
                    null -> Unit
                    is Boolean -> put(k, JsonPrimitive(v))
                    is Number -> put(k, JsonPrimitive(v))
                    else -> put(k, JsonPrimitive(v.toString()))
                }
            }
        }
        console.println(CliOutputJson.encodeToString(JsonObject.serializer(), obj))
    }

    fun resolvePendingSnackbar(actionClicked: Boolean) {
        val current = pendingSnackbar ?: return
        pendingSnackbar = null
        client.sendSnackbarReply(current.messageId, actionClicked = actionClicked)
        if (actionClicked) {
            statusNotice = "Triggered '${current.actionLabel ?: "action"}'"
        }
    }

    fun maybeOpenVideoWindowForCurrentTrack() {
        val entry = currentEntry ?: return
        if (entry.media.kind != MediaKind.Video.name || !playback.hasVideoDeck) return
        if (entry.id == lastAutoVideoEntryId) return
        if (!coreHasGraphicalDisplay()) return
        lastAutoVideoEntryId = entry.id
        CliComposeBridge.spawnVideoHelper(title = entry.media.title, console = console)
    }

    private fun startEventRelay() {
        eventJob = scope.launch {
            client.events.collect { event ->
                try {
                    handleCoreEvent(event)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                }
            }
        }
    }

    private suspend fun handleCoreEvent(event: CoreEvent) {
        when (event) {
            is CoreEvent.PlaybackSnapshot -> {
                playback = event.snapshot
                updatePositionAnchor(
                    posMs = event.snapshot.positionMs,
                    playing = event.snapshot.backendPlaying,
                    speed = event.snapshot.speed,
                    durMs = event.snapshot.durationMs,
                )
                maybeAutoOpenRealVideoWindow(event.snapshot)
            }
            is CoreEvent.TimelineSample -> {
                updatePositionAnchor(
                    posMs = event.sample.positionMs,
                    playing = event.sample.backendPlaying,
                    speed = event.sample.speed,
                    durMs = event.sample.durationMs,
                )
            }
            is CoreEvent.BeatSample -> beatLevel = event.level
            is CoreEvent.ExtensionsSnapshot -> extensions.applyRemoteSnapshot(event.snapshot)
            is CoreEvent.ExtensionEmittedEvent -> extensions.emitRemoteEvent(event.extensionId, event.event)
            is CoreEvent.AppSettingsUpdated -> appSettings = event.snapshot
            is CoreEvent.SnackbarRequested -> handleExternalSnackbar(event)
            is CoreEvent.LoginRequested -> handleExternalLoginRequest(event)
            is CoreEvent.WebViewRequested -> {
                if (!inlineWindowOwnsRelays) {
                    val extName = extensions.get(event.extensionId)?.name ?: event.extensionId
                    CliComposeBridge.spawnWebViewHelper(
                        event = event,
                        extensionName = extName,
                        preferredBackendId = extensions.preferredWebViewBackendId,
                        coreClient = client,
                        console = console,
                    )
                }
            }
            is CoreEvent.PickFolderRequested -> {
                if (!inlineWindowOwnsRelays) {
                    CliComposeBridge.spawnPickFolderHelper(event, client, console)
                }
            }
            is CoreEvent.DeepLinkResolved,
            is CoreEvent.ShowWindow,
            CoreEvent.HideWindow,
            CoreEvent.QuitRequested,
            is CoreEvent.DeleteWebViewProfile,
            is CoreEvent.VideoReattached,
            is CoreEvent.CliSessionOutput,
            is CoreEvent.CliSessionPrompt,
            is CoreEvent.CliSessionConfirm,
            is CoreEvent.CliSessionChoose -> Unit
        }
    }

    private fun maybeAutoOpenRealVideoWindow(snapshot: CorePlaybackSnapshotDto) {
        if (!interactiveTuiMode || !coreHasGraphicalDisplay()) return
        val entry = snapshot.queues.asSequence()
            .flatMap { it.entries.asSequence() }
            .firstOrNull { it.id == snapshot.currentEntryId }
            ?: return
        // Only open a video window for real Video items (never BackgroundVideo!)
        if (entry.media.kind == MediaKind.Video.name && snapshot.hasVideoDeck && entry.id != lastAutoVideoEntryId) {
            lastAutoVideoEntryId = entry.id
            CliComposeBridge.spawnVideoHelper(title = entry.media.title, console = console)
        }
    }

    private fun handleExternalSnackbar(event: CoreEvent.SnackbarRequested) {
        val label = event.actionLabel?.takeIf(String::isNotBlank)
        val notice = if (label != null) "[${event.extensionId}] ${event.text} ($label)" else "[${event.extensionId}] ${event.text}"
        statusNotice = notice
        if (interactiveTuiMode) {
            if (label != null) {
                pendingSnackbar?.let { prev -> client.sendSnackbarReply(prev.messageId, actionClicked = false) }
                pendingSnackbar = PendingTuiSnackbar(event.messageId, event.extensionId, event.text, label)
            } else {
                client.sendSnackbarReply(event.messageId, actionClicked = false)
            }
            return
        }
        if (!options.json) {
            console.error(console.styled(notice, TuiStyle(fg = TuiColor.Yellow)))
            val clicked = label != null && console.isInteractive && console.confirm("Run '$label'?", default = false)
            client.sendSnackbarReply(event.messageId, actionClicked = clicked)
        } else {
            client.sendSnackbarReply(event.messageId, actionClicked = false)
        }
    }

    private fun handleExternalLoginRequest(event: CoreEvent.LoginRequested) {
        val extName = extensions.get(event.extensionId)?.name ?: event.extensionId
        val notice = "$extName wants you to sign in: `$ECHO_CLI_COMMAND auth login ${event.extensionId}`"
        statusNotice = notice
        if (!interactiveTuiMode && !options.json) {
            console.error(console.styled(notice, TuiStyle(fg = TuiColor.Yellow, bold = true)))
        }
    }

    override fun close() {
        pendingSnackbar?.let { prev -> client.sendSnackbarReply(prev.messageId, actionClicked = false) }
        pendingSnackbar = null
        tuiClockJob?.cancel()
        eventJob?.cancel()
        extensions.close()
        scope.cancel()
    }
}

/**
 * [EchoCliSession] backed by [CliConsole], enabling interactive `println`/`error`/`prompt`/`confirm`/`choose`
 * inside extension `cli { command(...) }` handlers.
 */
internal class ConsoleEchoCliSession(
    private val console: CliConsole,
    private val suppressStdout: Boolean = false,
) : EchoCliSession {
    override suspend fun println(text: String) {
        if (!suppressStdout) console.println(text)
    }

    override suspend fun error(text: String) {
        console.error(text)
    }

    override suspend fun prompt(label: String, default: String?, secret: Boolean): String? =
        console.prompt(label, default, secret)

    override suspend fun confirm(message: String, default: Boolean): Boolean =
        console.confirm(message, default)

    override suspend fun choose(title: String, options: List<CliChoiceOption>): String? =
        console.choose(
            title = title,
            options = options.map { CliChoice(id = it.id, label = it.label, detail = it.detail) },
        )
}

internal fun parseCliCommandInput(
    command: String,
    rawArgs: List<String>,
    spec: CliCommandSpec?,
): CliCommandInput {
    val positional = mutableListOf<String>()
    val options = linkedMapOf<String, String>()
    val flags = linkedSetOf<String>()
    val flagSpecs = spec?.options?.filter { it.isFlag }.orEmpty()
    val valueSpecs = spec?.options?.filter { !it.isFlag }.orEmpty()

    var i = 0
    while (i < rawArgs.size) {
        val token = rawArgs[i]
        i++
        if (token == "--") {
            while (i < rawArgs.size) {
                positional += rawArgs[i++]
            }
            break
        }
        if (token.startsWith("--") && token.length > 2) {
            val body = token.substring(2)
            val eqIdx = body.indexOf('=')
            if (eqIdx > 0) {
                options[body.substring(0, eqIdx)] = body.substring(eqIdx + 1)
            } else if (flagSpecs.any { it.name == body }) {
                flags += body
            } else if (valueSpecs.any { it.name == body } && i < rawArgs.size) {
                options[body] = rawArgs[i++]
            } else if (spec == null && i < rawArgs.size && !rawArgs[i].startsWith("-")) {
                options[body] = rawArgs[i++]
            } else {
                flags += body
            }
            continue
        }
        if (token.startsWith("-") && token.length == 2) {
            val short = token.substring(1)
            val matchedFlag = flagSpecs.firstOrNull { it.shortName == short }
            val matchedOpt = valueSpecs.firstOrNull { it.shortName == short }
            when {
                matchedFlag != null -> flags += matchedFlag.name
                matchedOpt != null && i < rawArgs.size -> options[matchedOpt.name] = rawArgs[i++]
                else -> flags += short
            }
            continue
        }
        positional += token
    }
    return CliCommandInput(
        command = command,
        positional = positional,
        options = options,
        flags = flags,
        rawArgs = rawArgs,
    )
}

internal fun formatDurationMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val hours = totalSec / 3600L
    val mins = (totalSec % 3600L) / 60L
    val secs = totalSec % 60L
    val secStr = secs.toString().padStart(2, '0')
    return if (hours > 0) {
        "$hours:${mins.toString().padStart(2, '0')}:$secStr"
    } else {
        "$mins:$secStr"
    }
}

internal fun parseSeekTargetMs(raw: String, currentPositionMs: Long, durationMs: Long): Long? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    val isRelative = trimmed.startsWith("+") || trimmed.startsWith("-")
    val sign = if (trimmed.startsWith("-")) -1L else 1L
    val body = if (isRelative) trimmed.substring(1) else trimmed

    val parsedMs = if (body.contains(':')) {
        val parts = body.split(':').map { it.toLongOrNull() ?: return null }
        when (parts.size) {
            2 -> (parts[0] * 60L + parts[1]) * 1000L
            3 -> (parts[0] * 3600L + parts[1] * 60L + parts[2]) * 1000L
            else -> return null
        }
    } else {
        val seconds = body.toDoubleOrNull() ?: return null
        (seconds * 1000.0).toLong()
    }

    val target = if (isRelative) currentPositionMs + sign * parsedMs else parsedMs
    val maxMs = durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE
    return target.coerceIn(0L, maxMs)
}
