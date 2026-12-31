@file:OptIn(ExperimentalWasmJsInterop::class, ExperimentalSerializationApi::class)

package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.manifest.EchoDriverArtifact
import dev.brahmkshatriya.echo.manifest.EchoDriverKind
import dev.brahmkshatriya.echo.manifest.EchoExtensionEntry
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.EchoPlayerDeckPollResult
import dev.brahmkshatriya.echo.models.asException
import dev.brahmkshatriya.echo.protocol.EchoCbor
import kotlinx.coroutines.await
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.JsString
import kotlin.js.Promise
import kotlin.js.toJsString

@Serializable
private data class WebDeckIdArg(val deckId: String)

public actual fun currentDriverPlatformKeys(): List<String> = listOf("web")

public actual fun createPlatformNativeDriverHost(
    archive: EchoPackageArchive,
    entry: EchoExtensionEntry,
    cacheBaseDir: String?,
): EchoNativeDriverHost? {
    val [platformKey, artifact] = archive.driverArtifact(currentDriverPlatformKeys()) ?: return null
    if (artifact.kind != EchoDriverKind.WebJs) return null
    val cleanMain = normalizeArchiveEntryPath(artifact.path) ?: return null
    val bytes = archive.readEntry(cleanMain) ?: return null
    return WebJsDriverHost(
        packageId = archive.manifest.packageId,
        platformKey = platformKey,
        artifact = artifact,
        moduleSource = bytes.decodeToString(),
    )
}

@JsFun("(code) => URL.createObjectURL(new Blob([code], { type: 'text/javascript' }))")
private external fun jsCreateModuleBlobUrl(code: JsString): JsString

@JsFun("(url) => URL.revokeObjectURL(url)")
private external fun jsRevokeBlobUrl(url: JsString)

@JsFun("(url) => import(/* webpackIgnore: true */ url)")
private external fun jsImportModule(url: JsString): Promise<JsAny>

@JsFun("(mod) => { if (mod && typeof mod.close === 'function') mod.close(); }")
private external fun jsCloseModule(mod: JsAny)

@JsFun("(size) => new Uint8Array(size)")
private external fun jsNewUint8Array(size: Int): JsAny

@JsFun("(arr, index, value) => { arr[index] = value; }")
private external fun jsSetUint8(arr: JsAny, index: Int, value: Int)

@JsFun("(arr) => arr.length")
private external fun jsUint8Length(arr: JsAny): Int

@JsFun("(arr, index) => arr[index]")
private external fun jsGetUint8(arr: JsAny, index: Int): Int

@JsFun(
    """() => {
    const td = new TextDecoder();
    const te = new TextEncoder();
    const fBuf = new ArrayBuffer(8);
    const fView = new DataView(fBuf);
    const fBytes = new Uint8Array(fBuf);
    const floatKeys = new Set(['maxVolume', 'volume', 'speed', 'smoothing', 'frequencyResolutionHz', 'peak']);
    const decodeF16 = (h) => {
        const s = (h & 0x8000) ? -1 : 1;
        const e = (h >> 10) & 0x1f;
        const m = h & 0x3ff;
        if (e === 0) return s * Math.pow(2, -14) * (m / 1024);
        if (e === 31) return m ? NaN : s * Infinity;
        return s * Math.pow(2, e - 15) * (1 + m / 1024);
    };
    const decode = (bytes) => {
        const dv = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
        let pos = 0;
        const readUInt = (ai) => {
            if (ai < 24) return ai;
            if (ai === 24) return bytes[pos++];
            if (ai === 25) { const v = dv.getUint16(pos, false); pos += 2; return v; }
            if (ai === 26) { const v = dv.getUint32(pos, false); pos += 4; return v; }
            if (ai === 27) {
                const hi = dv.getUint32(pos, false);
                const lo = dv.getUint32(pos + 4, false);
                pos += 8;
                return hi * 4294967296 + lo;
            }
            throw new Error('Invalid CBOR additional info: ' + ai);
        };
        const readItem = () => {
            const b = bytes[pos++];
            const major = b >> 5;
            const ai = b & 0x1f;
            if (major === 0) return readUInt(ai);
            if (major === 1) return -1 - readUInt(ai);
            if (major === 2) {
                if (ai === 31) {
                    const chunks = [];
                    let total = 0;
                    while (bytes[pos] !== 0xff) {
                        const c = readItem();
                        chunks.push(c);
                        total += c.length;
                    }
                    pos++;
                    const out = new Uint8Array(total);
                    let off = 0;
                    for (const c of chunks) { out.set(c, off); off += c.length; }
                    return out;
                }
                const len = readUInt(ai);
                const out = bytes.slice(pos, pos + len);
                pos += len;
                return out;
            }
            if (major === 3) {
                if (ai === 31) {
                    let s = '';
                    while (bytes[pos] !== 0xff) s += readItem();
                    pos++;
                    return s;
                }
                const len = readUInt(ai);
                const s = td.decode(bytes.subarray(pos, pos + len));
                pos += len;
                return s;
            }
            if (major === 4) {
                const arr = [];
                if (ai === 31) {
                    while (bytes[pos] !== 0xff) arr.push(readItem());
                    pos++;
                } else {
                    const len = readUInt(ai);
                    for (let i = 0; i < len; i++) arr.push(readItem());
                }
                return arr;
            }
            if (major === 5) {
                const obj = {};
                if (ai === 31) {
                    while (bytes[pos] !== 0xff) { const k = readItem(); obj[String(k)] = readItem(); }
                    pos++;
                } else {
                    const len = readUInt(ai);
                    for (let i = 0; i < len; i++) { const k = readItem(); obj[String(k)] = readItem(); }
                }
                return obj;
            }
            if (major === 6) { readUInt(ai); return readItem(); }
            if (ai === 20) return false;
            if (ai === 21) return true;
            if (ai === 22 || ai === 23) return null;
            if (ai === 24) { pos++; return null; }
            if (ai === 25) { const v = decodeF16(dv.getUint16(pos, false)); pos += 2; return v; }
            if (ai === 26) { const v = dv.getFloat32(pos, false); pos += 4; return v; }
            if (ai === 27) { const v = dv.getFloat64(pos, false); pos += 8; return v; }
            throw new Error('Unsupported CBOR simple value: ' + ai);
        };
        return readItem();
    };
    const encode = (value) => {
        const out = [];
        const writeHead = (major, n) => {
            const p = major << 5;
            if (n < 24) { out.push(p | n); return; }
            if (n < 0x100) { out.push(p | 24, n); return; }
            if (n < 0x10000) { out.push(p | 25, n >> 8, n & 0xff); return; }
            if (n < 0x100000000) {
                out.push(p | 26, (n >>> 24) & 0xff, (n >>> 16) & 0xff, (n >>> 8) & 0xff, n & 0xff);
                return;
            }
            const hi = Math.floor(n / 0x100000000);
            const lo = n >>> 0;
            out.push(
                p | 27,
                (hi >>> 24) & 0xff, (hi >>> 16) & 0xff, (hi >>> 8) & 0xff, hi & 0xff,
                (lo >>> 24) & 0xff, (lo >>> 16) & 0xff, (lo >>> 8) & 0xff, lo & 0xff,
            );
        };
        const writeFloat = (v) => {
            if (Math.fround(v) === v) {
                fView.setFloat32(0, v, false);
                out.push(0xfa, fBytes[0], fBytes[1], fBytes[2], fBytes[3]);
            } else {
                fView.setFloat64(0, v, false);
                out.push(0xfb, fBytes[0], fBytes[1], fBytes[2], fBytes[3], fBytes[4], fBytes[5], fBytes[6], fBytes[7]);
            }
        };
        const writeItem = (v, asFloat) => {
            if (v === null || v === undefined) { out.push(0xf6); return; }
            const t = typeof v;
            if (t === 'boolean') { out.push(v ? 0xf5 : 0xf4); return; }
            if (t === 'number') {
                if (!asFloat && Number.isInteger(v) && Number.isSafeInteger(v)) {
                    if (v >= 0) writeHead(0, v); else writeHead(1, -1 - v);
                } else {
                    writeFloat(v);
                }
                return;
            }
            if (t === 'bigint') {
                const neg = v < 0n;
                const u = neg ? -1n - v : v;
                const hi = Number((u >> 32n) & 0xffffffffn);
                const lo = Number(u & 0xffffffffn);
                out.push(
                    ((neg ? 1 : 0) << 5) | 27,
                    (hi >>> 24) & 0xff, (hi >>> 16) & 0xff, (hi >>> 8) & 0xff, hi & 0xff,
                    (lo >>> 24) & 0xff, (lo >>> 16) & 0xff, (lo >>> 8) & 0xff, lo & 0xff,
                );
                return;
            }
            if (t === 'string') {
                const encoded = te.encode(v);
                writeHead(3, encoded.length);
                for (let i = 0; i < encoded.length; i++) out.push(encoded[i]);
                return;
            }
            if (v instanceof Uint8Array) {
                writeHead(2, v.length);
                for (let i = 0; i < v.length; i++) out.push(v[i]);
                return;
            }
            if (v instanceof Float32Array) {
                writeHead(4, v.length);
                for (let i = 0; i < v.length; i++) {
                    fView.setFloat32(0, v[i], false);
                    out.push(0xfa, fBytes[0], fBytes[1], fBytes[2], fBytes[3]);
                }
                return;
            }
            if (Array.isArray(v)) {
                writeHead(4, v.length);
                for (let i = 0; i < v.length; i++) writeItem(v[i], false);
                return;
            }
            const entries = Object.entries(v).filter(([, val]) => val !== undefined);
            writeHead(5, entries.length);
            for (const [k, val] of entries) {
                writeItem(k, false);
                writeItem(val, floatKeys.has(k));
            }
        };
        writeItem(value, false);
        return new Uint8Array(out);
    };
    return { decode, encode };
}"""
)
private external fun jsCreateCborCodec(): JsAny

private val jsCborCodec: JsAny by lazy { jsCreateCborCodec() }

@JsFun(
    """(codec, mod, method, payloadBytes) => {
    const arg = payloadBytes.length === 0 ? {} : codec.decode(payloadBytes);
    return Promise.resolve(mod.call(method, arg)).then((r) => {
        if (r instanceof Uint8Array) return r;
        let val;
        if (typeof r === 'string') {
            const t = r.trim();
            if (t.length > 0 && (t[0] === '{' || t[0] === '[')) {
                try { val = JSON.parse(t); } catch (_) { val = r; }
            } else {
                val = r;
            }
        } else {
            val = r === undefined ? {} : r;
        }
        return codec.encode(val);
    });
}"""
)
private external fun jsCallModuleCbor(
    codec: JsAny,
    mod: JsAny,
    method: JsString,
    payloadBytes: JsAny,
): Promise<JsAny>

private fun ByteArray.toJsUint8Array(): JsAny {
    val arr = jsNewUint8Array(size)
    for (i in indices) {
        jsSetUint8(arr, i, this[i].toInt() and 0xFF)
    }
    return arr
}

private fun JsAny.toKotlinByteArray(): ByteArray {
    val len = jsUint8Length(this)
    val out = ByteArray(len)
    for (i in 0 until len) {
        out[i] = jsGetUint8(this, i).toByte()
    }
    return out
}

private class WebJsDriverHost(
    private val packageId: String,
    override val platformKey: String,
    override val artifact: EchoDriverArtifact,
    private val moduleSource: String,
) : EchoNativeDriverHost {
    private val loadLock = Mutex()
    private var blobUrl: JsString? = null
    private var moduleObj: JsAny? = null
    private var closed = false

    override suspend fun call(method: String, payload: ByteArray): ByteArray {
        if (closed) {
            throw EchoError.Custom("driver-closed", "Web JS driver for '$packageId' is closed").asException()
        }
        val mod = ensureLoaded()
        val replyBytes = jsCallModuleCbor(
            jsCborCodec,
            mod,
            method.toJsString(),
            payload.toJsUint8Array(),
        ).await<JsAny>()
        return replyBytes.toKotlinByteArray()
    }

    override suspend fun pollDeckStateDirect(driverDeckId: String): EchoPlayerDeckPollResult? {
        val raw = call(
            method = "__player.pollState",
            payload = EchoCbor.encodeToByteArray(WebDeckIdArg(driverDeckId)),
        )
        if (isEmptyOrNullCbor(raw)) return null
        return EchoCbor.decodeFromByteArray<EchoPlayerDeckPollResult>(raw)
    }

    override fun close() {
        closed = true
        moduleObj?.let {
            try {
                jsCloseModule(it)
            } catch (_: Throwable) {
            }
        }
        moduleObj = null
        blobUrl?.let {
            try {
                jsRevokeBlobUrl(it)
            } catch (_: Throwable) {
            }
        }
        blobUrl = null
    }

    private suspend fun ensureLoaded(): JsAny {
        moduleObj?.let { return it }
        return loadLock.withLock {
            check(!closed) { "Web JS driver for '$packageId' is closed" }
            moduleObj?.let { return@withLock it }
            val url = jsCreateModuleBlobUrl(moduleSource.toJsString())
            blobUrl = url
            val mod = jsImportModule(url).await<JsAny>()
            moduleObj = mod
            mod
        }
    }
}
