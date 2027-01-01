@file:OptIn(ExperimentalForeignApi::class, UnsafeNumber::class)

package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.dsl.EchoImageProcessor
import dev.brahmkshatriya.echo.models.EncodedImage
import dev.brahmkshatriya.echo.models.ImageEncodeOptions
import dev.brahmkshatriya.echo.models.ImageFormat
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.ULongVar
import kotlinx.cinterop.UnsafeNumber
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.invoke
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import platform.gdiplus.EncoderParameterValueTypeLong
import platform.gdiplus.EncoderParameters
import platform.gdiplus.EncoderQuality
import platform.gdiplus.GdipCreateBitmapFromScan0
import platform.gdiplus.GdipDeleteGraphics
import platform.gdiplus.GdipDisposeImage
import platform.gdiplus.GdipDrawImageRectI
import platform.gdiplus.GdipGetImageEncoders
import platform.gdiplus.GdipGetImageEncodersSize
import platform.gdiplus.GdipGetImageGraphicsContext
import platform.gdiplus.GdipGetImageHeight
import platform.gdiplus.GdipGetImageWidth
import platform.gdiplus.GdipGraphicsClear
import platform.gdiplus.GdipLoadImageFromStream
import platform.gdiplus.GdipSaveImageToStream
import platform.gdiplus.GdipSetInterpolationMode
import platform.gdiplus.GdiplusStartup
import platform.gdiplus.GdiplusStartupInput
import platform.gdiplus.ImageCodecInfo
import platform.gdiplus.InterpolationModeHighQualityBicubic
import platform.gdiplus.PixelFormat24bppRGB
import platform.gdiplus.PixelFormat32bppARGB
import platform.posix.CLSID
import platform.posix.memcpy
import platform.windows.CreateStreamOnHGlobal
import platform.windows.GMEM_MOVEABLE
import platform.windows.GetHGlobalFromStream
import platform.windows.GlobalAlloc
import platform.windows.GlobalFree
import platform.windows.GlobalLock
import platform.windows.GlobalSize
import platform.windows.GlobalUnlock
import platform.windows.IStream
import platform.windows.STATFLAG_NONAME
import platform.windows.STATSTG

private const val GDIPLUS_OK: UInt = 0u

private val gdiplusInitialized: Boolean by lazy {
    memScoped {
        val token = alloc<ULongVar>()
        val input = alloc<GdiplusStartupInput>()
        input.GdiplusVersion = 1u
        input.DebugEventCallback = null
        input.SuppressBackgroundThread = 0
        input.SuppressExternalCodecs = 0
        GdiplusStartup(token.ptr, input.ptr, null) == GDIPLUS_OK
    }
}

public actual fun createPlatformImageProcessor(): EchoImageProcessor = WindowsEchoImageProcessor

private object WindowsEchoImageProcessor : EchoImageProcessor {
    override suspend fun reencode(
        bytes: ByteArray,
        options: ImageEncodeOptions,
    ): EncodedImage = withContext(Dispatchers.Default) {
        validateImageInput(bytes)
        if (!gdiplusInitialized) {
            return@withContext reencodeWithPureKotlin(bytes, options, platformLabel = "Windows")
        }
        reencodeWithGdiPlus(bytes, options)
            ?: reencodeWithPureKotlin(bytes, options, platformLabel = "Windows")
    }
}

private fun reencodeWithGdiPlus(bytes: ByteArray, options: ImageEncodeOptions): EncodedImage? = memScoped {
    val inStream = createInputIStream(bytes) ?: return null
    try {
        val srcImageVar = alloc<COpaquePointerVar>()
        if (GdipLoadImageFromStream(inStream, srcImageVar.ptr) != GDIPLUS_OK) {
            return null
        }
        val srcImage = srcImageVar.value ?: return null
        try {
            val wVar = alloc<UIntVar>()
            val hVar = alloc<UIntVar>()
            if (GdipGetImageWidth(srcImage, wVar.ptr) != GDIPLUS_OK ||
                GdipGetImageHeight(srcImage, hVar.ptr) != GDIPLUS_OK
            ) {
                return null
            }
            val targetDims = computeTargetImageDimensions(
                srcWidth = wVar.value.toInt(),
                srcHeight = hVar.value.toInt(),
                maxWidth = options.maxWidth,
                maxHeight = options.maxHeight,
            )
            val dstW = targetDims.width
            val dstH = targetDims.height

            val clsid = findGdiPlusEncoderClsid(options.format.mimeType)
                ?: unsupportedFormatError(options.format, "Windows")

            val pixelFormat = if (options.format == ImageFormat.Jpeg) {
                PixelFormat24bppRGB
            } else {
                PixelFormat32bppARGB
            }
            val targetVar = alloc<COpaquePointerVar>()
            if (GdipCreateBitmapFromScan0(dstW, dstH, 0, pixelFormat, null, targetVar.ptr) != GDIPLUS_OK) {
                invalidImageError("GDI+ failed to allocate target bitmap")
            }
            val targetBitmap = targetVar.value ?: invalidImageError("GDI+ returned null target bitmap")
            try {
                val gfxVar = alloc<COpaquePointerVar>()
                if (GdipGetImageGraphicsContext(targetBitmap, gfxVar.ptr) != GDIPLUS_OK) {
                    invalidImageError("GDI+ failed to create graphics context")
                }
                val gfx = gfxVar.value ?: invalidImageError("GDI+ returned null graphics context")
                try {
                    if (options.format == ImageFormat.Jpeg) {
                        GdipGraphicsClear(gfx, 0xFF000000u)
                    }
                    GdipSetInterpolationMode(gfx, InterpolationModeHighQualityBicubic)
                    if (GdipDrawImageRectI(gfx, srcImage, 0, 0, dstW, dstH) != GDIPLUS_OK) {
                        invalidImageError("GDI+ failed to draw scaled image")
                    }
                } finally {
                    GdipDeleteGraphics(gfx)
                }

                val outBytes = saveGdiPlusBitmap(targetBitmap, clsid, options)
                EncodedImage(
                    bytes = outBytes,
                    mimeType = options.format.mimeType,
                    width = dstW,
                    height = dstH,
                )
            } finally {
                GdipDisposeImage(targetBitmap)
            }
        } finally {
            GdipDisposeImage(srcImage)
        }
    } finally {
        releaseIStream(inStream)
    }
}

private fun createInputIStream(bytes: ByteArray): CPointer<IStream>? = memScoped {
    val hGlobal = GlobalAlloc(GMEM_MOVEABLE.toUInt(), bytes.size.convert()) ?: return null
    val locked = GlobalLock(hGlobal)
    if (locked == null) {
        GlobalFree(hGlobal)
        return null
    }
    bytes.usePinned { pinned ->
        memcpy(locked, pinned.addressOf(0), bytes.size.convert())
    }
    GlobalUnlock(hGlobal)

    val streamVar = alloc<CPointerVar<IStream>>()
    val hr = CreateStreamOnHGlobal(hGlobal, 1, streamVar.ptr)
    if (hr < 0) {
        GlobalFree(hGlobal)
        return null
    }
    streamVar.value
}

private fun saveGdiPlusBitmap(
    bitmap: COpaquePointer,
    encoderClsid: ByteArray,
    options: ImageEncodeOptions,
): ByteArray = memScoped {
    val outStreamVar = alloc<CPointerVar<IStream>>()
    if (CreateStreamOnHGlobal(null, 1, outStreamVar.ptr) < 0) {
        invalidImageError("Failed to allocate Windows output stream")
    }
    val outStream = outStreamVar.value ?: invalidImageError("CreateStreamOnHGlobal returned null")
    try {
        val clsidStruct = alloc<CLSID>()
        encoderClsid.usePinned { pinned ->
            memcpy(clsidStruct.ptr, pinned.addressOf(0), 16u.convert())
        }
        val paramsPtr = if (options.format == ImageFormat.Jpeg) {
            val qualityVar = alloc<UIntVar>()
            qualityVar.value = options.quality.toUInt()
            val encParams = alloc<EncoderParameters>()
            encParams.Count = 1u
            val param0 = encParams.Parameter[0]
            memcpy(param0.Guid.ptr, EncoderQuality.ptr, 16u.convert())
            param0.NumberOfValues = 1u
            param0.Type = EncoderParameterValueTypeLong
            param0.Value = qualityVar.ptr
            encParams.ptr
        } else {
            null
        }
        if (GdipSaveImageToStream(bitmap, outStream, clsidStruct.ptr, paramsPtr) != GDIPLUS_OK) {
            invalidImageError("GDI+ failed to encode image as ${options.format.mimeType}")
        }
        readIStreamBytes(outStream)
    } finally {
        releaseIStream(outStream)
    }
}

private fun readIStreamBytes(stream: CPointer<IStream>): ByteArray = memScoped {
    val stat = alloc<STATSTG>()
    val statFn = stream.pointed.lpVtbl?.pointed?.Stat
        ?: invalidImageError("IStream::Stat unavailable")
    if (statFn.invoke(stream, stat.ptr, STATFLAG_NONAME) < 0) {
        invalidImageError("IStream::Stat failed")
    }
    val exactSize = stat.cbSize.QuadPart.toLong()
    if (exactSize <= 0L || exactSize > MAX_IMAGE_INPUT_BYTES.toLong()) {
        invalidImageError("Invalid Windows encoded image size: $exactSize")
    }
    val hGlobalVar = alloc<COpaquePointerVar>()
    if (GetHGlobalFromStream(stream, hGlobalVar.ptr) < 0) {
        invalidImageError("GetHGlobalFromStream failed")
    }
    val hGlobal = hGlobalVar.value ?: invalidImageError("HGLOBAL is null")
    val allocSize = GlobalSize(hGlobal).toLong()
    val toCopy = minOf(exactSize, allocSize).toInt()
    if (toCopy <= 0) invalidImageError("Windows image encoder produced empty output")
    val locked = GlobalLock(hGlobal) ?: invalidImageError("GlobalLock failed")
    try {
        locked.readBytes(toCopy)
    } finally {
        GlobalUnlock(hGlobal)
    }
}

private fun findGdiPlusEncoderClsid(mimeType: String): ByteArray? = memScoped {
    val countVar = alloc<UIntVar>()
    val sizeVar = alloc<UIntVar>()
    if (GdipGetImageEncodersSize(countVar.ptr, sizeVar.ptr) != GDIPLUS_OK) return null
    val count = countVar.value.toInt()
    val totalBytes = sizeVar.value.toInt()
    if (count <= 0 || totalBytes <= 0) return null
    val rawBuf = allocArray<ByteVar>(totalBytes)
    val codecs = rawBuf.reinterpret<ImageCodecInfo>()
    if (GdipGetImageEncoders(count.toUInt(), totalBytes.toUInt(), codecs) != GDIPLUS_OK) return null
    for (i in 0 until count) {
        val codec = codecs[i]
        val codecMime = codec.MimeType?.toKString() ?: continue
        if (codecMime.equals(mimeType, ignoreCase = true)) {
            return codec.Clsid.ptr.readBytes(16)
        }
    }
    null
}

private fun releaseIStream(stream: CPointer<IStream>) {
    stream.pointed.lpVtbl?.pointed?.Release?.invoke(stream)?.let { }
}
