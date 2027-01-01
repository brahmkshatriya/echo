@file:OptIn(ExperimentalForeignApi::class, UnsafeNumber::class)

package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.dsl.EchoImageProcessor
import dev.brahmkshatriya.echo.models.EncodedImage
import dev.brahmkshatriya.echo.models.ImageEncodeOptions
import dev.brahmkshatriya.echo.models.ImageFormat
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.DoubleVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.UnsafeNumber
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import platform.CoreFoundation.CFDataCreate
import platform.CoreFoundation.CFDataCreateMutable
import platform.CoreFoundation.CFDataGetBytePtr
import platform.CoreFoundation.CFDataGetLength
import platform.CoreFoundation.CFDictionaryCreate
import platform.CoreFoundation.CFDictionaryGetValue
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFNumberCreate
import platform.CoreFoundation.CFNumberGetValue
import platform.CoreFoundation.CFNumberRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringCreateWithCString
import platform.CoreFoundation.CFStringRef
import platform.CoreFoundation.kCFNumberDoubleType
import platform.CoreFoundation.kCFNumberSInt32Type
import platform.CoreFoundation.kCFStringEncodingUTF8
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.CoreGraphics.CGBitmapContextCreate
import platform.CoreGraphics.CGBitmapContextCreateImage
import platform.CoreGraphics.CGColorSpaceCreateDeviceRGB
import platform.CoreGraphics.CGColorSpaceRelease
import platform.CoreGraphics.CGContextDrawImage
import platform.CoreGraphics.CGContextFillRect
import platform.CoreGraphics.CGContextRelease
import platform.CoreGraphics.CGContextSetInterpolationQuality
import platform.CoreGraphics.CGContextSetRGBFillColor
import platform.CoreGraphics.CGImageAlphaInfo
import platform.CoreGraphics.CGImageGetHeight
import platform.CoreGraphics.CGImageGetWidth
import platform.CoreGraphics.CGImageRef
import platform.CoreGraphics.CGImageRelease
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.kCGInterpolationHigh
import platform.ImageIO.CGImageDestinationAddImage
import platform.ImageIO.CGImageDestinationCreateWithData
import platform.ImageIO.CGImageDestinationFinalize
import platform.ImageIO.CGImageSourceCopyPropertiesAtIndex
import platform.ImageIO.CGImageSourceCreateImageAtIndex
import platform.ImageIO.CGImageSourceCreateWithData
import platform.ImageIO.kCGImageDestinationLossyCompressionQuality
import platform.ImageIO.kCGImagePropertyPixelHeight
import platform.ImageIO.kCGImagePropertyPixelWidth

public actual fun createPlatformImageProcessor(): EchoImageProcessor = AppleEchoImageProcessor

private object AppleEchoImageProcessor : EchoImageProcessor {
    override suspend fun reencode(
        bytes: ByteArray,
        options: ImageEncodeOptions,
    ): EncodedImage = withContext(Dispatchers.Default) {
        validateImageInput(bytes)
        reencodeAppleImage(bytes, options)
    }
}

private fun reencodeAppleImage(bytes: ByteArray, options: ImageEncodeOptions): EncodedImage {
    val cfInput = bytes.usePinned { pinned ->
        CFDataCreate(
            allocator = null,
            bytes = pinned.addressOf(0).reinterpret<UByteVar>(),
            length = bytes.size.convert(),
        )
    } ?: invalidImageError("Failed to allocate CFData for image input")

    val source = try {
        CGImageSourceCreateWithData(cfInput, null)
            ?: invalidImageError("Unsupported or corrupt image data")
    } finally {
        CFRelease(cfInput)
    }

    val decoded: CGImageRef = try {
        val props = CGImageSourceCopyPropertiesAtIndex(source, 0uL, null)
        if (props != null) {
            try {
                val propW = readCfDictInt(props, kCGImagePropertyPixelWidth)
                val propH = readCfDictInt(props, kCGImagePropertyPixelHeight)
                if (propW != null && propH != null) {
                    validateImageDimensions(propW, propH)
                }
            } finally {
                CFRelease(props)
            }
        }
        CGImageSourceCreateImageAtIndex(source, 0uL, null)
            ?: invalidImageError("Failed to decode image data")
    } finally {
        CFRelease(source)
    }

    val rendered: CGImageRef
    val dstW: Int
    val dstH: Int
    try {
        val srcW = CGImageGetWidth(decoded).toInt()
        val srcH = CGImageGetHeight(decoded).toInt()
        val targetDims = computeTargetImageDimensions(srcW, srcH, options.maxWidth, options.maxHeight)
        dstW = targetDims.width
        dstH = targetDims.height
        rendered = renderScaledCgImage(
            source = decoded,
            dstW = dstW,
            dstH = dstH,
            opaqueBlack = options.format == ImageFormat.Jpeg,
        )
    } finally {
        CGImageRelease(decoded)
    }

    try {
        val outBytes = encodeCgImage(rendered, options)
        return EncodedImage(
            bytes = outBytes,
            mimeType = options.format.mimeType,
            width = dstW,
            height = dstH,
        )
    } finally {
        CGImageRelease(rendered)
    }
}

private fun readCfDictInt(dict: CFDictionaryRef, key: CFStringRef?): Int? {
    if (key == null) return null
    val rawVal = CFDictionaryGetValue(dict, key) ?: return null
    return memScoped {
        val out = alloc<IntVar>()
        val numRef: CFNumberRef = rawVal.reinterpret()
        if (CFNumberGetValue(numRef, kCFNumberSInt32Type, out.ptr)) out.value else null
    }
}

private fun renderScaledCgImage(
    source: CGImageRef,
    dstW: Int,
    dstH: Int,
    opaqueBlack: Boolean,
): CGImageRef {
    val colorSpace = CGColorSpaceCreateDeviceRGB()
        ?: invalidImageError("Failed to allocate Apple RGB color space")
    try {
        val alphaInfo = if (opaqueBlack) {
            CGImageAlphaInfo.kCGImageAlphaNoneSkipLast.value
        } else {
            CGImageAlphaInfo.kCGImageAlphaPremultipliedLast.value
        }
        val ctx = CGBitmapContextCreate(
            data = null,
            width = dstW.convert(),
            height = dstH.convert(),
            bitsPerComponent = 8uL,
            bytesPerRow = 0uL,
            space = colorSpace,
            bitmapInfo = alphaInfo,
        ) ?: invalidImageError("Failed to allocate Apple bitmap context")
        try {
            val rect = CGRectMake(0.0, 0.0, dstW.toDouble(), dstH.toDouble())
            if (opaqueBlack) {
                CGContextSetRGBFillColor(ctx, 0.0, 0.0, 0.0, 1.0)
                CGContextFillRect(ctx, rect)
            }
            CGContextSetInterpolationQuality(ctx, kCGInterpolationHigh)
            CGContextDrawImage(ctx, rect, source)
            return CGBitmapContextCreateImage(ctx)
                ?: invalidImageError("Failed to create scaled CGImage")
        } finally {
            CGContextRelease(ctx)
        }
    } finally {
        CGColorSpaceRelease(colorSpace)
    }
}

private fun encodeCgImage(image: CGImageRef, options: ImageEncodeOptions): ByteArray {
    val utiStr = when (options.format) {
        ImageFormat.Jpeg -> "public.jpeg"
        ImageFormat.Png -> "public.png"
        ImageFormat.Webp -> "org.webmproject.webp"
    }
    val uti = CFStringCreateWithCString(null, utiStr, kCFStringEncodingUTF8)
        ?: invalidImageError("Failed to allocate Apple UTI string")
    val outData = CFDataCreateMutable(null, 0L)
        ?: run {
            CFRelease(uti)
            invalidImageError("Failed to allocate Apple CFMutableData")
        }
    try {
        val dest = CGImageDestinationCreateWithData(outData, uti, 1uL, null)
            ?: unsupportedFormatError(options.format, "Apple")
        try {
            val props = if (options.format != ImageFormat.Png) {
                createQualityDictionary(options.quality / 100.0)
            } else {
                null
            }
            try {
                CGImageDestinationAddImage(dest, image, props)
                if (!CGImageDestinationFinalize(dest)) {
                    invalidImageError("Failed to finalize Apple image encoding (${options.format.mimeType})")
                }
            } finally {
                if (props != null) CFRelease(props)
            }
        } finally {
            CFRelease(dest)
        }
        val length = CFDataGetLength(outData).toInt()
        val ptr = CFDataGetBytePtr(outData)
        if (length <= 0 || ptr == null) {
            invalidImageError("Apple image encoder produced empty output")
        }
        return ptr.readBytes(length)
    } finally {
        CFRelease(outData)
        CFRelease(uti)
    }
}

private fun createQualityDictionary(quality: Double): CFDictionaryRef? {
    val qualityKey = kCGImageDestinationLossyCompressionQuality ?: return null
    return memScoped {
        val qVar = alloc<DoubleVar>()
        qVar.value = quality.coerceIn(0.01, 1.0)
        val cfNum = CFNumberCreate(null, kCFNumberDoubleType, qVar.ptr) ?: return null
        try {
            val keys = allocArray<COpaquePointerVar>(1)
            val values = allocArray<COpaquePointerVar>(1)
            keys[0] = qualityKey
            values[0] = cfNum
            CFDictionaryCreate(
                allocator = null,
                keys = keys,
                values = values,
                numValues = 1L,
                keyCallBacks = kCFTypeDictionaryKeyCallBacks.ptr,
                valueCallBacks = kCFTypeDictionaryValueCallBacks.ptr,
            )
        } finally {
            CFRelease(cfNum)
        }
    }
}
