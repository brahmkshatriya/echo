@file:OptIn(ExperimentalWasmJsInterop::class)

package dev.brahmkshatriya.echo.offline.source

import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.offline.MusicRoot
import dev.brahmkshatriya.echo.offline.audio.AudioMetadataParser
import dev.brahmkshatriya.echo.offline.audio.RandomAccessSource
import dev.brahmkshatriya.echo.offline.storage.offlineNowMs
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import dev.brahmkshatriya.kmpstorage.KmpStorage
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlin.JsFun
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.JsBoolean
import kotlin.js.JsString
import kotlin.js.Promise
import kotlin.js.toBoolean

@JsFun(
    """() => {
    const DB_NAME = "echo_offline_fsaa_v1";
    const STORE = "roots";
    const fileHandles = new Map();
    const playbackBlobUrls = new Map();
    const coverBlobUrls = new Map();
    const MAX_FILE_HANDLES = 4096;
    const MAX_PLAYBACK_BLOB_URLS = 8;
    const MAX_COVER_BLOB_URLS = 64;
    const MAX_SCAN_DEPTH = 32;

    function openDb() {
        return new Promise((resolve, reject) => {
            if (typeof indexedDB === "undefined") { reject("IndexedDB unavailable"); return; }
            const req = indexedDB.open(DB_NAME, 1);
            req.onupgradeneeded = () => {
                if (!req.result.objectStoreNames.contains(STORE)) {
                    req.result.createObjectStore(STORE);
                }
            };
            req.onsuccess = () => resolve(req.result);
            req.onerror = () => reject(req.error || "IndexedDB open failed");
        });
    }

    async function getRootHandle(rootId) {
        const db = await openDb();
        try {
            return await new Promise((resolve, reject) => {
                const tx = db.transaction(STORE, "readonly");
                const req = tx.objectStore(STORE).get(rootId);
                req.onsuccess = () => resolve(req.result || null);
                req.onerror = () => reject(req.error || "get failed");
                tx.onabort = () => reject(tx.error || "get aborted");
            });
        } finally {
            try { db.close(); } catch (_) {}
        }
    }

    async function putRootHandle(rootId, handle) {
        const db = await openDb();
        try {
            return await new Promise((resolve, reject) => {
                const tx = db.transaction(STORE, "readwrite");
                tx.objectStore(STORE).put(handle, rootId);
                tx.oncomplete = () => resolve(true);
                tx.onerror = () => reject(tx.error || "put failed");
                tx.onabort = () => reject(tx.error || "put aborted");
            });
        } finally {
            try { db.close(); } catch (_) {}
        }
    }

    async function deleteRootHandle(rootId) {
        const db = await openDb();
        try {
            return await new Promise((resolve, reject) => {
                const tx = db.transaction(STORE, "readwrite");
                tx.objectStore(STORE).delete(rootId);
                tx.oncomplete = () => resolve(true);
                tx.onerror = () => reject(tx.error || "delete failed");
                tx.onabort = () => reject(tx.error || "delete aborted");
            });
        } finally {
            try { db.close(); } catch (_) {}
        }
    }

    function cacheFileHandle(key, handle) {
        if (fileHandles.has(key)) fileHandles.delete(key);
        fileHandles.set(key, handle);
        while (fileHandles.size > MAX_FILE_HANDLES) {
            const oldest = fileHandles.keys().next().value;
            if (oldest === undefined) break;
            fileHandles.delete(oldest);
        }
    }

    function revokeByPrefix(map, prefix) {
        for (const key of Array.from(map.keys())) {
            if (key.startsWith(prefix)) {
                const oldUrl = map.get(key);
                map.delete(key);
                if (oldUrl) {
                    try { URL.revokeObjectURL(oldUrl); } catch (_) {}
                }
            }
        }
    }

    async function resolveFileHandle(rootId, relativePath) {
        const cacheKey = rootId + "/" + relativePath;
        const cached = fileHandles.get(cacheKey);
        if (cached) {
            cacheFileHandle(cacheKey, cached);
            return cached;
        }
        const root = await getRootHandle(rootId);
        if (!root) return null;
        const parts = relativePath.split("/").filter(Boolean);
        if (parts.length === 0) return null;
        let dir = root;
        for (let i = 0; i < parts.length - 1; i++) {
            dir = await dir.getDirectoryHandle(parts[i]);
        }
        const fh = await dir.getFileHandle(parts[parts.length - 1]);
        cacheFileHandle(cacheKey, fh);
        return fh;
    }

    async function createCachedBlobUrl(map, maxEntries, rootId, relativePath) {
        const key = rootId + "/" + relativePath;
        const existing = map.get(key);
        if (existing) {
            map.delete(key);
            map.set(key, existing);
            return existing;
        }
        const fh = await resolveFileHandle(rootId, relativePath);
        if (!fh) return null;
        const file = await fh.getFile();
        const url = URL.createObjectURL(file);
        map.set(key, url);
        while (map.size > maxEntries) {
            const oldestKey = map.keys().next().value;
            const oldestUrl = map.get(oldestKey);
            map.delete(oldestKey);
            if (oldestUrl) {
                try { URL.revokeObjectURL(oldestUrl); } catch (_) {}
            }
        }
        return url;
    }

    function encodeBytesBase64(uint8) {
        let bin = "";
        const chunk = 0x8000;
        for (let i = 0; i < uint8.length; i += chunk) {
            bin += String.fromCharCode(...uint8.subarray(i, i + chunk));
        }
        return btoa(bin);
    }

    function hasAllowedExtension(fileName, allowedSet) {
        const dot = fileName.lastIndexOf(".");
        if (dot <= 0 || dot >= fileName.length - 1) return false;
        const ext = fileName.slice(dot + 1).toLowerCase();
        return allowedSet.has(ext);
    }

    return {
        isSupported: () => typeof window !== "undefined" && typeof window.showDirectoryPicker === "function",

        pickDirectory: async () => {
            if (typeof window === "undefined" || typeof window.showDirectoryPicker !== "function") return null;
            try {
                const handle = await window.showDirectoryPicker({ mode: "read" });
                const id = "fsaa_" + Date.now().toString(36) + "_" + Math.random().toString(36).slice(2, 10);
                await putRootHandle(id, handle);
                return JSON.stringify({ id, label: handle.name || "Music Folder" });
            } catch (e) {
                if (e && e.name === "AbortError") return null;
                throw e;
            }
        },

        hasReadAccess: async (rootId) => {
            try {
                const handle = await getRootHandle(rootId);
                if (!handle) return false;
                if (typeof handle.queryPermission === "function") {
                    const status = await handle.queryPermission({ mode: "read" });
                    return status === "granted";
                }
                return true;
            } catch (_) {
                return false;
            }
        },

        requestReadAccess: async (rootId) => {
            try {
                const handle = await getRootHandle(rootId);
                if (!handle) return false;
                if (typeof handle.requestPermission === "function") {
                    const status = await handle.requestPermission({ mode: "read" });
                    return status === "granted";
                }
                return true;
            } catch (_) {
                return false;
            }
        },

        releaseRoot: async (rootId) => {
            const prefix = rootId + "/";
            for (const key of Array.from(fileHandles.keys())) {
                if (key.startsWith(prefix)) fileHandles.delete(key);
            }
            revokeByPrefix(playbackBlobUrls, prefix);
            revokeByPrefix(coverBlobUrls, prefix);
            await deleteRootHandle(rootId);
            return true;
        },

        scanRoot: async (rootId, ignoreNomedia, allowedExtsCsv) => {
            const root = await getRootHandle(rootId);
            if (!root) return "[]";
            const allowedSet = new Set(allowedExtsCsv.split(",").filter(Boolean));
            const out = [];
            const queue = [[root, "", 0]];
            while (queue.length > 0) {
                const [dirHandle, relDir, depth] = queue.shift();
                const dirEntries = [];
                let hasNomedia = false;
                for await (const entry of dirHandle.values()) {
                    if (ignoreNomedia && entry.kind === "file" && entry.name.toLowerCase() === ".nomedia") {
                        hasNomedia = true;
                        break;
                    }
                    dirEntries.push(entry);
                }
                if (hasNomedia) continue;
                for (const entry of dirEntries) {
                    if (!entry.name || entry.name.startsWith(".")) continue;
                    const childRel = relDir ? (relDir + "/" + entry.name) : entry.name;
                    if (entry.kind === "directory") {
                        if (depth < MAX_SCAN_DEPTH) {
                            queue.push([entry, childRel, depth + 1]);
                        }
                    } else if (entry.kind === "file" && hasAllowedExtension(entry.name, allowedSet)) {
                        cacheFileHandle(rootId + "/" + childRel, entry);
                        try {
                            const file = await entry.getFile();
                            out.push({
                                relativePath: childRel,
                                fileName: entry.name,
                                parentDir: relDir,
                                sizeBytes: file.size || 0,
                                mtimeMs: file.lastModified || 0,
                                mimeType: file.type || null
                            });
                        } catch (_) {}
                    }
                }
            }
            return JSON.stringify(out);
        },

        getFileSize: async (rootId, relativePath) => {
            try {
                const fh = await resolveFileHandle(rootId, relativePath);
                if (!fh) return "-1";
                const file = await fh.getFile();
                return String(file.size || 0);
            } catch (_) {
                return "-1";
            }
        },

        readRangeBase64: async (rootId, relativePath, offsetStr, length) => {
            try {
                const fh = await resolveFileHandle(rootId, relativePath);
                if (!fh) return "";
                const file = await fh.getFile();
                const start = Number(offsetStr);
                if (start < 0 || start >= file.size) return "";
                const end = Math.min(file.size, start + length);
                const slice = file.slice(start, end);
                const buf = new Uint8Array(await slice.arrayBuffer());
                return encodeBytesBase64(buf);
            } catch (_) {
                return "";
            }
        },

        readTextFile: async (rootId, relativePath, maxBytes) => {
            try {
                const fh = await resolveFileHandle(rootId, relativePath);
                if (!fh) return null;
                const file = await fh.getFile();
                const slice = file.slice(0, Math.min(file.size, maxBytes));
                return await slice.text();
            } catch (_) {
                return null;
            }
        },

        createPlaybackBlobUrl: (rootId, relativePath) =>
            createCachedBlobUrl(playbackBlobUrls, MAX_PLAYBACK_BLOB_URLS, rootId, relativePath),

        createCoverBlobUrl: (rootId, relativePath) =>
            createCachedBlobUrl(coverBlobUrls, MAX_COVER_BLOB_URLS, rootId, relativePath),

        startObserving: (rootIdsJson, onChange) => {
            if (typeof FileSystemObserver !== "function") {
                return () => {};
            }
            let stopped = false;
            const observers = [];
            let rootIds = [];
            try { rootIds = JSON.parse(rootIdsJson); } catch (_) { rootIds = []; }
            (async () => {
                for (const rootId of rootIds) {
                    if (stopped) break;
                    try {
                        const handle = await getRootHandle(rootId);
                        if (!handle || stopped) continue;
                        if (typeof handle.queryPermission === "function") {
                            const perm = await handle.queryPermission({ mode: "read" });
                            if (perm !== "granted") continue;
                        }
                        const observer = new FileSystemObserver((records) => {
                            if (stopped || !records || records.length === 0) return;
                            const prefix = rootId + "/";
                            for (const key of Array.from(fileHandles.keys())) {
                                if (key.startsWith(prefix)) fileHandles.delete(key);
                            }
                            // Only refresh cover blob URLs; preserve active playback blob URLs so
                            // unrelated folder changes never cut off currently playing audio.
                            revokeByPrefix(coverBlobUrls, prefix);
                            onChange(rootId);
                        });
                        await observer.observe(handle, { recursive: true });
                        if (stopped) {
                            try { observer.disconnect(); } catch (_) {}
                            break;
                        }
                        observers.push(observer);
                    } catch (_) {}
                }
            })();
            return () => {
                stopped = true;
                while (observers.length > 0) {
                    const obs = observers.pop();
                    try { obs.disconnect(); } catch (_) {}
                }
            };
        }
    };
}"""
)
private external fun createWebFsaaHelper(): JsAny

private val webFsaa: JsAny by lazy { createWebFsaaHelper() }

private val WEB_RELEVANT_EXTENSIONS_CSV: String by lazy {
    (AudioMetadataParser.SupportedAudioExtensions + CoverFileScorer.imageExtensions + "lrc")
        .joinToString(",")
}

@JsFun("(h) => h.isSupported()")
private external fun jsFsaaSupported(h: JsAny): Boolean

@JsFun("(h) => h.pickDirectory()")
private external fun jsFsaaPickDirectory(h: JsAny): Promise<JsString?>

@JsFun("(h, id) => h.hasReadAccess(id)")
private external fun jsFsaaHasAccess(h: JsAny, id: String): Promise<JsBoolean>

@JsFun("(h, id) => h.requestReadAccess(id)")
private external fun jsFsaaRequestAccess(h: JsAny, id: String): Promise<JsBoolean>

@JsFun("(h, id) => h.releaseRoot(id)")
private external fun jsFsaaReleaseRoot(h: JsAny, id: String): Promise<JsBoolean>

@JsFun("(h, id, ignoreNomedia, allowedExtsCsv) => h.scanRoot(id, ignoreNomedia, allowedExtsCsv)")
private external fun jsFsaaScanRoot(
    h: JsAny,
    id: String,
    ignoreNomedia: Boolean,
    allowedExtsCsv: String,
): Promise<JsString>

@JsFun("(h, id, rel) => h.getFileSize(id, rel)")
private external fun jsFsaaFileSize(h: JsAny, id: String, rel: String): Promise<JsString>

@JsFun("(h, id, rel, offset, len) => h.readRangeBase64(id, rel, offset, len)")
private external fun jsFsaaReadRange(h: JsAny, id: String, rel: String, offset: String, len: Int): Promise<JsString>

@JsFun("(h, id, rel, maxBytes) => h.readTextFile(id, rel, maxBytes)")
private external fun jsFsaaReadText(h: JsAny, id: String, rel: String, maxBytes: Int): Promise<JsString?>

@JsFun("(h, id, rel) => h.createPlaybackBlobUrl(id, rel)")
private external fun jsFsaaCreatePlaybackBlobUrl(h: JsAny, id: String, rel: String): Promise<JsString?>

@JsFun("(h, id, rel) => h.createCoverBlobUrl(id, rel)")
private external fun jsFsaaCreateCoverBlobUrl(h: JsAny, id: String, rel: String): Promise<JsString?>

@JsFun("(h, rootIdsJson, onChange) => h.startObserving(rootIdsJson, onChange)")
private external fun jsFsaaStartObserving(
    h: JsAny,
    rootIdsJson: String,
    onChange: (String) -> Unit,
): () -> Unit

private suspend fun <T : JsAny?> Promise<T>.awaitJs(): T = suspendCancellableCoroutine { cont ->
    val ignored = then(
        onFulfilled = { value ->
            if (cont.isActive) cont.resume(value)
            null
        },
        onRejected = { err ->
            if (cont.isActive) cont.resumeWithException(IllegalStateException(err.toString()))
            null
        },
    )
    @Suppress("UNUSED_EXPRESSION")
    ignored
}

@Serializable
private data class WebPickedRootDto(
    val id: String,
    val label: String,
)

@Serializable
private data class WebScannedFileDto(
    val relativePath: String,
    val fileName: String,
    val parentDir: String,
    val sizeBytes: Long,
    val mtimeMs: Long,
    val mimeType: String? = null,
)

private val WebFsaaJson = Json { ignoreUnknownKeys = true }

/**
 * Web File System Access API (`showDirectoryPicker` + IndexedDB handle persistence) music source.
 */
class WebFsaaLocalMusicSource : LocalMusicSource {
    override val supportsFolderPicker: Boolean
        get() = runCatchingNonCancellation { jsFsaaSupported(webFsaa) }.getOrDefault(false)

    override val isWebFileSystemAccess: Boolean = true

    override val unsupportedBrowserMessage: String?
        get() = if (supportsFolderPicker) {
            null
        } else {
            "Your browser does not support the File System Access API. Use a Chromium-based browser or the native Echo app to scan local music folders."
        }

    override suspend fun pickFolder(): MusicRoot? {
        if (!supportsFolderPicker) return null
        val raw = jsFsaaPickDirectory(webFsaa).awaitJs()?.toString() ?: return null
        val dto = runCatchingNonCancellation {
            WebFsaaJson.decodeFromString(WebPickedRootDto.serializer(), raw)
        }.getOrNull() ?: return null
        return MusicRoot(
            id = dto.id,
            label = dto.label,
            uri = "web-fsaa://${dto.id}",
            addedAtMs = offlineNowMs(),
        )
    }

    override suspend fun hasReadAccess(root: MusicRoot): Boolean =
        runCatchingNonCancellation { jsFsaaHasAccess(webFsaa, root.id).awaitJs().toBoolean() }.getOrDefault(false)

    override suspend fun requestReadAccess(root: MusicRoot): Boolean =
        runCatchingNonCancellation { jsFsaaRequestAccess(webFsaa, root.id).awaitJs().toBoolean() }.getOrDefault(false)

    override suspend fun releaseRoot(root: MusicRoot) {
        runCatchingNonCancellation { jsFsaaReleaseRoot(webFsaa, root.id).awaitJs() }
    }

    override fun observeRoots(roots: List<MusicRoot>): Flow<String?> {
        if (roots.isEmpty()) return emptyFlow()
        val idsJson = WebFsaaJson.encodeToString(ListSerializer(String.serializer()), roots.map { it.id })
        return callbackFlow {
            val stop = runCatchingNonCancellation {
                jsFsaaStartObserving(webFsaa, idsJson) { changedRootId ->
                    trySend(changedRootId)
                }
            }.getOrNull()
            if (stop == null) {
                close()
                return@callbackFlow
            }
            awaitClose {
                runCatchingNonCancellation { stop() }
            }
        }
    }

    override suspend fun scanRoot(
        root: MusicRoot,
        ignoreNomedia: Boolean,
        onDiscovered: (Int) -> Unit,
    ): ScannedFolderListing {
        val raw = jsFsaaScanRoot(webFsaa, root.id, ignoreNomedia, WEB_RELEVANT_EXTENSIONS_CSV).awaitJs().toString()
        val entries = runCatchingNonCancellation {
            WebFsaaJson.decodeFromString(ListSerializer(WebScannedFileDto.serializer()), raw)
        }.getOrDefault(emptyList())

        val listing = ScannedListingBuilder()
        for (dto in entries) {
            val rel = normalizeRelativePath(dto.relativePath)
            val ext = dto.fileName.substringAfterLast('.', "").lowercase()
            val entry = ScannedFileEntry(
                rootId = root.id,
                relativePath = rel,
                fileName = dto.fileName,
                parentRelativeDir = normalizeRelativePath(dto.parentDir),
                playUri = "web-fsaa://${root.id}/$rel",
                sizeBytes = dto.sizeBytes,
                mtimeMs = dto.mtimeMs,
                mimeType = dto.mimeType?.takeIf { it.startsWith("audio/") }
                    ?: AudioMetadataParser.mimeTypeForExtension(ext),
            )
            listing.add(entry)
        }
        onDiscovered(listing.audioCount)
        return listing.build()
    }

    override suspend fun openRandomAccess(entry: ScannedFileEntry): RandomAccessSource =
        WebFsaaRandomAccessSource(entry.rootId, entry.relativePath, entry.sizeBytes)

    override suspend fun openRandomAccessByPath(
        rootId: String,
        relativePath: String,
        storedPlayUri: String,
    ): RandomAccessSource? {
        val size = jsFsaaFileSize(webFsaa, rootId, relativePath).awaitJs().toString().toLongOrNull() ?: -1L
        if (size <= 0L) return null
        return WebFsaaRandomAccessSource(rootId, relativePath, size)
    }

    override suspend fun readTextFile(
        rootId: String,
        relativePath: String,
        storedUri: String,
        maxBytes: Int,
    ): String? = jsFsaaReadText(webFsaa, rootId, relativePath, maxBytes).awaitJs()?.toString()

    override suspend fun resolvePlaybackUri(
        rootId: String,
        relativePath: String,
        storedPlayUri: String,
    ): String = jsFsaaCreatePlaybackBlobUrl(webFsaa, rootId, relativePath).awaitJs()?.toString()
        ?: error("Folder access expired. Reconnect your local music folder to play this track.")

    override suspend fun resolveFolderCoverSource(
        rootId: String,
        folderCoverUri: String,
    ): ImageSource? {
        val prefix = "web-fsaa://$rootId/"
        if (!folderCoverUri.startsWith(prefix)) return null
        val rel = folderCoverUri.removePrefix(prefix)
        val blobUrl = runCatchingNonCancellation {
            jsFsaaCreateCoverBlobUrl(webFsaa, rootId, rel).awaitJs()?.toString()
        }.getOrNull() ?: return null
        return ImageSource.Uri(blobUrl)
    }
}

private class WebFsaaRandomAccessSource(
    private val rootId: String,
    private val relativePath: String,
    override val size: Long,
) : RandomAccessSource {
    @OptIn(ExperimentalEncodingApi::class)
    override suspend fun readAt(offset: Long, length: Int): ByteArray {
        if (offset < 0L || length <= 0 || (size > 0L && offset >= size)) return ByteArray(0)
        val b64 = jsFsaaReadRange(webFsaa, rootId, relativePath, offset.toString(), length).awaitJs().toString()
        if (b64.isEmpty()) return ByteArray(0)
        return runCatchingNonCancellation { Base64.decode(b64) }.getOrDefault(ByteArray(0))
    }
}

actual fun createPlatformLocalMusicSource(storage: KmpStorage): LocalMusicSource =
    WebFsaaLocalMusicSource()
