package dev.brahmkshatriya.echo.models

import kotlinx.serialization.Serializable

/**
 * Target image encoding format supported by [dev.brahmkshatriya.echo.dsl.EchoImageProcessor].
 *
 * @property mimeType Canonical MIME type produced when encoding in this format.
 */
@Serializable
public enum class ImageFormat(public val mimeType: String) {
    /** Baseline lossy JPEG (`image/jpeg`). Transparent pixels are composited onto opaque black. */
    Jpeg("image/jpeg"),

    /** Lossless PNG (`image/png`), preserving alpha transparency. */
    Png("image/png"),

    /** Lossy/lossless WebP (`image/webp`). May throw [EchoError.NotSupported] on hosts without a WebP encoder. */
    Webp("image/webp"),
}

/**
 * Parameters controlling host-side image resizing and re-encoding via
 * [dev.brahmkshatriya.echo.dsl.EchoImageProcessor.reencode].
 *
 * When [maxWidth] and/or [maxHeight] are set, the image is scaled down proportionally so it fits
 * within the requested bounds without ever upscaling smaller images. When both are `null`, the
 * original pixel dimensions are preserved.
 *
 * @property format Target output format (defaults to [ImageFormat.Jpeg]).
 * @property quality Compression quality in `1..100` for lossy formats (defaults to `85`; ignored for lossless [ImageFormat.Png]).
 * @property maxWidth Optional maximum output width in pixels (`> 0`).
 * @property maxHeight Optional maximum output height in pixels (`> 0`).
 */
@Serializable
public data class ImageEncodeOptions(
    public val format: ImageFormat = ImageFormat.Jpeg,
    public val quality: Int = 85,
    public val maxWidth: Int? = null,
    public val maxHeight: Int? = null,
) {
    init {
        require(quality in 1..100) { "Image quality must be in 1..100: $quality" }
        if (maxWidth != null) require(maxWidth > 0) { "maxWidth must be positive: $maxWidth" }
        if (maxHeight != null) require(maxHeight > 0) { "maxHeight must be positive: $maxHeight" }
    }
}

/**
 * Re-encoded image payload returned by [dev.brahmkshatriya.echo.dsl.EchoImageProcessor.reencode].
 *
 * @property bytes Encoded output image bytes.
 * @property mimeType MIME type of [bytes] (e.g., `"image/jpeg"`, `"image/png"`, or `"image/webp"`).
 * @property width Output width in pixels.
 * @property height Output height in pixels.
 */
@Serializable
public data class EncodedImage(
    public val bytes: ByteArray,
    public val mimeType: String,
    public val width: Int,
    public val height: Int,
) {
    /** Converts this re-encoded payload into an [ImageSource.Bytes] instance. */
    public fun toImageSource(crop: Boolean = false): ImageSource.Bytes =
        ImageSource.Bytes(data = bytes, mimeType = mimeType, crop = crop)

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is EncodedImage &&
                bytes.contentEquals(other.bytes) &&
                mimeType == other.mimeType &&
                width == other.width &&
                height == other.height
            )

    override fun hashCode(): Int {
        var result = bytes.contentHashCode()
        result = 31 * result + mimeType.hashCode()
        result = 31 * result + width
        result = 31 * result + height
        return result
    }
}
