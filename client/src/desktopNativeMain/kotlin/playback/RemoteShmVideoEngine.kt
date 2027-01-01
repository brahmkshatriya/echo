package dev.brahmkshatriya.echo.core

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import dev.brahmkshatriya.echo.app.extensions.BackgroundVideoPlayerEngine
import dev.brahmkshatriya.echo.app.playback.PlayableSource
import dev.brahmkshatriya.echo.app.playback.PlayerDeck
import dev.brahmkshatriya.echo.app.playback.PlayerDeckConfig
import dev.brahmkshatriya.echo.app.playback.PlayerDeckEvent
import dev.brahmkshatriya.echo.app.playback.PlayerDeckState
import dev.brahmkshatriya.echo.app.playback.PlayerEngine
import dev.brahmkshatriya.echo.app.playback.PlayerEngineCapabilities
import dev.brahmkshatriya.echo.app.playback.VideoScale
import kotlin.coroutines.coroutineContext
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo

private const val VIDEO_POLL_INTERVAL_MS = 16L
private const val VIDEO_RESIZE_DEBOUNCE_MS = 120L
private const val VIDEO_PAUSED_SETTLE_POLL_MS = 120L
private const val VIDEO_PAUSED_SETTLE_POLLS = 3

/**
 * Lightweight UI-side [PlayerEngine] used only while `echo --ui` mirrors playback from headless
 * `echo --core`. Renders video frames streamed over POSIX shared memory from whichever active
 * `PlayerDeck` (`kmplayer.ewasm` or any third-party `PlayerEngine` extension) is running
 * inside `echo --core`, without loading GStreamer or audio libraries in the UI process.
 */
class RemoteShmVideoEngine(
    private val client: EchoCoreClient,
) : BackgroundVideoPlayerEngine {
    var playbackActiveProvider: () -> Boolean = { true }
    var frameWakeKeyProvider: () -> Long = { 0L }

    override val id: String = "echo.remote.shm"
    override val name: String = "Echo Core Remote Video"
    override val capabilities: PlayerEngineCapabilities = PlayerEngineCapabilities(
        audio = true,
        video = true,
    )

    val dummyDeck: PlayerDeck = object : PlayerDeck {
        override val capabilities: PlayerEngineCapabilities = this@RemoteShmVideoEngine.capabilities
        override val state: StateFlow<PlayerDeckState> = MutableStateFlow(PlayerDeckState())
        override val events: SharedFlow<PlayerDeckEvent> = MutableSharedFlow()
        override var volume: Double = 100.0
        override var muted: Boolean = false
        override var speed: Double = 1.0

        override suspend fun load(
            source: PlayableSource,
            playWhenReady: Boolean,
            uriOverride: String?,
        ): Result<Unit> = Result.success(Unit)

        override fun play(): Result<Unit> = Result.success(Unit)
        override fun pause(): Result<Unit> = Result.success(Unit)
        override fun stop(): Result<Unit> = Result.success(Unit)
        override fun seekTo(positionMs: Long): Result<Unit> = Result.success(Unit)
        override fun setVolume(volume: Double): Result<Unit> = Result.success(Unit)
        override fun close() = Unit
    }

    override fun createDeck(config: PlayerDeckConfig): PlayerDeck = dummyDeck

    @Composable
    override fun VideoSurface(deck: PlayerDeck, scale: VideoScale, modifier: Modifier) {
        var surfaceSize by remember { mutableStateOf(IntSize.Zero) }
        var debouncedSize by remember { mutableStateOf(IntSize.Zero) }
        var bitmap by remember { mutableStateOf<ImageBitmap?>(null) }
        var frameTick by remember { mutableIntStateOf(0) }
        val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
        val windowVisible = lifecycleState.isAtLeast(Lifecycle.State.STARTED)

        LaunchedEffect(surfaceSize) {
            if (surfaceSize.width < 16 || surfaceSize.height < 16) return@LaunchedEffect
            if (debouncedSize == IntSize.Zero) {
                debouncedSize = surfaceSize
            } else {
                delay(VIDEO_RESIZE_DEBOUNCE_MS.milliseconds)
                debouncedSize = surfaceSize
            }
        }

        DisposableEffect(client, windowVisible) {
            if (!windowVisible) client.detachVideo()
            onDispose { client.detachVideo() }
        }

        var attachedShm by remember { mutableStateOf<CoreResponse.VideoAttached?>(null) }

        LaunchedEffect(client, windowVisible) {
            if (!windowVisible) return@LaunchedEffect
            client.events.collect { event ->
                if (event is CoreEvent.VideoReattached) {
                    attachedShm = CoreResponse.VideoAttached(
                        shmName = event.shmName,
                        sizeBytes = event.sizeBytes,
                    )
                }
            }
        }

        LaunchedEffect(client, debouncedSize, scale, windowVisible) {
            if (!windowVisible) {
                attachedShm = null
                return@LaunchedEffect
            }
            val width = debouncedSize.width.coerceIn(0, 1920)
            val height = debouncedSize.height.coerceIn(0, 1080)
            if (width < 16 || height < 16) return@LaunchedEffect
            attachedShm = client.attachVideo(width, height, scale)
        }

        LaunchedEffect(attachedShm, windowVisible) {
            val attached = attachedShm
            if (!windowVisible || attached == null) return@LaunchedEffect
            val reader = openCoreShmVideoReader(attached.shmName, attached.sizeBytes) ?: return@LaunchedEffect
            val skiaBitmap = Bitmap()
            try {
                pollShmVideoFrames(
                    reader = reader,
                    skiaBitmap = skiaBitmap,
                    onFrame = { nextBitmap ->
                        bitmap = nextBitmap
                        frameTick++
                    },
                )
            } finally {
                bitmap = null
                reader.close()
                skiaBitmap.close()
            }
        }

        Box(modifier = modifier.onSizeChanged { surfaceSize = it }) {
            val currentBitmap = bitmap
            val tick = frameTick
            if (currentBitmap != null && tick >= 0) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawImage(
                        image = currentBitmap,
                        dstSize = IntSize(size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceAtLeast(1)),
                    )
                }
            }
        }
    }

    @Composable
    override fun BackgroundVideoSurface(
        url: String,
        headers: Map<String, String>,
        scale: VideoScale,
        playing: Boolean,
        modifier: Modifier,
    ) {
        var surfaceSize by remember { mutableStateOf(IntSize.Zero) }
        var debouncedSize by remember { mutableStateOf(IntSize.Zero) }
        var bitmap by remember { mutableStateOf<ImageBitmap?>(null) }
        var frameTick by remember { mutableIntStateOf(0) }
        val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
        val windowVisible = lifecycleState.isAtLeast(Lifecycle.State.STARTED)

        LaunchedEffect(surfaceSize) {
            if (surfaceSize.width < 16 || surfaceSize.height < 16) return@LaunchedEffect
            if (debouncedSize == IntSize.Zero) {
                debouncedSize = surfaceSize
            } else {
                delay(VIDEO_RESIZE_DEBOUNCE_MS.milliseconds)
                debouncedSize = surfaceSize
            }
        }

        DisposableEffect(client, url, headers, windowVisible) {
            if (!windowVisible) client.detachBackgroundVideo()
            onDispose { client.detachBackgroundVideo() }
        }

        var attachedShm by remember(url, headers) { mutableStateOf<CoreResponse.VideoAttached?>(null) }

        LaunchedEffect(client, url, headers, debouncedSize, scale, windowVisible) {
            if (!windowVisible || url.isBlank()) {
                attachedShm = null
                return@LaunchedEffect
            }
            val width = debouncedSize.width.coerceIn(0, 1280)
            val height = debouncedSize.height.coerceIn(0, 1280)
            if (width < 16 || height < 16) return@LaunchedEffect
            attachedShm = client.attachBackgroundVideo(
                url = url,
                headers = headers,
                width = width,
                height = height,
                scale = scale,
                playing = playing,
            )
        }

        LaunchedEffect(client, attachedShm, playing, windowVisible) {
            if (attachedShm != null && windowVisible) {
                client.setBackgroundVideoPlaying(playing)
            }
        }

        LaunchedEffect(attachedShm, windowVisible, playing) {
            val attached = attachedShm
            if (!windowVisible || attached == null) return@LaunchedEffect
            val reader = openCoreShmVideoReader(attached.shmName, attached.sizeBytes) ?: return@LaunchedEffect
            val skiaBitmap = Bitmap()
            try {
                pollShmVideoFrames(
                    reader = reader,
                    skiaBitmap = skiaBitmap,
                    isActivePlayback = { playing },
                    onFrame = { nextBitmap ->
                        bitmap = nextBitmap
                        frameTick++
                    },
                )
            } finally {
                bitmap = null
                reader.close()
                skiaBitmap.close()
            }
        }

        Box(modifier = modifier.onSizeChanged { surfaceSize = it }) {
            val currentBitmap = bitmap
            val tick = frameTick
            if (currentBitmap != null && tick >= 0) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawImage(
                        image = currentBitmap,
                        dstSize = IntSize(size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceAtLeast(1)),
                    )
                }
            }
        }
    }

    private suspend fun pollShmVideoFrames(
        reader: CoreShmVideoReader,
        skiaBitmap: Bitmap,
        isActivePlayback: () -> Boolean = { playbackActiveProvider() },
        onFrame: (ImageBitmap) -> Unit,
    ) {
        var lastSeq = 0L
        var pausedIdlePolls = 0
        while (coroutineContext.isActive) {
            val frame = reader.readLatestFrame(lastSeq)
            if (frame != null) {
                lastSeq = frame.seq
                pausedIdlePolls = 0
                val info = ImageInfo(
                    width = frame.width,
                    height = frame.height,
                    colorType = ColorType.BGRA_8888,
                    alphaType = ColorAlphaType.PREMUL,
                )
                skiaBitmap.installPixels(info, frame.bgra, frame.stride)
                onFrame(skiaBitmap.asComposeImageBitmap())
            }
            if (isActivePlayback()) {
                pausedIdlePolls = 0
                delay(VIDEO_POLL_INTERVAL_MS.milliseconds)
            } else if (pausedIdlePolls < VIDEO_PAUSED_SETTLE_POLLS) {
                pausedIdlePolls++
                delay(VIDEO_PAUSED_SETTLE_POLL_MS.milliseconds)
            } else {
                val wakeKey = frameWakeKeyProvider()
                snapshotFlow {
                    isActivePlayback() || frameWakeKeyProvider() != wakeKey
                }.first { it }
                pausedIdlePolls = 0
            }
        }
    }
}

/**
 * Rasterizes a Compose [Painter] into little-endian BGRA bytes suitable for `kld_tray_update`.
 * Returns `null` if the painter has not loaded any visible pixels yet (for example, while an
 * async `painterResource` vector is still initializing on its first frame).
 */
fun rasterizePainterToTrayBgra(painter: Painter, sizePx: Int): ByteArray? {
    val image = ImageBitmap(sizePx, sizePx)
    val canvas = androidx.compose.ui.graphics.Canvas(image)
    val drawScope = CanvasDrawScope()
    drawScope.draw(
        density = Density(1f),
        layoutDirection = LayoutDirection.Ltr,
        canvas = canvas,
        size = Size(sizePx.toFloat(), sizePx.toFloat()),
    ) {
        with(painter) {
            draw(size = this@draw.size)
        }
    }
    val argb = IntArray(sizePx * sizePx)
    image.readPixels(argb)
    var hasVisiblePixel = false
    val out = ByteArray(argb.size * 4)
    for (i in argb.indices) {
        val px = argb[i]
        val alpha = (px ushr 24) and 0xFF
        if (alpha != 0) hasVisiblePixel = true
        val offset = i * 4
        out[offset] = (px and 0xFF).toByte()
        out[offset + 1] = ((px ushr 8) and 0xFF).toByte()
        out[offset + 2] = ((px ushr 16) and 0xFF).toByte()
        out[offset + 3] = alpha.toByte()
    }
    return if (hasVisiblePixel) out else null
}
