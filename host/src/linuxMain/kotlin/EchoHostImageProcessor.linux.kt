@file:OptIn(ExperimentalForeignApi::class, UnsafeNumber::class)

package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.dsl.EchoImageProcessor
import dev.brahmkshatriya.echo.models.EncodedImage
import dev.brahmkshatriya.echo.models.ImageEncodeOptions
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.UnsafeNumber
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.invoke
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import platform.posix.RTLD_LAZY
import platform.posix.dlclose
import platform.posix.dlopen
import platform.posix.dlsym
import platform.posix.size_t

public actual fun createPlatformImageProcessor(): EchoImageProcessor = LinuxEchoImageProcessor

private object LinuxEchoImageProcessor : EchoImageProcessor {
    override suspend fun reencode(
        bytes: ByteArray,
        options: ImageEncodeOptions,
    ): EncodedImage = withContext(Dispatchers.Default) {
        reencodeWithPureKotlin(
            bytes = bytes,
            options = options,
            platformLabel = "Linux",
            extraDecoder = ::tryDecodeLinuxWebp,
        )
    }
}

private typealias WebPGetInfoFn = CFunction<
    (CPointer<UByteVar>?, size_t, CPointer<IntVar>?, CPointer<IntVar>?) -> Int
    >
private typealias WebPDecodeRgbaFn = CFunction<
    (CPointer<UByteVar>?, size_t, CPointer<IntVar>?, CPointer<IntVar>?) -> CPointer<UByteVar>?
    >
private typealias WebPFreeFn = CFunction<(CPointer<UByteVar>?) -> Unit>

private class LinuxWebpSymbols(
    val getInfo: CPointer<WebPGetInfoFn>,
    val decodeRgba: CPointer<WebPDecodeRgbaFn>,
    val freePtr: CPointer<WebPFreeFn>,
)

private val linuxWebpSymbols: LinuxWebpSymbols? by lazy { loadLinuxWebpSymbols() }

private fun loadLinuxWebpSymbols(): LinuxWebpSymbols? {
    val candidates = arrayOf("libwebp.so.7", "libwebp.so.6", "libwebp.so")
    for (name in candidates) {
        val handle = dlopen(name, RTLD_LAZY) ?: continue
        val getInfo = dlsym(handle, "WebPGetInfo")
        val decodeRgba = dlsym(handle, "WebPDecodeRGBA")
        val freeFn = dlsym(handle, "WebPFree")
        if (getInfo != null && decodeRgba != null && freeFn != null) {
            return LinuxWebpSymbols(
                getInfo = getInfo.reinterpret(),
                decodeRgba = decodeRgba.reinterpret(),
                freePtr = freeFn.reinterpret(),
            )
        }
        dlclose(handle)
    }
    return null
}

private fun isWebpSignature(bytes: ByteArray): Boolean =
    bytes.size >= 12 &&
        bytes[0] == 'R'.code.toByte() &&
        bytes[1] == 'I'.code.toByte() &&
        bytes[2] == 'F'.code.toByte() &&
        bytes[3] == 'F'.code.toByte() &&
        bytes[8] == 'W'.code.toByte() &&
        bytes[9] == 'E'.code.toByte() &&
        bytes[10] == 'B'.code.toByte() &&
        bytes[11] == 'P'.code.toByte()

private fun tryDecodeLinuxWebp(bytes: ByteArray): RgbaImage? {
    if (!isWebpSignature(bytes)) return null
    val syms = linuxWebpSymbols ?: return null
    return memScoped {
        val wVar = alloc<IntVar>()
        val hVar = alloc<IntVar>()
        bytes.usePinned { pinned ->
            val srcPtr = pinned.addressOf(0).reinterpret<UByteVar>()
            val srcLen: size_t = bytes.size.convert()
            if (syms.getInfo.invoke(srcPtr, srcLen, wVar.ptr, hVar.ptr) == 0) {
                return null
            }
            validateImageDimensions(wVar.value, hVar.value)
            val decodedPtr = syms.decodeRgba.invoke(srcPtr, srcLen, wVar.ptr, hVar.ptr)
                ?: return null
            try {
                val width = wVar.value
                val height = hVar.value
                validateImageDimensions(width, height)
                val rgba = decodedPtr.readBytes(width * height * 4)
                RgbaImage(width, height, rgba)
            } finally {
                syms.freePtr.invoke(decodedPtr)
            }
        }
    }
}
