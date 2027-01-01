package dev.brahmkshatriya.echo.host

import android.content.Context
import android.net.Uri
import android.view.Surface
import android.view.TextureView

/**
 * Tiny, ABI-stable contract implemented by barebones Android `.dex` / `.apk` drivers bundled inside
 * a universal `.ewasm` extension archive (`artifacts.drivers["android"]`).
 *
 * Intentionally carries zero Compose, Material3, or `:client` dependencies so Echo upgrades never
 * break externally installed Android drivers.
 */
public interface EchoAndroidDriver {
    /** Called once with the host application [Context] before any [call] invocation. */
    public fun initialize(context: Context) {}

    /** Executes a binary CBOR control-plane or direct fast-path method call and returns CBOR bytes. */
    public fun call(method: String, payload: ByteArray): ByteArray

    /** Optional direct hardware video surface binding for player drivers (Media3, libmpv, etc.). */
    public fun attachVideoSurface(deckId: String, surface: Surface?, scale: String = "fit"): Boolean = false

    /**
     * Optional direct [TextureView] binding for player drivers that apply view-level aspect-ratio
     * transforms (e.g., Media3 ExoPlayer, whose `videoScalingMode` only applies to `SurfaceView`).
     * Return `false` when the driver prefers raw [Surface] delivery via [attachVideoSurface].
     */
    public fun attachVideoTextureView(
        deckId: String,
        textureView: TextureView?,
        scale: String = "fit",
    ): Boolean = false

    /**
     * Optional direct state/event push registration for player drivers.
     * Returns `true` when this driver pushes binary CBOR deck poll payloads to [listener],
     * letting Echo receive transitions immediately without timer polling.
     */
    public fun setDeckUpdateListener(listener: EchoAndroidDeckUpdateListener?): Boolean = false

    /** Releases all native players, threads, or JNI handles owned by this driver. */
    public fun close() {}
}

/**
 * Pure Android/Java callback receiving binary CBOR deck-update payloads pushed directly from a
 * player driver whenever playback state or events change.
 */
public fun interface EchoAndroidDeckUpdateListener {
    public fun onDeckUpdate(deckId: String, payload: ByteArray)
}

/**
 * Pure Android/Java callback receiving a picked [Uri] (or `null` if cancelled) across the
 * dynamically loaded Android DEX driver boundary without exposing Kotlin stdlib types.
 */
public fun interface EchoAndroidUriCallback {
    public fun onResult(uri: Uri?)
}

/**
 * Host-provided Storage Access Framework (`OpenDocumentTree`) bridge exposed to dynamically loaded
 * Android DEX drivers via [EchoAndroidDriverContext.documentTreePicker].
 */
public fun interface EchoAndroidDocumentTreePicker {
    public fun pickDocumentTree(callback: EchoAndroidUriCallback)
}

/** Application context & host-bridge registry populated by Echo's Android `Application` / `Activity`. */
public object EchoAndroidDriverContext {
    @Volatile
    public var appContext: Context? = null

    @Volatile
    public var documentTreePicker: EchoAndroidDocumentTreePicker? = null
}
