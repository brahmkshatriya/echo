@file:OptIn(ExperimentalSerializationApi::class)

package dev.brahmkshatriya.echo.extensions.kmplayer.driver

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.Surface
import androidx.annotation.OptIn as AndroidOptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.TransferListener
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
        onDeckClosed = { id -> playersByDeckId.remove(id) },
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
        val scalingMode = when (scale.lowercase()) {
            "crop" -> C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
            else -> C.VIDEO_SCALING_MODE_SCALE_TO_FIT
        }
        val looper = exo.applicationLooper
        val apply = {
            try {
                exo.videoScalingMode = scalingMode
                exo.setVideoSurface(surface)
            } catch (_: Throwable) {
            }
        }
        if (Looper.myLooper() == looper) {
            apply()
        } else {
            Handler(looper).post(apply)
        }
        return true
    }

    override fun setDeckUpdateListener(listener: EchoAndroidDeckUpdateListener?): Boolean {
        deckUpdateListener = listener
        return true
    }

    override fun close() {
        deckUpdateListener = null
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
