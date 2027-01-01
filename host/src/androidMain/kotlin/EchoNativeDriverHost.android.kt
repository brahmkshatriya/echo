@file:OptIn(ExperimentalSerializationApi::class)

package dev.brahmkshatriya.echo.host

import android.content.Context
import android.os.Build
import android.view.Surface
import android.view.TextureView
import dalvik.system.DexClassLoader
import dev.brahmkshatriya.echo.manifest.EchoDriverArtifact
import dev.brahmkshatriya.echo.manifest.EchoDriverKind
import dev.brahmkshatriya.echo.manifest.EchoExtensionEntry
import dev.brahmkshatriya.echo.manifest.validateSafeExtensionIdentifier
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.EchoPlayerDeckPollResult
import dev.brahmkshatriya.echo.models.asException
import dev.brahmkshatriya.echo.protocol.EchoCbor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import java.io.File

@Serializable
private data class AndroidDeckIdArg(val deckId: String)

@Serializable
private data class AndroidAnalyzerArg(
    val deckId: String,
    val active: Boolean,
    val fftSize: Int,
    val updateRateHz: Int,
    val smoothing: Float,
)

@Serializable
private data class AndroidBoolReply(val ok: Boolean = false)

public actual fun currentDriverPlatformKeys(): List<String> = buildList {
    for (abi in Build.SUPPORTED_ABIS) {
        when (abi.lowercase()) {
            "arm64-v8a" -> add("android-arm64")
            "armeabi-v7a" -> add("android-arm32")
            "x86_64" -> add("android-x64")
            "x86" -> add("android-x86")
        }
    }
    add("android")
}.distinct()

public actual fun createPlatformNativeDriverHost(
    archive: EchoPackageArchive,
    entry: EchoExtensionEntry,
    cacheBaseDir: String?,
): EchoNativeDriverHost? {
    val [platformKey, artifact] = archive.driverArtifact(currentDriverPlatformKeys()) ?: return null
    if (artifact.kind != EchoDriverKind.AndroidDex) return null
    val files = archive.driverFiles(artifact) ?: return null
    return AndroidDexDriverHost(
        packageId = archive.manifest.packageId,
        platformKey = platformKey,
        artifact = artifact,
        archiveFiles = files,
    )
}

/**
 * Adapts an in-process [EchoAndroidDriver] (for bundled universal `.ewasm` extensions) to the
 * host's [EchoNativeDriverHost] contract using the same binary CBOR RPC protocol as DEX-loaded drivers.
 */
public fun EchoAndroidDriver.asNativeDriverHost(
    context: Context,
    platformKey: String = "android",
    driverPath: String = "in-process",
): EchoNativeDriverHost {
    val appCtx = context.applicationContext ?: context
    initialize(appCtx)
    return InProcessAndroidDriverHost(
        driver = this,
        platformKey = platformKey,
        artifact = EchoDriverArtifact(
            kind = EchoDriverKind.AndroidDex,
            path = driverPath,
            sha256 = "",
            entryClass = this::class.java.name,
        ),
    )
}

private class InProcessAndroidDriverHost(
    private val driver: EchoAndroidDriver,
    override val platformKey: String,
    override val artifact: EchoDriverArtifact,
) : EchoNativeDriverHost {
    @Volatile
    private var closed = false
    private val pushHub = AndroidDeckPushHub()
    private val mediaProxy = AndroidHostMediaProxy()
    private val pushSupported = runCatching { driver.setDeckUpdateListener(pushHub.listener) }.getOrDefault(false)

    override suspend fun call(method: String, payload: ByteArray): ByteArray {
        if (closed) {
            throw EchoError.Custom("driver-closed", "Android driver '${artifact.entryClass}' is closed").asException()
        }
        val effectivePayload = mediaProxy.interceptCall(method, payload)
        return withContext(Dispatchers.IO) {
            driver.call(method, effectivePayload)
        }
    }

    override suspend fun pollDeckStateDirect(driverDeckId: String): EchoPlayerDeckPollResult? {
        val raw = call(
            method = "__player.pollState",
            payload = EchoCbor.encodeToByteArray(AndroidDeckIdArg(driverDeckId)),
        )
        if (isEmptyOrNullCbor(raw)) return null
        return EchoCbor.decodeFromByteArray<EchoPlayerDeckPollResult>(raw)
    }

    override fun observeDeckUpdatesDirect(driverDeckId: String): Flow<EchoPlayerDeckPollResult>? {
        if (closed || !pushSupported) return null
        return pushHub.observe(driverDeckId)
    }

    override suspend fun setAudioAnalyzerActiveDirect(
        driverDeckId: String,
        active: Boolean,
        fftSize: Int,
        updateRateHz: Int,
        smoothing: Float,
    ): Boolean {
        val raw = call(
            method = "__player.setAudioAnalyzer",
            payload = EchoCbor.encodeToByteArray(
                AndroidAnalyzerArg(driverDeckId, active, fftSize, updateRateHz, smoothing),
            ),
        )
        return !isEmptyOrNullCbor(raw) &&
            runCatching { EchoCbor.decodeFromByteArray<AndroidBoolReply>(raw).ok }.getOrDefault(false)
    }

    override suspend fun pollAudioAnalyzerFrameDirect(driverDeckId: String): EchoDriverAudioFrame? {
        val raw = call(
            method = "__player.pollAudioAnalyzer",
            payload = EchoCbor.encodeToByteArray(AndroidDeckIdArg(driverDeckId)),
        )
        if (isEmptyOrNullCbor(raw)) return null
        return EchoCbor.decodeFromByteArray<EchoDriverAudioFrame>(raw)
    }

    override fun attachNativeVideoSurface(
        driverDeckId: String,
        surface: Any?,
        scale: String,
    ): Boolean = !closed && attachAndroidDriverVideoSurface(driver, driverDeckId, surface, scale)

    override suspend fun closeAsync() {
        if (closed) return
        closed = true
        pushHub.close()
        withContext(NonCancellable) {
            mediaProxy.closeAsync()
        }
        try {
            driver.setDeckUpdateListener(null)
        } catch (_: Throwable) {
        }
        try {
            driver.close()
        } catch (_: Throwable) {
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        pushHub.close()
        mediaProxy.close()
        try {
            driver.setDeckUpdateListener(null)
        } catch (_: Throwable) {
        }
        try {
            driver.close()
        } catch (_: Throwable) {
        }
    }
}

internal class AndroidDexDriverHost(
    private val packageId: String,
    override val platformKey: String,
    override val artifact: EchoDriverArtifact,
    @Volatile
    private var archiveFiles: Map<String, ByteArray>,
) : EchoNativeDriverHost {
    private val loadLock = Mutex()
    private val stateLock = Any()
    private val pushHub = AndroidDeckPushHub()
    private val mediaProxy = AndroidHostMediaProxy()

    @Volatile
    private var closed = false

    @Volatile
    private var pushSupported = false

    @Volatile
    private var instance: EchoAndroidDriver? = null

    override suspend fun call(method: String, payload: ByteArray): ByteArray {
        if (closed) {
            throw driverClosedException()
        }
        val driver = ensureLoaded()
        val effectivePayload = mediaProxy.interceptCall(method, payload)
        return withContext(Dispatchers.IO) {
            driver.call(method, effectivePayload)
        }
    }

    override suspend fun pollDeckStateDirect(driverDeckId: String): EchoPlayerDeckPollResult? {
        val raw = call(
            method = "__player.pollState",
            payload = EchoCbor.encodeToByteArray(AndroidDeckIdArg(driverDeckId)),
        )
        if (isEmptyOrNullCbor(raw)) return null
        return EchoCbor.decodeFromByteArray<EchoPlayerDeckPollResult>(raw)
    }

    override fun observeDeckUpdatesDirect(driverDeckId: String): Flow<EchoPlayerDeckPollResult>? {
        if (closed || !pushSupported) return null
        return pushHub.observe(driverDeckId)
    }

    override suspend fun setAudioAnalyzerActiveDirect(
        driverDeckId: String,
        active: Boolean,
        fftSize: Int,
        updateRateHz: Int,
        smoothing: Float,
    ): Boolean {
        val raw = call(
            method = "__player.setAudioAnalyzer",
            payload = EchoCbor.encodeToByteArray(
                AndroidAnalyzerArg(driverDeckId, active, fftSize, updateRateHz, smoothing),
            ),
        )
        return !isEmptyOrNullCbor(raw) &&
            runCatching { EchoCbor.decodeFromByteArray<AndroidBoolReply>(raw).ok }.getOrDefault(false)
    }

    override suspend fun pollAudioAnalyzerFrameDirect(driverDeckId: String): EchoDriverAudioFrame? {
        val raw = call(
            method = "__player.pollAudioAnalyzer",
            payload = EchoCbor.encodeToByteArray(AndroidDeckIdArg(driverDeckId)),
        )
        if (isEmptyOrNullCbor(raw)) return null
        return EchoCbor.decodeFromByteArray<EchoDriverAudioFrame>(raw)
    }

    override fun attachNativeVideoSurface(
        driverDeckId: String,
        surface: Any?,
        scale: String,
    ): Boolean {
        val driver = synchronized(stateLock) { if (closed) null else instance } ?: return false
        return attachAndroidDriverVideoSurface(driver, driverDeckId, surface, scale)
    }

    override suspend fun closeAsync() {
        val active = synchronized(stateLock) {
            closed = true
            pushSupported = false
            archiveFiles = emptyMap()
            instance.also { instance = null }
        }
        pushHub.close()
        withContext(NonCancellable) {
            mediaProxy.closeAsync()
        }
        if (active != null) {
            withContext(NonCancellable + Dispatchers.IO) {
                closeDriverSafely(active)
            }
        }
        // Drain any concurrent ensureLoaded() holding loadLock so teardown finishes cleanly.
        val lateLoaded = withContext(NonCancellable) {
            loadLock.withLock {
                synchronized(stateLock) {
                    archiveFiles = emptyMap()
                    instance.also { instance = null }
                }
            }
        }
        if (lateLoaded != null) {
            withContext(NonCancellable + Dispatchers.IO) {
                closeDriverSafely(lateLoaded)
            }
        }
    }

    override fun close() {
        val active = synchronized(stateLock) {
            closed = true
            pushSupported = false
            archiveFiles = emptyMap()
            instance.also { instance = null }
        }
        pushHub.close()
        mediaProxy.close()
        if (active != null) {
            closeDriverSafely(active)
        }
    }

    private fun closeDriverSafely(driver: EchoAndroidDriver) {
        try {
            driver.setDeckUpdateListener(null)
        } catch (_: Throwable) {
        }
        try {
            driver.close()
        } catch (_: Throwable) {
        }
    }

    private fun driverClosedException() =
        EchoError.Custom("driver-closed", "Android driver for '$packageId' is closed").asException()

    private suspend fun ensureLoaded(): EchoAndroidDriver {
        synchronized(stateLock) {
            if (closed) throw driverClosedException()
            instance?.let { return it }
        }
        return loadLock.withLock {
            synchronized(stateLock) {
                if (closed) throw driverClosedException()
                instance?.let { return@withLock it }
            }
            val loaded = withContext(Dispatchers.IO) {
                loadDriverInstance()
            }
            val closedWhileLoading = synchronized(stateLock) {
                if (closed) {
                    true
                } else {
                    instance = loaded
                    false
                }
            }
            if (closedWhileLoading) {
                withContext(NonCancellable + Dispatchers.IO) {
                    closeDriverSafely(loaded)
                }
                throw driverClosedException()
            }
            loaded
        }
    }

    private fun loadDriverInstance(): EchoAndroidDriver {
        val context = EchoAndroidDriverContext.appContext
            ?: error("EchoAndroidDriverContext.appContext is not initialized")
        val entryClass = artifact.entryClass?.takeIf(String::isNotBlank)
            ?: error("AndroidDex driver '${artifact.path}' is missing entryClass")
        val cleanMain = normalizeArchiveEntryPath(artifact.path)
            ?: error("Invalid Android driver path '${artifact.path}'")
        val safePkg = validateSafeExtensionIdentifier(packageId, "packageId")
        val filesSnapshot = synchronized(stateLock) { archiveFiles }
        val stageHash = buildDriverStageMarker(artifact, filesSnapshot, cleanMain)
        val shaPrefix = artifact.sha256.lowercase().take(16)
            .ifEmpty { stageHash.lowercase().take(16) }
            .ifEmpty { "driver" }
        val rootDir = File(context.codeCacheDir, "echo-drivers/$safePkg/$shaPrefix").apply { mkdirs() }
        val optDir = File(rootDir, "oat").apply { mkdirs() }
        val mainFile = stageFilesAndReleaseArchiveBytes(rootDir, cleanMain, filesSnapshot, stageHash)

        val nativeLibPaths = buildSet {
            if (
                mainFile.name.endsWith(".apk", ignoreCase = true) ||
                mainFile.name.endsWith(".zip", ignoreCase = true) ||
                mainFile.name.endsWith(".jar", ignoreCase = true)
            ) {
                for (abi in Build.SUPPORTED_ABIS) {
                    add("${mainFile.absolutePath}!/lib/$abi")
                }
            }
            add(rootDir.absolutePath)
            mainFile.parentFile?.let { parent ->
                add(parent.absolutePath)
                for (abi in Build.SUPPORTED_ABIS) {
                    val abiDir = File(parent, "lib/$abi")
                    if (abiDir.isDirectory) add(abiDir.absolutePath)
                    val directAbiDir = File(parent, abi)
                    if (directAbiDir.isDirectory) add(directAbiDir.absolutePath)
                }
            }
            for (extraPath in artifact.extraFiles.keys) {
                val cleanExtra = normalizeArchiveEntryPath(extraPath) ?: continue
                if (cleanExtra.endsWith(".so", ignoreCase = true)) {
                    File(rootDir, cleanExtra).parentFile?.let { add(it.absolutePath) }
                }
            }
        }.joinToString(File.pathSeparator)

        // Reuse the same DexClassLoader for identical staged driver artifacts across hibernation
        // cycles: Android ART rejects loading the same .so path into a second ClassLoader instance.
        val canonicalMain = runCatching { mainFile.canonicalPath }.getOrDefault(mainFile.absolutePath)
        val loader = AndroidDriverClassLoaderCache.getOrCreate(
            cacheKey = "$canonicalMain|$nativeLibPaths|$stageHash",
            mainFilePath = mainFile.absolutePath,
            optDirPath = optDir.absolutePath,
            nativeLibPaths = nativeLibPaths,
        )
        val loadedClass = loader.loadClass(entryClass)
        val rawInstance = loadedClass.getDeclaredConstructor().newInstance()
        val driver = rawInstance as? EchoAndroidDriver
            ?: error("Android driver '$entryClass' does not implement EchoAndroidDriver")
        driver.initialize(context)
        pushSupported = runCatching { driver.setDeckUpdateListener(pushHub.listener) }.getOrDefault(false)
        return driver
    }

    private fun stageFilesAndReleaseArchiveBytes(
        rootDir: File,
        cleanMain: String,
        filesSnapshot: Map<String, ByteArray>,
        expectedHash: String,
    ): File {
        val mainFile = File(rootDir, cleanMain)
        val readyMarker = File(rootDir, ".ready")
        val requiredPaths = buildSet {
            add(cleanMain)
            for (extraPath in artifact.extraFiles.keys) {
                normalizeArchiveEntryPath(extraPath)?.let { add(it) }
            }
            addAll(filesSnapshot.keys)
        }
        val allPresent = requiredPaths.all { rel -> File(rootDir, rel).isFile }
        val staged = readyMarker.isFile &&
            allPresent &&
            runCatching { readyMarker.readText().trim() == expectedHash }.getOrDefault(false)
        if (!staged) {
            check(filesSnapshot.isNotEmpty()) {
                "Android driver archive bytes for '$packageId' are unavailable to stage"
            }
            for ([relPath, bytes] in filesSnapshot) {
                val dest = File(rootDir, relPath)
                dest.parentFile?.mkdirs()
                if (dest.exists()) dest.setWritable(true)
                dest.writeBytes(bytes)
                // Android 14+ (API 34+) requires dynamically loaded DEX/APK files to be read-only.
                dest.setReadOnly()
            }
            readyMarker.writeText(expectedHash)
        } else {
            mainFile.setReadOnly()
        }
        // Release 10-30 MB of DEX/native archive bytes from Android RAM once staged on disk.
        synchronized(stateLock) {
            archiveFiles = emptyMap()
        }
        return mainFile
    }
}

private object AndroidDriverClassLoaderCache {
    private val lock = Any()
    private val loaders = LinkedHashMap<String, DexClassLoader>()

    fun getOrCreate(
        cacheKey: String,
        mainFilePath: String,
        optDirPath: String,
        nativeLibPaths: String,
    ): DexClassLoader = synchronized(lock) {
        loaders[cacheKey]?.let { return it }
        DexClassLoader(
            mainFilePath,
            optDirPath,
            nativeLibPaths,
            EchoAndroidDriver::class.java.classLoader,
        ).also { loaders[cacheKey] = it }
    }
}

private class AndroidHostMediaProxy {
    private val lock = Mutex()

    @Volatile
    private var proxy: HostHttpMethodProxy? = null

    suspend fun interceptCall(method: String, payload: ByteArray): ByteArray {
        if (isEmptyOrNullCbor(payload)) return payload
        return when (method) {
            "load", "__player.load" -> maybeRewriteLoad(payload)
            "stop", "__player.stop", "closeDeck", "__player.closeDeck" -> {
                clearDeckFromPayload(payload)
                payload
            }
            else -> payload
        }
    }

    private suspend fun maybeRewriteLoad(payload: ByteArray): ByteArray {
        val arg = runCatching { EchoCbor.decodeFromByteArray<DirectDriverLoadArg>(payload) }
            .getOrNull() ?: return payload
        proxy?.clearDeck(arg.deckId)
        if (!arg.source.hasProxyUrl()) return payload
        val canonicalUri = arg.uriOverride ?: arg.source.uri
            ?: if (arg.source.kind == "merged") "kmplayer-merged://stream" else null
        val activeProxy = getOrCreateProxy()
        val rewritten = rewriteSourceForHostProxy(
            deckId = arg.deckId,
            source = arg.source,
            proxy = activeProxy,
            rewriteNonGet = false,
            uriOverride = arg.uriOverride,
        )
        return EchoCbor.encodeToByteArray(
            arg.copy(source = rewritten, uriOverride = canonicalUri),
        )
    }

    private suspend fun clearDeckFromPayload(payload: ByteArray) {
        val activeProxy = proxy ?: return
        val deckId = runCatching { EchoCbor.decodeFromByteArray<AndroidDeckIdArg>(payload).deckId }
            .getOrNull() ?: return
        activeProxy.clearDeck(deckId)
    }

    private suspend fun getOrCreateProxy(): HostHttpMethodProxy = lock.withLock {
        proxy ?: HostHttpMethodProxy().also { proxy = it }
    }

    suspend fun closeAsync() {
        val active = lock.withLock {
            proxy.also { proxy = null }
        }
        active?.close()
    }

    fun close() {
        runBlockingOrImmediate(
            suspendBlock = { closeAsync() },
            immediateFallback = {},
        )
    }
}

private class AndroidDeckPushHub {
    private val lock = Any()
    private val subscribers = HashMap<String, Channel<EchoPlayerDeckPollResult>>()
    private val unclaimed = LinkedHashMap<String, EchoPlayerDeckPollResult>()

    @Volatile
    private var closed = false

    val listener: EchoAndroidDeckUpdateListener = EchoAndroidDeckUpdateListener { deckId, payload ->
        dispatch(deckId, payload)
    }

    fun observe(driverDeckId: String): Flow<EchoPlayerDeckPollResult> = channelFlow {
        val sub = Channel<EchoPlayerDeckPollResult>(Channel.UNLIMITED)
        val pending = registerSubscriber(driverDeckId, sub) ?: return@channelFlow
        pending.first?.let { sub.trySend(it) }
        try {
            for (update in sub) {
                send(update)
            }
        } finally {
            unregisterSubscriber(driverDeckId, sub)
        }
    }

    fun close() {
        val active = synchronized(lock) {
            if (closed) return
            closed = true
            unclaimed.clear()
            subscribers.values.toList().also { subscribers.clear() }
        }
        for (sub in active) {
            sub.close()
        }
    }

    private fun registerSubscriber(
        driverDeckId: String,
        sub: Channel<EchoPlayerDeckPollResult>,
    ): Pair<EchoPlayerDeckPollResult?, Unit>? {
        val result = synchronized(lock) {
            if (closed) {
                null
            } else {
                subscribers[driverDeckId]?.close()
                subscribers[driverDeckId] = sub
                unclaimed.remove(driverDeckId) to Unit
            }
        }
        if (result == null) {
            sub.close()
        }
        return result
    }

    private fun unregisterSubscriber(
        driverDeckId: String,
        sub: Channel<EchoPlayerDeckPollResult>,
    ) {
        synchronized(lock) {
            if (subscribers[driverDeckId] === sub) {
                subscribers.remove(driverDeckId)
            }
        }
        sub.close()
    }

    private fun dispatch(deckId: String, payload: ByteArray) {
        if (closed || isEmptyOrNullCbor(payload)) return
        val decoded = runCatching {
            EchoCbor.decodeFromByteArray<EchoPlayerDeckPollResult>(payload)
        }.getOrNull() ?: return
        val sub = synchronized(lock) {
            if (closed) return
            val existing = subscribers[deckId]
            if (existing == null) {
                recordUnclaimedLocked(deckId, decoded)
            }
            existing
        }
        sub?.trySend(decoded)
    }

    private fun recordUnclaimedLocked(deckId: String, decoded: EchoPlayerDeckPollResult) {
        val prev = unclaimed[deckId]
        if (prev == null && unclaimed.size >= 32) {
            unclaimed.keys.firstOrNull()?.let(unclaimed::remove)
        }
        unclaimed[deckId] = if (prev != null && prev.events.isNotEmpty()) {
            decoded.copy(events = prev.events + decoded.events)
        } else {
            decoded
        }
    }
}

private fun attachAndroidDriverVideoSurface(
    driver: EchoAndroidDriver,
    driverDeckId: String,
    surface: Any?,
    scale: String,
): Boolean {
    if (surface is TextureView) {
        return try {
            driver.attachVideoTextureView(driverDeckId, surface, scale)
        } catch (_: LinkageError) {
            false
        }
    }
    if (surface == null) {
        val detachedTexture = try {
            driver.attachVideoTextureView(driverDeckId, null, scale)
        } catch (_: LinkageError) {
            false
        }
        return detachedTexture || driver.attachVideoSurface(driverDeckId, null, scale)
    }
    return driver.attachVideoSurface(driverDeckId, surface as? Surface, scale)
}

// DesktopProcess helpers (unused on Android, required by socketMain expect declarations).
internal actual fun driverDefaultCacheDir(): String =
    EchoAndroidDriverContext.appContext?.cacheDir?.absolutePath ?: "."

internal actual fun driverCurrentPid(): Int = android.os.Process.myPid()

internal actual fun driverRandomTokenHex(byteCount: Int): String = ""

internal actual fun driverStageFiles(
    targetDir: String,
    files: Map<String, ByteArray>,
    executableRelPath: String,
    expectedMarker: String,
): String = throw UnsupportedOperationException("DesktopProcess drivers are not supported on Android")

internal actual val driverSupportsEnvToken: Boolean = false

internal actual fun driverSpawnProcess(
    executablePath: String,
    args: List<String>,
    workDir: String,
    extraEnv: Map<String, String>,
): PlatformSpawnedProcess =
    throw UnsupportedOperationException("DesktopProcess drivers are not supported on Android")
