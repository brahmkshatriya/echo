@file:OptIn(ExperimentalWasmJsInterop::class)

package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.dsl.EchoFiles
import dev.brahmkshatriya.echo.dsl.EchoStorage
import dev.brahmkshatriya.echo.manifest.validateSafeExtensionIdentifier
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.EchoFileEntry
import dev.brahmkshatriya.echo.models.EchoFileRoot
import dev.brahmkshatriya.echo.models.EchoFileScanChunk
import dev.brahmkshatriya.echo.models.EchoFileSliceResult
import dev.brahmkshatriya.echo.models.EchoFilesCapabilities
import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.models.asException
import kotlin.JsFun
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.io.encoding.Base64
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.JsBoolean
import kotlin.js.JsString
import kotlin.js.Promise
import kotlin.js.toBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val WebHostFilesJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

public actual fun createPlatformHostFiles(
    packageId: String,
    extensionId: String,
    storage: EchoStorage,
    folderPicker: EchoFolderPicker?,
    folderPickerProvider: (() -> EchoFolderPicker?)?,
): EchoFiles = WasmJsEchoHostFiles(
    safePkg = validateSafeExtensionIdentifier(packageId, "packageId"),
    safeExt = validateSafeExtensionIdentifier(extensionId, "extensionId"),
    storage = storage,
)

@Serializable
private data class WebPickedRootDto(
    val id: String,
    val label: String,
    val uri: String,
)

@Serializable
private data class WebDirFileDto(
    val name: String,
    val size: Long = 0L,
    val mtime: Long = 0L,
    val mime: String? = null,
    val kind: String = "",
)

@Serializable
private data class WebDirListReplyDto(
    val error: String? = null,
    val nomedia: Boolean = false,
    val dirs: List<String> = emptyList(),
    val files: List<WebDirFileDto> = emptyList(),
)

private data class PendingWebScanDir(
    val relDir: String,
    val depth: Int,
)

private class WebScanSession(
    val sessionId: String,
    val rootId: String,
    val rootLabel: String,
    val audioExtsJson: String,
    val coverNamesJson: String,
    val lyricExtsJson: String,
    val ignoreNomedia: Boolean,
    var rootError: String? = null,
    var done: Boolean = false,
) {
    val lock = Mutex()
    val pendingDirs = ArrayDeque<PendingWebScanDir>()
    var currentDirRel: String = ""
    var currentFiles: List<WebDirFileDto> = emptyList()
    var currentIndex: Int = 0
    var discoveredCount: Int = 0
}

@JsFun("(code) => (0, eval)(code)")
private external fun jsEvalWebHostFilesFactory(code: String): JsAny

private val webHostFilesFactory: JsAny by lazy { jsEvalWebHostFilesFactory(WEB_HOST_FILES_JS_HELPER) }

@JsFun("(factory, ns) => factory.createBridge(ns)")
private external fun jsCreateWebHostFilesBridge(factory: JsAny, ns: String): JsAny

@JsFun("(h) => h.isFsaaSupported()")
private external fun jsIsFsaaSupported(h: JsAny): Boolean

@JsFun("(h) => h.isObserverSupported()")
private external fun jsIsObserverSupported(h: JsAny): Boolean

@JsFun("(h) => h.pickFolder()")
private external fun jsPickFolder(h: JsAny): Promise<JsString?>

@JsFun("(h, rootId) => h.hasReadAccess(rootId)")
private external fun jsHasReadAccess(h: JsAny, rootId: String): Promise<JsBoolean>

@JsFun("(h, rootId) => h.releaseRoot(rootId)")
private external fun jsReleaseRoot(h: JsAny, rootId: String): Promise<JsAny?>

@JsFun("(h, rootId, relDir, audioJson, coverJson, lyricJson, ignoreNomedia) => h.listDirEntries(rootId, relDir, audioJson, coverJson, lyricJson, ignoreNomedia)")
private external fun jsListDirEntries(
    h: JsAny,
    rootId: String,
    relDir: String,
    audioJson: String,
    coverJson: String,
    lyricJson: String,
    ignoreNomedia: Boolean,
): Promise<JsString>

@JsFun("(h, rootId, relPath, offset, length) => h.readFileSliceBase64(rootId, relPath, offset, length)")
private external fun jsReadFileSliceBase64(
    h: JsAny,
    rootId: String,
    relPath: String,
    offset: Double,
    length: Int,
): Promise<JsString?>

@JsFun("(h, rootId, relPath) => h.resolveFolderCoverBlobUrl(rootId, relPath)")
private external fun jsResolveFolderCoverBlobUrl(
    h: JsAny,
    rootId: String,
    relPath: String,
): Promise<JsString?>

@JsFun("(h, rootIdsJson) => h.setWatchedRoots(rootIdsJson)")
private external fun jsSetWatchedRoots(h: JsAny, rootIdsJson: String): Promise<JsAny?>

@JsFun("(h) => h.pollWatchChanges()")
private external fun jsPollWatchChanges(h: JsAny): Boolean

@JsFun("(h) => h.close()")
private external fun jsCloseWebHostFiles(h: JsAny)

private suspend fun <T : JsAny?> Promise<T>.awaitJs(
    errorFallback: String = "JavaScript promise rejected",
): T = suspendCancellableCoroutine { cont ->
    val ignored = then(
        onFulfilled = { value ->
            if (cont.isActive) cont.resume(value)
            null
        },
        onRejected = { err ->
            if (cont.isActive) {
                val message = err.toString().ifBlank { errorFallback }
                cont.resumeWithException(IllegalStateException(message))
            }
            null
        },
    )
    @Suppress("UNUSED_EXPRESSION")
    ignored
}

private class WasmJsEchoHostFiles(
    safePkg: String,
    safeExt: String,
    private val storage: EchoStorage,
) : EchoFiles, AutoCloseable {
    private val bridge: JsAny = jsCreateWebHostFilesBridge(webHostFilesFactory, "$safePkg/$safeExt")
    private var closed = false

    private val rootsLock = Mutex()
    private val grantedRoots = linkedSetOf<String>()

    private val sessionsLock = Mutex()
    private var nextSessionId = 1L
    private val sessions = linkedMapOf<String, WebScanSession>()

    override suspend fun capabilities(): EchoFilesCapabilities {
        val supported = jsIsFsaaSupported(bridge)
        return EchoFilesCapabilities(
            available = supported,
            supportsDirectPaths = false,
            supportsFolderPicker = supported,
            supportsWatching = supported && jsIsObserverSupported(bridge),
        )
    }

    override suspend fun pickFolder(title: String?, initialPath: String?): EchoFileRoot? {
        if (!jsIsFsaaSupported(bridge)) return null
        val rawJson = jsPickFolder(bridge).awaitJs("Directory picker failed")?.toString()
            ?: return null
        val dto = WebHostFilesJson.decodeFromString<WebPickedRootDto>(rawJson)
        rootsLock.withLock {
            grantedRoots += dto.id
        }
        return EchoFileRoot(
            id = dto.id,
            label = dto.label,
            uri = dto.uri,
        )
    }

    override suspend fun suggestedMusicFolders(): List<EchoFileRoot> = emptyList()

    override suspend fun addFolderPath(path: String): EchoFileRoot? = null

    override suspend fun hasReadAccess(root: EchoFileRoot): Boolean {
        val ok = try {
            jsHasReadAccess(bridge, root.id).awaitJs().toBoolean()
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            false
        }
        if (ok) {
            rootsLock.withLock { grantedRoots += root.id }
        }
        return ok
    }

    override suspend fun releaseRoot(root: EchoFileRoot) {
        rootsLock.withLock {
            grantedRoots.remove(root.id)
        }
        try {
            jsReleaseRoot(bridge, root.id).awaitJs()
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
        }
    }

    override suspend fun startScan(
        root: EchoFileRoot,
        audioExtensions: Set<String>,
        coverFileNames: Set<String>,
        lyricExtensions: Set<String>,
        ignoreNomedia: Boolean,
    ): String {
        val filter = HostScanFilter(audioExtensions, coverFileNames, lyricExtensions)
        val sessionId = sessionsLock.withLock { "web_scan_${nextSessionId++}" }
        val session = WebScanSession(
            sessionId = sessionId,
            rootId = root.id,
            rootLabel = root.label,
            audioExtsJson = WebHostFilesJson.encodeToString(filter.audioExts.toList()),
            coverNamesJson = WebHostFilesJson.encodeToString(filter.coverNames.toList()),
            lyricExtsJson = WebHostFilesJson.encodeToString(filter.lyricExts.toList()),
            ignoreNomedia = ignoreNomedia,
        )
        val hasAccess = hasReadAccess(root)
        if (!hasAccess) {
            session.rootError = "No read permission for '${root.label}'"
            session.done = true
        } else {
            session.pendingDirs.addLast(PendingWebScanDir(relDir = "", depth = 0))
        }
        sessionsLock.withLock {
            sessions[sessionId] = session
        }
        return sessionId
    }

    override suspend fun pollScanChunk(sessionId: String, maxEntries: Int): EchoFileScanChunk {
        val session = sessionsLock.withLock { sessions[sessionId] }
            ?: return EchoFileScanChunk(sessionId = sessionId, done = true)
        val limit = maxEntries.coerceIn(1, MAX_SCAN_CHUNK_ENTRIES)
        return session.lock.withLock {
            if (session.done || session.rootError != null) {
                return@withLock EchoFileScanChunk(
                    sessionId = sessionId,
                    discoveredCount = session.discoveredCount,
                    done = true,
                    rootError = session.rootError,
                )
            }
            pollWebScanChunkLocked(session, limit)
        }
    }

    private suspend fun pollWebScanChunkLocked(
        session: WebScanSession,
        limit: Int,
    ): EchoFileScanChunk {
        val files = mutableListOf<EchoFileEntry>()
        val coverFiles = mutableListOf<EchoFileEntry>()
        val lyricFiles = mutableListOf<EchoFileEntry>()
        var chunkCount = 0

        while (chunkCount < limit) {
            currentCoroutineContext().ensureActive()
            if (session.currentIndex >= session.currentFiles.size) {
                if (!advanceWebScanDir(session)) break
            }
            val dto = session.currentFiles[session.currentIndex++]
            val childRel = if (session.currentDirRel.isEmpty()) dto.name else "${session.currentDirRel}/${dto.name}"
            val cleanRel = normalizeRelativePath(childRel) ?: continue
            val entry = EchoFileEntry(
                rootId = session.rootId,
                relativePath = cleanRel,
                name = dto.name,
                playUri = "web-fsaa://${session.rootId}/$cleanRel",
                sizeBytes = dto.size,
                lastModifiedMs = dto.mtime,
                mimeType = if (dto.kind == "audio") {
                    dto.mime?.takeIf { it.startsWith("audio/") } ?: guessAudioMimeType(dto.name)
                } else {
                    dto.mime
                },
            )
            when (dto.kind) {
                "audio" -> files += entry
                "cover" -> coverFiles += entry
                "lyric" -> lyricFiles += entry
                else -> continue
            }
            chunkCount++
            session.discoveredCount++
        }

        if (session.rootError != null ||
            (session.pendingDirs.isEmpty() && session.currentIndex >= session.currentFiles.size)
        ) {
            session.done = true
        }
        return EchoFileScanChunk(
            sessionId = session.sessionId,
            files = files,
            coverFiles = coverFiles,
            lyricFiles = lyricFiles,
            discoveredCount = session.discoveredCount,
            done = session.done,
            rootError = session.rootError,
        )
    }

    private suspend fun advanceWebScanDir(session: WebScanSession): Boolean {
        while (session.pendingDirs.isNotEmpty()) {
            val nextDir = session.pendingDirs.removeFirst()
            val rawJson = try {
                jsListDirEntries(
                    bridge,
                    session.rootId,
                    nextDir.relDir,
                    session.audioExtsJson,
                    session.coverNamesJson,
                    session.lyricExtsJson,
                    session.ignoreNomedia,
                ).awaitJs("Directory listing failed").toString()
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                if (nextDir.depth == 0) {
                    session.rootError = t.message ?: "Unable to read '${session.rootLabel}'"
                    session.done = true
                    return false
                }
                continue
            }
            val reply = WebHostFilesJson.decodeFromString<WebDirListReplyDto>(rawJson)
            if (!reply.error.isNullOrBlank()) {
                if (nextDir.depth == 0) {
                    session.rootError = reply.error
                    session.done = true
                    return false
                }
                continue
            }
            if (reply.nomedia) continue
            if (nextDir.depth < MAX_SCAN_DIRECTORY_DEPTH) {
                for (subName in reply.dirs) {
                    val subRel = if (nextDir.relDir.isEmpty()) subName else "${nextDir.relDir}/$subName"
                    if (normalizeRelativePath(subRel) != null) {
                        session.pendingDirs.addLast(PendingWebScanDir(subRel, nextDir.depth + 1))
                    }
                }
            }
            session.currentDirRel = nextDir.relDir
            session.currentFiles = reply.files
            session.currentIndex = 0
            if (reply.files.isNotEmpty()) return true
        }
        session.currentDirRel = ""
        session.currentFiles = emptyList()
        session.currentIndex = 0
        return false
    }

    override suspend fun finishScan(sessionId: String) {
        sessionsLock.withLock {
            sessions.remove(sessionId)
        }
    }

    override suspend fun readHeaderAndTail(
        rootId: String,
        relativePath: String,
        playUri: String,
        headBytes: Int,
        tailBytes: Int,
        parseOggGranule: Boolean,
    ): EchoFileSliceResult {
        val cleanRel = requireConfinedRelativePath(rootId, relativePath, playUri)
        val clampedHead = headBytes.coerceIn(0, MAX_RANGE_READ_BYTES)
        val probeLen = if (clampedHead > 0) clampedHead else 1
        val [firstBytes, fileSize] = readWebSliceWithSize(rootId, cleanRel, 0L, probeLen)
            ?: return EchoFileSliceResult()
        if (fileSize <= 0L) return EchoFileSliceResult(fileSize = 0L)
        val head = if (clampedHead > 0) firstBytes else ByteArray(0)
        val clampedTail = tailBytes.coerceIn(0, MAX_RANGE_READ_BYTES)
        val tailLen = minOf(clampedTail.toLong(), fileSize).toInt()
        val tailOffset = if (tailLen > 0) (fileSize - tailLen.toLong()).coerceAtLeast(0L) else 0L
        val tail = when {
            tailLen <= 0 -> ByteArray(0)
            tailOffset + tailLen.toLong() <= head.size.toLong() ->
                head.copyOfRange(tailOffset.toInt(), tailOffset.toInt() + tailLen)
            else -> readWebSliceWithSize(rootId, cleanRel, tailOffset, tailLen)?.first ?: ByteArray(0)
        }
        val oggInfo = if (parseOggGranule) {
            HostOggHeaderReader.readOggSliceInfo(
                initialHead = head,
                initialTail = tail,
                fileSize = fileSize,
                readRange = { off, len ->
                    readWebSliceWithSize(rootId, cleanRel, off, len)?.first ?: ByteArray(0)
                },
            )
        } else {
            null
        }
        return EchoFileSliceResult(
            head = head,
            tail = tail,
            tailOffset = tailOffset,
            fileSize = fileSize,
            oggHeaderBytes = oggInfo?.headerBytes,
            oggTailGranule = oggInfo?.tailGranule,
        )
    }

    override suspend fun readRange(
        rootId: String,
        relativePath: String,
        playUri: String,
        offset: Long,
        length: Int,
    ): ByteArray {
        val cleanRel = requireConfinedRelativePath(rootId, relativePath, playUri)
        val clamped = length.coerceAtMost(MAX_RANGE_READ_BYTES)
        if (offset < 0L || clamped <= 0) return ByteArray(0)
        return readWebSliceWithSize(rootId, cleanRel, offset, clamped)?.first ?: ByteArray(0)
    }

    override suspend fun readTextFile(
        rootId: String,
        relativePath: String,
        playUri: String,
        maxBytes: Int,
    ): String? {
        val cleanRel = requireConfinedRelativePath(rootId, relativePath, playUri)
        val clamped = maxBytes.coerceAtMost(MAX_TEXT_READ_BYTES)
        if (clamped <= 0) return null
        val bytes = readWebSliceWithSize(rootId, cleanRel, 0L, clamped)?.first ?: return null
        return if (bytes.isEmpty()) null else decodeTextWithCharsetFallback(bytes)
    }

    override suspend fun extractToCache(
        rootId: String,
        relativePath: String,
        playUri: String,
        offset: Long,
        length: Int,
        cacheSubdir: String,
        mimeTypeHint: String?,
    ): String? {
        val cleanRel = requireConfinedRelativePath(rootId, relativePath, playUri)
        val safeSubdir = validateSafeCacheSubdir(cacheSubdir)
        if (offset < 0L || length !in 16..MAX_COVER_EXTRACT_BYTES) return null
        val bytes = readWebSliceWithSize(rootId, cleanRel, offset, length)?.first ?: return null
        if (bytes.size < 16) return null
        val mime = detectImageMimeType(bytes) ?: return null
        val key = validateSafeCacheKey("${fnv1a64Hex(bytes)}.${extensionForImageMime(mime)}")
        storage.writeBytes(EchoStorage.StorageArea.Cache, "$safeSubdir/$key", bytes)
        return key
    }

    override suspend fun resolveCachedImage(cacheSubdir: String, key: String): ImageSource? {
        val safeSubdir = validateSafeCacheSubdir(cacheSubdir)
        val safeKey = validateSafeCacheKey(key)
        val bytes = storage.readBytes(EchoStorage.StorageArea.Cache, "$safeSubdir/$safeKey")
            ?: return null
        if (bytes.isEmpty()) return null
        val mime = detectImageMimeType(bytes) ?: mimeTypeForImageExtension(safeKey)
        return ImageSource.Bytes(data = bytes, mimeType = mime)
    }

    override suspend fun resolveFolderCoverSource(rootId: String, playUri: String): ImageSource? {
        requireGrantedRoot(rootId)
        val cleanRel = parseConfinedFsaaUri(rootId, playUri)
        val blobUrl = jsResolveFolderCoverBlobUrl(bridge, rootId, cleanRel)
            .awaitJs("Unable to create folder cover blob URL")
            ?.toString()
            ?.takeIf(String::isNotBlank)
            ?: return null
        return ImageSource.Uri(blobUrl)
    }

    override suspend fun setWatchedRoots(roots: List<EchoFileRoot>) {
        if (closed) return
        val ids = roots.map { it.id }
        rootsLock.withLock {
            grantedRoots.addAll(ids)
        }
        try {
            jsSetWatchedRoots(bridge, WebHostFilesJson.encodeToString(ids)).awaitJs()
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
        }
    }

    override suspend fun pollWatchChanges(): Boolean = jsPollWatchChanges(bridge)

    override fun close() {
        if (closed) return
        closed = true
        try {
            jsCloseWebHostFiles(bridge)
        } catch (_: Throwable) {
        }
    }

    private suspend fun requireGrantedRoot(rootId: String) {
        val granted = rootsLock.withLock { rootId in grantedRoots }
        if (!granted) {
            throw EchoError.Unauthorized.asException("Folder root '$rootId' is not authorized")
        }
    }

    private suspend fun requireConfinedRelativePath(
        rootId: String,
        relativePath: String,
        playUri: String,
    ): String {
        requireGrantedRoot(rootId)
        val cleanRel = normalizeRelativePath(relativePath)
            ?: throw EchoError.Unauthorized.asException("Invalid relative path '$relativePath'")
        if (playUri.isNotBlank()) {
            parseConfinedFsaaUri(rootId, playUri)
        }
        return cleanRel
    }

    private fun parseConfinedFsaaUri(expectedRootId: String, playUri: String): String {
        if (!playUri.startsWith("web-fsaa://")) {
            throw EchoError.Unauthorized.asException("Unsupported Web file URI scheme")
        }
        val rest = playUri.removePrefix("web-fsaa://")
        val slash = rest.indexOf('/')
        if (slash <= 0) {
            throw EchoError.Unauthorized.asException("Malformed Web file URI")
        }
        val uriRootId = rest.substring(0, slash)
        if (uriRootId != expectedRootId) {
            throw EchoError.Unauthorized.asException("Web file URI escapes granted root '$expectedRootId'")
        }
        val relPart = rest.substring(slash + 1)
        return normalizeRelativePath(relPart)
            ?: throw EchoError.Unauthorized.asException("Web file URI contains invalid relative path")
    }

    private suspend fun readWebSliceWithSize(
        rootId: String,
        cleanRel: String,
        offset: Long,
        length: Int,
    ): Pair<ByteArray, Long>? {
        val encoded = jsReadFileSliceBase64(bridge, rootId, cleanRel, offset.toDouble(), length)
            .awaitJs("File slice read failed")
            ?.toString()
            ?: return null
        val sep = encoded.indexOf('|')
        if (sep < 0) return null
        val size = encoded.substring(0, sep).toLongOrNull() ?: return null
        val b64 = encoded.substring(sep + 1)
        val bytes = if (b64.isEmpty()) ByteArray(0) else Base64.decode(b64)
        return bytes to size
    }
}

private const val WEB_HOST_FILES_JS_HELPER: String = """(() => {
  const FSAA_DB_NAME = "echo_host_files_fsaa_v1";
  const FSAA_STORE = "roots";
  const MAX_FILE_HANDLES = 4096;
  const MAX_COVER_BLOB_URLS = 64;
  const IMAGE_EXTS = new Set(["jpg", "jpeg", "png", "webp", "gif", "bmp"]);
  let cachedDbPromise = null;

  function openFsaaDb() {
    if (cachedDbPromise) return cachedDbPromise;
    cachedDbPromise = new Promise((resolve, reject) => {
      if (typeof indexedDB === "undefined") {
        reject(new Error("IndexedDB unavailable"));
        return;
      }
      const req = indexedDB.open(FSAA_DB_NAME, 1);
      req.onupgradeneeded = () => {
        const db = req.result;
        if (!db.objectStoreNames.contains(FSAA_STORE)) {
          db.createObjectStore(FSAA_STORE);
        }
      };
      req.onsuccess = () => {
        const db = req.result;
        const evict = () => { cachedDbPromise = null; };
        db.onclose = evict;
        db.onversionchange = () => {
          evict();
          try { db.close(); } catch (_) {}
        };
        resolve(db);
      };
      req.onerror = () => {
        cachedDbPromise = null;
        reject(req.error || new Error("IndexedDB open failed"));
      };
    });
    return cachedDbPromise;
  }

  async function idbGet(key) {
    const db = await openFsaaDb();
    return await new Promise((resolve, reject) => {
      const tx = db.transaction(FSAA_STORE, "readonly");
      const req = tx.objectStore(FSAA_STORE).get(key);
      req.onsuccess = () => resolve(req.result ?? null);
      req.onerror = () => reject(req.error);
    });
  }

  async function idbPut(key, value) {
    const db = await openFsaaDb();
    return await new Promise((resolve, reject) => {
      const tx = db.transaction(FSAA_STORE, "readwrite");
      tx.objectStore(FSAA_STORE).put(value, key);
      tx.oncomplete = () => resolve(true);
      tx.onerror = () => reject(tx.error);
    });
  }

  async function idbDelete(key) {
    const db = await openFsaaDb();
    return await new Promise((resolve, reject) => {
      const tx = db.transaction(FSAA_STORE, "readwrite");
      tx.objectStore(FSAA_STORE).delete(key);
      tx.oncomplete = () => resolve(true);
      tx.onerror = () => reject(tx.error);
    });
  }

  function extOf(name) {
    const dot = name.lastIndexOf(".");
    if (dot <= 0 || dot >= name.length - 1) return "";
    return name.slice(dot + 1).toLowerCase();
  }

  function encodeBase64(uint8) {
    if (!uint8 || uint8.length === 0) return "";
    let bin = "";
    const chunk = 0x4000;
    for (let i = 0; i < uint8.length; i += chunk) {
      const end = Math.min(i + chunk, uint8.length);
      const parts = new Array(end - i);
      for (let j = i; j < end; j++) {
        parts[j - i] = String.fromCharCode(uint8[j]);
      }
      bin += parts.join("");
    }
    return btoa(bin);
  }

  function classifyFile(name, audioSet, lyricSet, coverSet) {
    const ext = extOf(name);
    if (ext && audioSet.has(ext)) return "audio";
    if (ext && lyricSet.has(ext)) return "lyric";
    if (coverSet.size > 0) {
      const lower = name.toLowerCase();
      if (coverSet.has(lower)) return "cover";
      if (IMAGE_EXTS.has(ext)) {
        const base = lower.slice(0, lower.lastIndexOf("."));
        if (coverSet.has(base)) return "cover";
      }
    }
    return null;
  }

  function createBridge(namespace) {
    const rootHandles = new Map();
    const fileHandles = new Map();
    const coverBlobUrls = new Map();
    let stopObservers = () => {};
    let dirty = false;

    function idbKey(rootId) {
      return namespace + "/" + rootId;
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

    function clearPrefix(map, prefix, revoke) {
      for (const key of Array.from(map.keys())) {
        if (key.startsWith(prefix)) {
          const val = map.get(key);
          map.delete(key);
          if (revoke && val) {
            try { URL.revokeObjectURL(val); } catch (_) {}
          }
        }
      }
    }

    async function getRootHandle(rootId) {
      const cached = rootHandles.get(rootId);
      if (cached) return cached;
      const stored = await idbGet(idbKey(rootId));
      if (stored) rootHandles.set(rootId, stored);
      return stored;
    }

    async function resolveFileHandle(rootId, relPath) {
      const cacheKey = rootId + "/" + relPath;
      const cached = fileHandles.get(cacheKey);
      if (cached) {
        cacheFileHandle(cacheKey, cached);
        return cached;
      }
      const root = await getRootHandle(rootId);
      if (!root) return null;
      const parts = relPath.split("/").filter(Boolean);
      if (parts.length === 0) return null;
      let dir = root;
      for (let i = 0; i < parts.length - 1; i++) {
        dir = await dir.getDirectoryHandle(parts[i]);
      }
      const fh = await dir.getFileHandle(parts[parts.length - 1]);
      cacheFileHandle(cacheKey, fh);
      return fh;
    }

    return {
      isFsaaSupported() {
        return typeof window !== "undefined" && typeof window.showDirectoryPicker === "function";
      },

      isObserverSupported() {
        return typeof FileSystemObserver === "function";
      },

      async pickFolder() {
        if (typeof window === "undefined" || typeof window.showDirectoryPicker !== "function") {
          return null;
        }
        try {
          const handle = await window.showDirectoryPicker({ mode: "read" });
          const id = "fsaa_" + Date.now().toString(36) + "_" + Math.random().toString(36).slice(2, 10);
          rootHandles.set(id, handle);
          await idbPut(idbKey(id), handle);
          return JSON.stringify({
            id,
            label: handle.name || "Music Folder",
            uri: "web-fsaa://" + id,
          });
        } catch (err) {
          if (err && err.name === "AbortError") return null;
          throw err;
        }
      },

      async hasReadAccess(rootId) {
        try {
          const handle = await getRootHandle(rootId);
          if (!handle) return false;
          if (typeof handle.queryPermission === "function") {
            return (await handle.queryPermission({ mode: "read" })) === "granted";
          }
          return true;
        } catch (_) {
          return false;
        }
      },

      async releaseRoot(rootId) {
        rootHandles.delete(rootId);
        const prefix = rootId + "/";
        clearPrefix(fileHandles, prefix, false);
        clearPrefix(coverBlobUrls, prefix, true);
        await idbDelete(idbKey(rootId));
      },

      async listDirEntries(rootId, relDir, audioJson, coverJson, lyricJson, ignoreNomedia) {
        try {
          const root = await getRootHandle(rootId);
          if (!root) return JSON.stringify({ error: "Directory handle missing for '" + rootId + "'" });
          let dir = root;
          if (relDir) {
            const parts = relDir.split("/").filter(Boolean);
            for (const part of parts) {
              dir = await dir.getDirectoryHandle(part);
            }
          }
          const audioSet = new Set(JSON.parse(audioJson || "[]"));
          const coverSet = new Set(JSON.parse(coverJson || "[]"));
          const lyricSet = new Set(JSON.parse(lyricJson || "[]"));
          const entries = [];
          for await (const entry of dir.values()) {
            if (ignoreNomedia && entry.kind === "file" && entry.name.toLowerCase() === ".nomedia") {
              return JSON.stringify({ nomedia: true, dirs: [], files: [] });
            }
            entries.push(entry);
          }
          const dirs = [];
          const files = [];
          for (const entry of entries) {
            if (!entry.name || entry.name.startsWith(".")) continue;
            if (entry.kind === "directory") {
              dirs.push(entry.name);
              continue;
            }
            const kind = classifyFile(entry.name, audioSet, lyricSet, coverSet);
            if (!kind) continue;
            const childRel = relDir ? (relDir + "/" + entry.name) : entry.name;
            cacheFileHandle(rootId + "/" + childRel, entry);
            let file;
            try { file = await entry.getFile(); } catch (_) { continue; }
            files.push({
              name: entry.name,
              size: file.size || 0,
              mtime: file.lastModified || 0,
              mime: file.type || null,
              kind,
            });
          }
          return JSON.stringify({ nomedia: false, dirs, files });
        } catch (err) {
          return JSON.stringify({ error: String((err && err.message) || err || "Directory read error") });
        }
      },

      async readFileSliceBase64(rootId, relPath, offset, length) {
        try {
          const fh = await resolveFileHandle(rootId, relPath);
          if (!fh) return null;
          const file = await fh.getFile();
          const size = file.size || 0;
          const start = Math.max(0, Number(offset || 0));
          if (start >= size || length <= 0) return size + "|";
          const end = Math.min(size, start + Number(length));
          const buf = new Uint8Array(await file.slice(start, end).arrayBuffer());
          return size + "|" + encodeBase64(buf);
        } catch (_) {
          return null;
        }
      },

      async resolveFolderCoverBlobUrl(rootId, relPath) {
        const key = rootId + "/" + relPath;
        const existing = coverBlobUrls.get(key);
        if (existing) {
          coverBlobUrls.delete(key);
          coverBlobUrls.set(key, existing);
          return existing;
        }
        try {
          const fh = await resolveFileHandle(rootId, relPath);
          if (!fh) return null;
          const file = await fh.getFile();
          const url = URL.createObjectURL(file);
          coverBlobUrls.set(key, url);
          while (coverBlobUrls.size > MAX_COVER_BLOB_URLS) {
            const oldestKey = coverBlobUrls.keys().next().value;
            const oldestUrl = coverBlobUrls.get(oldestKey);
            coverBlobUrls.delete(oldestKey);
            if (oldestUrl) {
              try { URL.revokeObjectURL(oldestUrl); } catch (_) {}
            }
          }
          return url;
        } catch (_) {
          return null;
        }
      },

      async setWatchedRoots(rootIdsJson) {
        stopObservers();
        stopObservers = () => {};
        if (typeof FileSystemObserver !== "function") return;
        const rootIds = JSON.parse(rootIdsJson || "[]");
        if (!Array.isArray(rootIds) || rootIds.length === 0) return;
        let stopped = false;
        const observers = [];
        stopObservers = () => {
          stopped = true;
          while (observers.length > 0) {
            try { observers.pop().disconnect(); } catch (_) {}
          }
        };
        for (const rootId of rootIds) {
          if (stopped) break;
          try {
            const handle = await getRootHandle(rootId);
            if (!handle || stopped) continue;
            if (typeof handle.queryPermission === "function") {
              const perm = await handle.queryPermission({ mode: "read" });
              if (perm !== "granted") continue;
            }
            const obs = new FileSystemObserver((records) => {
              if (stopped || !records || records.length === 0) return;
              const prefix = rootId + "/";
              clearPrefix(fileHandles, prefix, false);
              clearPrefix(coverBlobUrls, prefix, true);
              dirty = true;
            });
            await obs.observe(handle, { recursive: true });
            if (stopped) {
              try { obs.disconnect(); } catch (_) {}
              break;
            }
            observers.push(obs);
          } catch (_) {}
        }
      },

      pollWatchChanges() {
        const result = dirty;
        dirty = false;
        return result;
      },

      close() {
        stopObservers();
        stopObservers = () => {};
        for (const url of coverBlobUrls.values()) {
          try { URL.revokeObjectURL(url); } catch (_) {}
        }
        coverBlobUrls.clear();
        fileHandles.clear();
        rootHandles.clear();
      },
    };
  }

  return { createBridge };
})()"""
