@file:OptIn(ExperimentalSerializationApi::class)

package dev.brahmkshatriya.echo.extensions.kmplayer.driver

import android.content.Context
import android.graphics.Matrix
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.TextureView
import android.view.View
import androidx.annotation.OptIn as AndroidOptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import dev.brahmkshatriya.echo.host.EchoAndroidDeckUpdateListener
import dev.brahmkshatriya.echo.host.EchoAndroidDriver
import dev.brahmkshatriya.kmplayer.KMPlayer
import dev.brahmkshatriya.kmplayer.KMPlayerAndroid
import dev.brahmkshatriya.kmplayer.exoPlayer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.encodeToByteArray
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Barebones Android DEX driver for universal `kmplayer.ewasm`.
 *
 * Implements ONLY the tiny ABI-stable [EchoAndroidDriver] interface (zero Compose, zero Material3,
 * zero `:client` coupling) and binds hardware video directly to Android's [Surface], plus native
 * Media3 ExoPlayer support for [DriverDrmDto] and custom HTTP methods (`POST`, `HEAD`).
 */
@AndroidOptIn(UnstableApi::class)
public class KmPlayerAndroidDriver : EchoAndroidDriver {
    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var deckUpdateListener: EchoAndroidDeckUpdateListener? = null

    private val playersByDeckId = ConcurrentHashMap<String, KMPlayer>()
    private val textureBindings = ConcurrentHashMap<String, TextureViewBinding>()

    private val engine = KmPlayerDriverEngine(
        platformName = "android",
        supportsAudioOffload = true,
        supportsVideoShm = false,
        cacheDirResolver = { cacheName ->
            appContext?.let { ctx -> File(File(ctx.cacheDir, "kmplayer"), cacheName).absolutePath }
        },
        shmController = null,
        customLoadHandler = ::loadWithAndroidMedia3,
        supportsVideoOutput = true,
        onDeckCreated = { id, player -> playersByDeckId[id] = player },
        onDeckClosed = { id ->
            playersByDeckId.remove(id)
            textureBindings.remove(id)?.detach(clearExoView = false)
        },
        onDeckUpdate = ::publishDeckUpdate,
    )

    override fun initialize(context: Context) {
        val appCtx = context.applicationContext ?: context
        appContext = appCtx
        KMPlayerAndroid.initialize(appCtx)
    }

    override fun call(method: String, payload: ByteArray): ByteArray =
        runBlocking { engine.dispatch(method, payload) }

    override fun attachVideoSurface(deckId: String, surface: Surface?, scale: String): Boolean {
        val player = playersByDeckId[deckId] ?: return false
        val exo = player.exoPlayer ?: return false
        if (surface != null) {
            textureBindings.remove(deckId)?.detach(clearExoView = true)
        }
        val scalingMode = when (scale.lowercase()) {
            "crop" -> C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
            else -> C.VIDEO_SCALING_MODE_SCALE_TO_FIT
        }
        runOnLooper(exo.applicationLooper) {
            try {
                exo.videoScalingMode = scalingMode
                exo.setVideoSurface(surface)
            } catch (_: Throwable) {
            }
        }
        return true
    }

    override fun attachVideoTextureView(
        deckId: String,
        textureView: TextureView?,
        scale: String,
    ): Boolean {
        if (textureView == null) {
            val previous = textureBindings.remove(deckId) ?: return false
            previous.detach(clearExoView = true)
            return true
        }
        val player = playersByDeckId[deckId] ?: return false
        val exo = player.exoPlayer ?: return false
        val existing = textureBindings[deckId]
        if (existing != null && existing.view === textureView) {
            existing.updateScale(scale)
            return true
        }
        existing?.detach(clearExoView = true)
        val binding = TextureViewBinding(
            view = textureView,
            exo = exo,
            scale = scale,
        )
        textureBindings[deckId] = binding
        binding.attach()
        return true
    }

    override fun setDeckUpdateListener(listener: EchoAndroidDeckUpdateListener?): Boolean {
        deckUpdateListener = listener
        return true
    }

    override fun close() {
        deckUpdateListener = null
        val activeBindings = textureBindings.values.toList()
        textureBindings.clear()
        for (binding in activeBindings) {
            binding.detach(clearExoView = false)
        }
        runBlocking { engine.closeAll() }
        playersByDeckId.clear()
    }

    private fun publishDeckUpdate(push: DriverDeckPushDto) {
        val listener = deckUpdateListener ?: return
        val payload = DriverCbor.encodeToByteArray(
            DriverPollResultDto(state = push.state, events = push.events),
        )
        listener.onDeckUpdate(push.deckId, payload)
    }

    private suspend fun loadWithAndroidMedia3(
        deck: ManagedDriverDeck,
        source: DriverSourceDto,
        playWhenReady: Boolean,
        uriOverride: String?,
    ): Boolean {
        val ctx = appContext ?: return false
        val exo = deck.player.exoPlayer ?: return false
        val mediaSource = buildAndroidMediaSource(ctx, source, uriOverride) ?: return false
        val done = CompletableDeferred<Unit>()
        Handler(exo.applicationLooper).post {
            try {
                exo.setMediaSource(mediaSource)
                exo.playWhenReady = playWhenReady
                exo.prepare()
                done.complete(Unit)
            } catch (t: Throwable) {
                done.completeExceptionally(t)
            }
        }
        done.await()
        return true
    }
}

@AndroidOptIn(UnstableApi::class)
private fun buildAndroidMediaSource(
    context: Context,
    source: DriverSourceDto,
    uriOverride: String? = null,
): MediaSource? = when (source.kind) {
    "merged" -> {
        val audio = source.audio?.let { buildAndroidMediaSource(context, it) } ?: return null
        val video = source.video?.let { buildAndroidMediaSource(context, it) } ?: return null
        MergingMediaSource(true, true, video, audio)
    }
    "http", "local" -> {
        val targetUri = source.uri ?: uriOverride ?: return null
        val itemBuilder = MediaItem.Builder().setUri(targetUri)
        val mime = source.mimeType ?: when (source.format?.lowercase()) {
            "hls" -> MimeTypes.APPLICATION_M3U8
            "dash" -> MimeTypes.APPLICATION_MPD
            else -> null
        }
        mime?.let(itemBuilder::setMimeType)
        source.drm?.let { drm ->
            val uuid = resolveAndroidDrmUuid(drm)
                ?: throw UnsupportedOperationException("Unsupported Android DRM scheme '${drm.scheme}'")
            val drmBuilder = MediaItem.DrmConfiguration.Builder(uuid)
            drm.licenseUrl?.takeIf(String::isNotBlank)?.let(drmBuilder::setLicenseUri)
            if (drm.headers.isNotEmpty()) {
                drmBuilder.setLicenseRequestHeaders(drm.headers)
            }
            itemBuilder.setDrmConfiguration(drmBuilder.build())
        }
        val dataSourceFactory = buildAndroidDataSourceFactory(
            context = context,
            headers = source.headers,
            method = source.method,
            targetUri = targetUri,
        )
        DefaultMediaSourceFactory(dataSourceFactory).createMediaSource(itemBuilder.build())
    }
    else -> null
}

private fun resolveAndroidDrmUuid(drm: DriverDrmDto): UUID? {
    val explicitUuid = drm.keySystem?.trim()?.takeIf(String::isNotEmpty)?.let { raw ->
        runCatching { UUID.fromString(raw) }.getOrNull()
    }
    if (explicitUuid != null) return explicitUuid
    return when (drm.scheme.trim().lowercase()) {
        "widevine" -> C.WIDEVINE_UUID
        "playready" -> C.PLAYREADY_UUID
        "clearkey", "clear_key", "clear-key" -> C.CLEARKEY_UUID
        else -> runCatching { UUID.fromString(drm.scheme.trim()) }.getOrNull()
    }
}

private fun buildAndroidDataSourceFactory(
    context: Context,
    headers: Map<String, String>,
    method: String?,
    targetUri: String,
): DataSource.Factory {
    val httpFactory = DefaultHttpDataSource.Factory()
        .setAllowCrossProtocolRedirects(true)
    val userAgent = headers.entries.firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }?.value
    if (userAgent != null) {
        httpFactory.setUserAgent(userAgent)
    }
    val remaining = headers.filterKeys { !it.equals("User-Agent", ignoreCase = true) }
    if (remaining.isNotEmpty()) {
        httpFactory.setDefaultRequestProperties(remaining)
    }
    val methodCode = resolveMedia3HttpMethod(method)
    val upstreamFactory: DataSource.Factory = if (methodCode != null) {
        DataSource.Factory {
            HttpMethodOverrideDataSource(httpFactory.createDataSource(), methodCode, targetUri)
        }
    } else {
        httpFactory
    }
    return DefaultDataSource.Factory(context, upstreamFactory)
}

private fun resolveMedia3HttpMethod(method: String?): Int? {
    val normalized = method?.trim()?.uppercase()?.takeIf(String::isNotEmpty) ?: return null
    return when (normalized) {
        "GET" -> null
        "POST" -> DataSpec.HTTP_METHOD_POST
        "HEAD" -> DataSpec.HTTP_METHOD_HEAD
        else -> throw UnsupportedOperationException("Android Media3 does not support HTTP method '$normalized'")
    }
}

private class HttpMethodOverrideDataSource(
    private val delegate: DataSource,
    private val httpMethod: Int,
    private val targetUri: String,
) : DataSource {
    @Suppress("AndroidLintUseKtx")
    private val targetParsedUri: Uri = Uri.parse(targetUri)

    override fun addTransferListener(transferListener: TransferListener) =
        delegate.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        val matchesRoot = dataSpec.uri == targetParsedUri || dataSpec.uri.toString() == targetUri
        val spec = if (matchesRoot) {
            dataSpec.buildUpon()
                .setHttpMethod(httpMethod)
                .build()
        } else {
            dataSpec
        }
        return delegate.open(spec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        delegate.read(buffer, offset, length)

    override fun getUri(): Uri? = delegate.uri

    override fun getResponseHeaders(): Map<String, List<String>> = delegate.responseHeaders

    override fun close() = delegate.close()
}

private fun runOnLooper(looper: Looper, block: () -> Unit) {
    if (Looper.myLooper() == looper) {
        block()
    } else {
        Handler(looper).post(block)
    }
}

@AndroidOptIn(UnstableApi::class)
private class TextureViewBinding(
    val view: TextureView,
    val exo: ExoPlayer,
    @Volatile
    private var scale: String,
) {
    private val mainLooper = Looper.getMainLooper()

    @Volatile
    private var detached = false

    @Volatile
    private var videoWidth = 0

    @Volatile
    private var videoHeight = 0

    @Volatile
    private var pixelWidthHeightRatio = 1f

    private val layoutListener = View.OnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
        if ((r - l) != (oldR - oldL) || (b - t) != (oldB - oldT) || videoWidth > 0) {
            applyTransformOnMain()
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onVideoSizeChanged(videoSize: VideoSize) {
            updateVideoSize(videoSize)
        }

        override fun onRenderedFirstFrame() {
            val current = exo.videoSize
            if (current.width > 0 && current.height > 0) {
                updateVideoSize(current)
            } else {
                revealViewOnMain()
            }
        }
    }

    fun attach() {
        runOnLooper(mainLooper) {
            if (!detached) {
                view.addOnLayoutChangeListener(layoutListener)
            }
        }
        runOnLooper(exo.applicationLooper) {
            if (detached) return@runOnLooper
            try {
                // TextureView applies its own aspect-preserving matrix; disable MediaCodec cropping.
                exo.videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT
                exo.addListener(playerListener)
                exo.setVideoTextureView(view)
                val current = exo.videoSize
                if (current.width > 0 && current.height > 0) {
                    updateVideoSize(current)
                } else {
                    hideUntilSizedOnMain()
                }
            } catch (_: Throwable) {
            }
        }
    }

    fun updateScale(newScale: String) {
        scale = newScale
        applyTransformOnMain()
    }

    fun detach(clearExoView: Boolean) {
        if (detached) return
        detached = true
        runOnLooper(exo.applicationLooper) {
            try {
                exo.removeListener(playerListener)
                if (clearExoView) {
                    exo.clearVideoTextureView(view)
                }
            } catch (_: Throwable) {
            }
        }
        runOnLooper(mainLooper) {
            view.removeOnLayoutChangeListener(layoutListener)
            view.setTransform(null)
            view.alpha = 1f
        }
    }

    fun updateVideoSize(videoSize: VideoSize) {
        if (detached || videoSize.width <= 0 || videoSize.height <= 0) return
        videoWidth = videoSize.width
        videoHeight = videoSize.height
        pixelWidthHeightRatio = videoSize.pixelWidthHeightRatio
            .takeIf { it > 0f && it.isFinite() } ?: 1f
        applyTransformOnMain()
    }

    private fun hideUntilSizedOnMain() {
        runOnLooper(mainLooper) {
            if (!detached && videoWidth <= 0) {
                view.alpha = 0f
            }
        }
    }

    fun revealViewOnMain() {
        runOnLooper(mainLooper) {
            if (!detached && view.alpha < 1f) {
                view.alpha = 1f
            }
        }
    }

    private fun applyTransformOnMain() {
        runOnLooper(mainLooper) {
            if (detached) return@runOnLooper
            val vw = view.width
            val vh = view.height
            val w = videoWidth
            val h = videoHeight
            if (vw <= 0 || vh <= 0 || w <= 0 || h <= 0) return@runOnLooper
            view.setTransform(
                computeTextureViewMatrix(
                    viewWidth = vw,
                    viewHeight = vh,
                    videoWidth = w,
                    videoHeight = h,
                    pixelWidthHeightRatio = pixelWidthHeightRatio,
                    scale = scale,
                ),
            )
            view.invalidate()
            if (view.alpha < 1f) {
                view.alpha = 1f
            }
        }
    }
}

internal fun computeTextureViewMatrix(
    viewWidth: Int,
    viewHeight: Int,
    videoWidth: Int,
    videoHeight: Int,
    pixelWidthHeightRatio: Float,
    scale: String,
): Matrix {
    val vw = viewWidth.toFloat()
    val vh = viewHeight.toFloat()
    val effectiveVideoWidth = videoWidth.toFloat() * pixelWidthHeightRatio
    val videoAspect = effectiveVideoWidth / videoHeight.toFloat()
    val viewAspect = vw / vh
    val scaleX: Float
    val scaleY: Float
    when (scale.lowercase()) {
        "fill" -> {
            scaleX = 1f
            scaleY = 1f
        }
        "crop" -> {
            if (videoAspect > viewAspect) {
                scaleX = videoAspect / viewAspect
                scaleY = 1f
            } else {
                scaleX = 1f
                scaleY = viewAspect / videoAspect
            }
        }
        else -> {
            if (videoAspect > viewAspect) {
                scaleX = 1f
                scaleY = viewAspect / videoAspect
            } else {
                scaleX = videoAspect / viewAspect
                scaleY = 1f
            }
        }
    }
    return Matrix().apply {
        setScale(scaleX, scaleY, vw * 0.5f, vh * 0.5f)
    }
}
