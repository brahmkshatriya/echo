package dev.brahmkshatriya.echo.testing

import dev.brahmkshatriya.echo.EchoDsl
import dev.brahmkshatriya.echo.dsl.EchoCliSession
import dev.brahmkshatriya.echo.dsl.EchoEventEmitter
import dev.brahmkshatriya.echo.dsl.EchoFiles
import dev.brahmkshatriya.echo.dsl.EchoHostServices
import dev.brahmkshatriya.echo.dsl.EchoImageProcessor
import dev.brahmkshatriya.echo.dsl.EchoLogger
import dev.brahmkshatriya.echo.dsl.EchoMessages
import dev.brahmkshatriya.echo.dsl.EchoNativeDriver
import dev.brahmkshatriya.echo.dsl.EchoRuntimeInstance
import dev.brahmkshatriya.echo.dsl.EchoSettingCodec
import dev.brahmkshatriya.echo.dsl.EchoStorage
import dev.brahmkshatriya.echo.dsl.EchoWebView
import dev.brahmkshatriya.echo.dsl.ExtensionDefinition
import dev.brahmkshatriya.echo.dsl.NonInteractiveEchoCliSession
import dev.brahmkshatriya.echo.dsl.UnsupportedEchoFiles
import dev.brahmkshatriya.echo.dsl.UnsupportedEchoImageProcessor
import dev.brahmkshatriya.echo.dsl.UnsupportedEchoNativeDriver
import dev.brahmkshatriya.echo.manifest.EchoCrossExtensionPermission
import dev.brahmkshatriya.echo.manifest.EchoExtensionPermissions
import dev.brahmkshatriya.echo.models.Account
import dev.brahmkshatriya.echo.models.AuthResult
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.EncodedImage
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.ExtensionInfo
import dev.brahmkshatriya.echo.models.ImageEncodeOptions
import dev.brahmkshatriya.echo.models.NetworkState
import dev.brahmkshatriya.echo.models.PlatformKind
import dev.brahmkshatriya.echo.models.RuntimeTier
import dev.brahmkshatriya.echo.models.WebViewResult
import dev.brahmkshatriya.echo.models.WebViewTask
import dev.brahmkshatriya.echo.models.asException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile

/**
 * DSL scope matching Gradle's `permissions { ... }` block for enforcing sandbox permissions
 * inside [EchoTestRuntime].
 *
 * - **Network:** [http], [webSocket] (enforced), plus [tcp] and [udp] (Gradle DSL parity)
 * - **Browser, IPC & Host:** [webView], [extensions], [nativeDriver], [files]
 *
 * @see EchoTestConfig.permissions
 */
@EchoDsl
public class EchoTestPermissionsScope internal constructor() {
    private val httpHosts = mutableListOf<String>()
    private val webSocketHosts = mutableListOf<String>()
    private val tcpEndpoints = mutableListOf<String>()
    private val udpEndpoints = mutableListOf<String>()
    private val webViewHosts = mutableListOf<String>()
    private var crossExtEnabled: Boolean = false
    private val crossExtIds = mutableListOf<String>()
    private var nativeDriverEnabled: Boolean = false
    private var filesEnabled: Boolean = false

    /** Allows HTTP/HTTPS requests matching any of [hosts] (exact host, `"*.domain"`, or `"*"`). */
    public fun http(vararg hosts: String) {
        httpHosts += hosts
    }

    /** Allows WebSocket connections matching any of [hosts]. */
    public fun webSocket(vararg hosts: String) {
        webSocketHosts += hosts
    }

    /** Declares allowed TCP endpoints for Gradle DSL parity (not enforced on raw sockets in [EchoTestRuntime][dev.brahmkshatriya.echo.testing.EchoTestRuntime]). */
    public fun tcp(vararg endpoints: String) {
        tcpEndpoints += endpoints
    }

    /** Declares allowed UDP endpoints for Gradle DSL parity (not enforced on raw sockets in [EchoTestRuntime][dev.brahmkshatriya.echo.testing.EchoTestRuntime]). */
    public fun udp(vararg endpoints: String) {
        udpEndpoints += endpoints
    }

    /** Allows [EchoWebView][dev.brahmkshatriya.echo.dsl.EchoWebView] navigation and cookie capture matching any of [hosts]. */
    public fun webView(vararg hosts: String) {
        webViewHosts += hosts
    }

    /** Grants cross-extension invocation access (restricted to [ids] when non-empty). */
    public fun extensions(vararg ids: String) {
        crossExtEnabled = true
        crossExtIds += ids
    }

    /** Grants or denies access to this package's bundled platform native driver. */
    public fun nativeDriver(enabled: Boolean = true) {
        nativeDriverEnabled = enabled
    }

    /** Grants or denies access to user-selected local files and folders via [EchoFiles]. */
    public fun files(enabled: Boolean = true) {
        filesEnabled = enabled
    }

    internal fun build(): EchoExtensionPermissions = EchoExtensionPermissions(
        http = httpHosts.distinct(),
        webSocket = webSocketHosts.distinct(),
        tcp = tcpEndpoints.distinct(),
        udp = udpEndpoints.distinct(),
        webView = webViewHosts.distinct(),
        extensions = EchoCrossExtensionPermission(
            enabled = crossExtEnabled,
            ids = crossExtIds.distinct(),
        ),
        nativeDriver = nativeDriverEnabled,
        files = filesEnabled,
    )
}

internal data class SiblingExtensionRegistration(
    val id: String,
    val name: String,
    val definition: ExtensionDefinition,
    val configure: EchoTestConfig.() -> Unit,
)

internal data class SeededTestAccount(
    val account: Account,
    val secrets: Map<String, String>,
    val active: Boolean,
)

/**
 * Configuration DSL for [EchoTestRuntime], used by [test] and [createTestRuntime].
 *
 * - **Metadata & state:** [id], [packageId], [name], [version], [echoVersion], [platform], [runtime], [networkState], [printLogs]
 * - **Permissions:** [permissions] (mirrors Gradle `permissions { ... }`)
 * - **Pre-seeded data:** [setting] / [settings], [account], [storageFile] / [packageStorageFile]
 * - **Overrides:** [http], [httpInterceptor], [webView], [cliSession], [driver], [files]
 * - **Cross-extension:** [siblingExtension] (reachable via `EchoServices.extensions`)
 *
 * See [test] and [createTestRuntime] for usage examples.
 *
 * @see test
 * @see createTestRuntime
 * @see EchoTestRuntime
 */
@EchoDsl
public class EchoTestConfig internal constructor() {
    /** Extension ID reported in [ExtensionInfo.id][dev.brahmkshatriya.echo.models.ExtensionInfo.id]. */
    public var id: String = "test-extension"

    /** Package ID reported in [ExtensionInfo.packageId][dev.brahmkshatriya.echo.models.ExtensionInfo.packageId]. */
    public var packageId: String = "dev.brahmkshatriya.echo.test"

    /** Display name reported in [ExtensionInfo.name][dev.brahmkshatriya.echo.models.ExtensionInfo.name]. */
    public var name: String = "Test Extension"

    /** Version reported in [ExtensionInfo.version][dev.brahmkshatriya.echo.models.ExtensionInfo.version]. */
    public var version: String = "1.0.0"

    /** Host Echo version reported in [ExtensionInfo.echoVersion][dev.brahmkshatriya.echo.models.ExtensionInfo.echoVersion]. */
    public var echoVersion: String = "0.0.1"

    /** Platform reported in [ExtensionInfo.platform][dev.brahmkshatriya.echo.models.ExtensionInfo.platform]. */
    public var platform: PlatformKind = PlatformKind.Linux

    /** Runtime tier reported in [ExtensionInfo.runtime][dev.brahmkshatriya.echo.models.ExtensionInfo.runtime]. */
    public var runtime: RuntimeTier = RuntimeTier.Wasm

    /** Initial network connectivity state reported via `EchoScope.network`. */
    public var networkState: NetworkState = NetworkState.Unmetered

    /** When `true`, prints every `log.debug/info/warn/error` entry to standard output as well as recording it. */
    public var printLogs: Boolean = false

    /**
     * Optional Wasm sandbox permission policy enforced on HTTP, WebView, and cross-extension calls.
     *
     * When `null` (default), all host services are unrestricted; configure via
     * [permissions][dev.brahmkshatriya.echo.testing.EchoTestConfig.permissions] to verify a Wasm
     * extension respects its declared sandbox permissions.
     */
    public var permissions: EchoExtensionPermissions? = null

    internal val initialSettings = linkedMapOf<String, String>()
    internal val initialAccounts = mutableListOf<SeededTestAccount>()
    internal val initialStorageFiles =
        linkedMapOf<Pair<EchoStorage.StorageArea, String>, ByteArray>()
    internal val initialPackageStorageFiles =
        linkedMapOf<Pair<EchoStorage.StorageArea, String>, ByteArray>()
    internal var customHttpHandler: (suspend (EchoTestHttpRequest) -> EchoTestHttpResponse)? = null
    internal var httpInterceptorFn: (
    suspend (EchoTestHttpRequest, proceed: suspend (EchoTestHttpRequest) -> EchoTestHttpResponse) -> EchoTestHttpResponse
    )? = null
    internal var customWebViewHandler: (suspend (WebViewTask) -> WebViewResult)? = null
    internal var customCliSession: EchoCliSession? = null
    internal var customDriver: EchoNativeDriver? = null
    internal var customFiles: EchoFiles? = null
    internal var customImageProcessor: EchoImageProcessor? = null
    internal val siblings = mutableListOf<SiblingExtensionRegistration>()

    /**
     * Configures sandbox permissions enforced by this test runtime ([EchoTestPermissionsScope]).
     *
     * ```kotlin
     * permissions {
     *     http("api.example.com", "*.cdn.example.com")
     *     files()
     * }
     * ```
     */
    public fun permissions(block: EchoTestPermissionsScope.() -> Unit) {
        permissions = EchoTestPermissionsScope().apply(block).build()
    }

    /** Seeds an initial raw string setting value before extension instantiation. */
    public fun setting(key: String, value: String) {
        initialSettings[key] = EchoSettingCodec.encodeString(value)
    }

    /** Seeds an initial boolean setting value before extension instantiation. */
    public fun setting(key: String, value: Boolean) {
        initialSettings[key] = EchoSettingCodec.encodeBoolean(value)
    }

    /** Seeds an initial integer setting value before extension instantiation. */
    public fun setting(key: String, value: Int) {
        initialSettings[key] = EchoSettingCodec.encodeInt(value)
    }

    /** Seeds an initial multi-choice string-set setting value before extension instantiation. */
    public fun setting(key: String, value: Set<String>) {
        initialSettings[key] = EchoSettingCodec.encodeStringSet(value)
    }

    /** Seeds multiple initial raw setting values at once. */
    public fun settings(values: Map<String, String>) {
        initialSettings.putAll(values)
    }

    /** Seeds an account and its encrypted [secrets] in [EchoTestRuntime.accounts] before instantiation. */
    public fun account(
        account: Account,
        secrets: Map<String, String> = emptyMap(),
        active: Boolean = initialAccounts.none { it.active },
    ) {
        initialAccounts += SeededTestAccount(account, secrets.toMap(), active)
    }

    /** Seeds an initial UTF-8 text file in [EchoTestRuntime.storage][dev.brahmkshatriya.echo.testing.EchoTestRuntime.storage]. */
    public fun storageFile(area: EchoStorage.StorageArea, path: String, content: String) {
        initialStorageFiles[area to path] = content.encodeToByteArray()
    }

    /** Seeds an initial UTF-8 text file in [EchoStorage.StorageArea.Persistent] of [EchoTestRuntime.storage]. */
    public fun storageFile(path: String, content: String) {
        storageFile(EchoStorage.StorageArea.Persistent, path, content)
    }

    /** Seeds an initial binary file in [EchoTestRuntime.storage][dev.brahmkshatriya.echo.testing.EchoTestRuntime.storage]. */
    public fun storageFile(area: EchoStorage.StorageArea, path: String, content: ByteArray) {
        initialStorageFiles[area to path] = content.copyOf()
    }

    /** Seeds an initial binary file in [EchoStorage.StorageArea.Persistent] of [EchoTestRuntime.storage]. */
    public fun storageFile(path: String, content: ByteArray) {
        storageFile(EchoStorage.StorageArea.Persistent, path, content)
    }

    /** Seeds an initial UTF-8 text file in [EchoTestRuntime.packageStorage][dev.brahmkshatriya.echo.testing.EchoTestRuntime.packageStorage]. */
    public fun packageStorageFile(area: EchoStorage.StorageArea, path: String, content: String) {
        initialPackageStorageFiles[area to path] = content.encodeToByteArray()
    }

    /** Seeds an initial UTF-8 text file in [EchoStorage.StorageArea.Persistent] of [EchoTestRuntime.packageStorage]. */
    public fun packageStorageFile(path: String, content: String) {
        packageStorageFile(EchoStorage.StorageArea.Persistent, path, content)
    }

    /** Seeds an initial binary file in [EchoTestRuntime.packageStorage][dev.brahmkshatriya.echo.testing.EchoTestRuntime.packageStorage]. */
    public fun packageStorageFile(area: EchoStorage.StorageArea, path: String, content: ByteArray) {
        initialPackageStorageFiles[area to path] = content.copyOf()
    }

    /** Seeds an initial binary file in [EchoStorage.StorageArea.Persistent] of [EchoTestRuntime.packageStorage]. */
    public fun packageStorageFile(path: String, content: ByteArray) {
        packageStorageFile(EchoStorage.StorageArea.Persistent, path, content)
    }

    /**
     * Replaces the default live HTTP transport with a custom [handler].
     *
     * Permission checks (when [permissions][dev.brahmkshatriya.echo.testing.EchoTestConfig.permissions] is configured)
     * and request recording in [EchoTestRuntime.httpRequests][dev.brahmkshatriya.echo.testing.EchoTestRuntime.httpRequests] still run automatically
     * before [handler] is invoked.
     *
     * ```kotlin
     * http { request ->
     *     when {
     *         request.url.endsWith("/me") ->
     *             jsonResponse("""{"id":"u1","name":"Tester"}""")
     *         else -> textResponse("Not Found", statusCode = 404)
     *     }
     * }
     * ```
     */
    public fun http(handler: suspend (EchoTestHttpRequest) -> EchoTestHttpResponse) {
        customHttpHandler = handler
    }

    /**
     * Wraps the underlying HTTP transport (live Ktor HTTP or custom [http][dev.brahmkshatriya.echo.testing.EchoTestConfig.http] handler) with an
     * [interceptor] that may return stubbed responses or delegate to `proceed(request)`.
     *
     * ```kotlin
     * httpInterceptor { request, proceed ->
     *     if (request.url.contains("/me")) {
     *         jsonResponse("""{"error":"unauthorized"}""", 401)
     *     } else {
     *         proceed(request)
     *     }
     * }
     * ```
     */
    public fun httpInterceptor(
        interceptor: suspend (
            request: EchoTestHttpRequest,
            proceed: suspend (EchoTestHttpRequest) -> EchoTestHttpResponse,
        ) -> EchoTestHttpResponse,
    ) {
        httpInterceptorFn = interceptor
    }

    /**
     * Configures a custom [EchoWebView][dev.brahmkshatriya.echo.dsl.EchoWebView] handler for testing WebView login or scraping flows.
     *
     * ```kotlin
     * webView { task ->
     *     val cookie = WebCookie(name = "sid", value = "test-cookie")
     *     WebViewResult(
     *         finalUrl = "https://example.com/home",
     *         cookies = mapOf(task.url to listOf(cookie)),
     *     )
     * }
     * ```
     */
    public fun webView(handler: suspend (WebViewTask) -> WebViewResult) {
        customWebViewHandler = handler
    }

    /** Configures an [EchoCliSession] for testing interactive extension `cli { ... }` commands. */
    public fun cliSession(session: EchoCliSession) {
        customCliSession = session
    }

    /** Configures a custom [EchoNativeDriver] for testing native-driver extensions. */
    public fun driver(nativeDriver: EchoNativeDriver) {
        customDriver = nativeDriver
    }

    /** Configures a binary CBOR [EchoNativeDriver] handler lambda for testing native-driver calls. */
    public fun driver(
        platformKey: String? = "test",
        handler: suspend (method: String, payload: ByteArray) -> ByteArray,
    ) {
        customDriver = object : EchoNativeDriver {
            override val isAvailable: Boolean = true
            override val platformKey: String? = platformKey

            override suspend fun call(method: String, payload: ByteArray): ByteArray =
                handler(method, payload)
        }
    }

    /** Configures a custom [EchoFiles] implementation for testing local file extensions. */
    public fun files(service: EchoFiles) {
        customFiles = service
    }

    /** Configures a custom [EchoImageProcessor] implementation for testing image re-encoding. */
    public fun imageProcessor(processor: EchoImageProcessor) {
        customImageProcessor = processor
    }

    /** Configures an [EchoImageProcessor] handler lambda for testing image re-encoding calls. */
    public fun imageProcessor(
        handler: suspend (bytes: ByteArray, options: ImageEncodeOptions) -> EncodedImage,
    ) {
        customImageProcessor = object : EchoImageProcessor {
            override suspend fun reencode(
                bytes: ByteArray,
                options: ImageEncodeOptions,
            ): EncodedImage = handler(bytes, options)
        }
    }

    /**
     * Registers a sibling extension reachable through `EchoServices.extensions` during the test.
     *
     * ```kotlin
     * val lyricsExtension = extension {
     *     lyrics { forTrack { t, _ -> listOf(Lyrics("l-1", t.title)).toFeedPage() } }
     * }
     * siblingExtension(id = "lyrics_ext", definition = lyricsExtension)
     * ```
     */
    public fun siblingExtension(
        id: String,
        definition: ExtensionDefinition,
        name: String = id,
        configure: EchoTestConfig.() -> Unit = {},
    ) {
        siblings += SiblingExtensionRegistration(
            id = id,
            name = name,
            definition = definition,
            configure = configure,
        )
    }
}

internal class TestRuntimeRecorder(
    initialSettings: Map<String, String>,
) {
    private val settingsLock = Mutex()
    private val recordsLock = Mutex()
    private val settingsMap = LinkedHashMap(initialSettings)
    private val requestsList = mutableListOf<EchoTestHttpRequest>()
    private val logsList = mutableListOf<EchoTestLog>()
    private val messagesList = mutableListOf<EchoTestMessage>()
    private val eventsList = mutableListOf<ExtensionEvent>()

    @Volatile
    var settingsSnapshot: Map<String, String> = initialSettings.toMap()
        private set

    @Volatile
    var requestsSnapshot: List<EchoTestHttpRequest> = emptyList()
        private set

    @Volatile
    var logsSnapshot: List<EchoTestLog> = emptyList()
        private set

    @Volatile
    var messagesSnapshot: List<EchoTestMessage> = emptyList()
        private set

    @Volatile
    var eventsSnapshot: List<ExtensionEvent> = emptyList()
        private set

    suspend fun writeSetting(key: String, encodedValue: String?) {
        settingsLock.withLock {
            if (encodedValue == null) {
                settingsMap.remove(key)
            } else {
                settingsMap[key] = encodedValue
            }
            settingsSnapshot = settingsMap.toMap()
        }
    }

    suspend fun recordRequest(request: EchoTestHttpRequest) {
        recordsLock.withLock {
            requestsList += request
            requestsSnapshot = requestsList.toList()
        }
    }

    suspend fun recordLog(entry: EchoTestLog) {
        recordsLock.withLock {
            logsList += entry
            logsSnapshot = logsList.toList()
        }
    }

    suspend fun recordMessage(message: EchoTestMessage) {
        recordsLock.withLock {
            messagesList += message
            messagesSnapshot = messagesList.toList()
        }
    }

    suspend fun recordEvent(event: ExtensionEvent) {
        recordsLock.withLock {
            eventsList += event
            eventsSnapshot = eventsList.toList()
        }
    }
}

/**
 * Self-contained working Echo host runtime for testing an [ExtensionDefinition] without launching
 * the Echo application.
 *
 * Runs in-process without Wasm compilation, CBOR bridge framing, memory/CPU limits, or idle
 * hibernation (run `./gradlew echoCheck` and `./gradlew echoTest` to verify full Wasm behavior).
 * Standalone `HttpClient { engine { proxy = ... } }` instances bypass test HTTP mocks and
 * `permissions { http(...) }`; use `http` for unit-testable HTTP requests.
 *
 * Create with [createTestRuntime] (and close via `use { ... }`) or run a managed test block with
 * [test].
 *
 * @see test
 * @see createTestRuntime
 * @see EchoTestConfig
 */
public class EchoTestRuntime internal constructor(
    /** Instantiated extension runtime ready for `start()` and capability calls. */
    public val extension: EchoRuntimeInstance,
    /** Metadata identifying this test extension instance. */
    public val info: ExtensionInfo,
    /** Working sandboxed extension storage. */
    public val storage: EchoTestStorage,
    /** Working package-shared storage. */
    public val packageStorage: EchoTestStorage,
    /** Working extension account manager and per-account secret store. */
    public val accounts: EchoTestAccounts,
    private val recorder: TestRuntimeRecorder,
    private val httpTransport: EchoTestHttpTransport,
    private val siblingRuntimes: List<EchoTestRuntime>,
) : AutoCloseable {
    /** Snapshot of all outgoing [EchoTestHttpRequest][dev.brahmkshatriya.echo.testing.EchoTestHttpRequest]s executed so far. */
    public val httpRequests: List<EchoTestHttpRequest>
        get() = recorder.requestsSnapshot

    /** Snapshot of all structured log entries written via `EchoScope.log`. */
    public val logs: List<EchoTestLog>
        get() = recorder.logsSnapshot

    /** Snapshot of all user messages shown via `EchoScope.messages`. */
    public val messages: List<EchoTestMessage>
        get() = recorder.messagesSnapshot

    /** Snapshot of all pushed events emitted via `EchoScope.events`. */
    public val events: List<ExtensionEvent>
        get() = recorder.eventsSnapshot

    /** Snapshot of the current persisted raw settings map. */
    public val settings: Map<String, String>
        get() = recorder.settingsSnapshot

    /**
     * Simulates the user updating setting [key] to [encodedValue] (persisting the value and
     * invoking registered `SettingProperty.onChange` and `settings.onChange` listeners), or
     * removing [key] when `null` (reverting `.value` to its default and invoking
     * `SettingProperty.onChange(default)` and `settings.onChange(key, null)`).
     */
    public suspend fun setSetting(key: String, encodedValue: String?) {
        recorder.writeSetting(key, encodedValue)
        extension.applySettingSnapshotUpdate(key, encodedValue)
    }

    /** Updates the simulated host connectivity state observed by `EchoScope.network`. */
    public fun setNetworkState(state: NetworkState) {
        extension.updateNetworkState(state)
    }

    /**
     * Persists accounts and secrets from [result] into [accounts] and notifies
     * `auth { onAccountChanged }`, mirroring Echo's real host login flow.
     */
    public suspend fun applyAuthResult(result: AuthResult) {
        accounts.applyAuthResult(result)
    }

    override fun close() {
        siblingRuntimes.forEach { sibling ->
            try {
                sibling.close()
            } catch (_: Throwable) {
            }
        }
        try {
            httpTransport.close()
        } catch (_: Throwable) {
        }
    }

    public companion object {
        /**
         * Instantiates [definition] inside a working [EchoTestRuntime][dev.brahmkshatriya.echo.testing.EchoTestRuntime] configured by [configure].
         */
        public fun create(
            definition: ExtensionDefinition,
            configure: EchoTestConfig.() -> Unit = {},
        ): EchoTestRuntime {
            val cfg = EchoTestConfig().apply(configure)
            val info = ExtensionInfo(
                id = cfg.id,
                packageId = cfg.packageId,
                name = cfg.name,
                version = cfg.version,
                echoVersion = cfg.echoVersion,
                platform = cfg.platform,
                runtime = cfg.runtime,
            )

            val perms = cfg.permissions

            val storage = EchoTestStorage().apply {
                cfg.initialStorageFiles.forEach { [key, bytes] -> seedBytes(key.first, key.second, bytes) }
            }
            val packageStorage = EchoTestStorage().apply {
                cfg.initialPackageStorageFiles.forEach { [key, bytes] -> seedBytes(key.first, key.second, bytes) }
            }
            var instantiatedRef: EchoRuntimeInstance? = null
            val accounts = EchoTestAccounts(
                onActiveAccountChanged = { account, secrets ->
                    instantiatedRef?.notifyAccountChanged(account, secrets)
                },
            ).apply {
                cfg.initialAccounts.forEach { seeded ->
                    seedAccount(seeded.account, seeded.secrets, seeded.active)
                }
            }

            val recorder = TestRuntimeRecorder(cfg.initialSettings)

            val httpTransport = EchoTestHttpTransport(
                extensionId = info.id,
                permissions = perms,
                recordRequest = recorder::recordRequest,
                customHttpHandler = cfg.customHttpHandler,
                httpInterceptor = cfg.httpInterceptorFn,
            )

            val logger = object : EchoLogger {
                private suspend fun record(
                    level: EchoTestLogLevel,
                    message: String,
                    cause: String? = null
                ) {
                    recorder.recordLog(EchoTestLog(level, message, cause))
                    if (cfg.printLogs) {
                        val suffix = cause?.let { " ($it)" }.orEmpty()
                        println("[${info.id}/${level.name.uppercase()}] $message$suffix")
                    }
                }

                override suspend fun debug(message: String) =
                    record(EchoTestLogLevel.Debug, message)

                override suspend fun info(message: String) = record(EchoTestLogLevel.Info, message)
                override suspend fun warn(message: String) = record(EchoTestLogLevel.Warn, message)
                override suspend fun error(message: String, cause: String?) =
                    record(EchoTestLogLevel.Error, message, cause)
            }

            val messages = object : EchoMessages {
                override suspend fun show(text: String) {
                    recorder.recordMessage(EchoTestMessage(text))
                }

                override suspend fun show(
                    text: String,
                    actionLabel: String,
                    onAction: suspend () -> Unit
                ) {
                    recorder.recordMessage(EchoTestMessage(text, actionLabel, onAction))
                }
            }

            val events = EchoEventEmitter { event ->
                recorder.recordEvent(event)
            }

            val webView = createTestWebView(info.id, perms, cfg.customWebViewHandler)

            val siblingRuntimes = mutableListOf<EchoTestRuntime>()
            val siblingInstances = linkedMapOf<String, EchoRuntimeInstance>()
            try {
                for ([id, name, definition, configure] in cfg.siblings) {
                    val siblingRuntime = create(definition) {
                        this.id = id
                        this.name = name
                        packageId = cfg.packageId
                        version = cfg.version
                        echoVersion = cfg.echoVersion
                        platform = cfg.platform
                        runtime = cfg.runtime
                        apply(configure)
                    }
                    siblingRuntimes += siblingRuntime
                    siblingInstances[id] = siblingRuntime.extension
                }

                val extensionsService = EchoTestExtensions(
                    callerId = info.id,
                    permissions = perms,
                    siblings = siblingInstances,
                )

                val driverService = EchoTestNativeDriverGuard(
                    extensionId = info.id,
                    permissions = perms,
                    delegate = cfg.customDriver ?: UnsupportedEchoNativeDriver,
                )
                val filesService = EchoTestFilesGuard(
                    extensionId = info.id,
                    permissions = perms,
                    delegate = cfg.customFiles ?: UnsupportedEchoFiles,
                )

                val services = EchoHostServices(
                    info = info,
                    http = httpTransport.client,
                    storage = storage,
                    accounts = accounts,
                    messages = messages,
                    webView = webView,
                    extensions = extensionsService,
                    initialNetworkState = cfg.networkState,
                    log = logger,
                    events = events,
                    packageStorage = packageStorage,
                    initialSettings = recorder.settingsSnapshot,
                    writeSetting = { key, encodedValue ->
                        recorder.writeSetting(key, encodedValue)
                    },
                    driver = driverService,
                    cliSession = cfg.customCliSession ?: NonInteractiveEchoCliSession,
                    files = filesService,
                    imageProcessor = cfg.customImageProcessor ?: UnsupportedEchoImageProcessor,
                )

                val instance = definition.instantiate(services)
                instantiatedRef = instance
                return EchoTestRuntime(
                    extension = instance,
                    info = info,
                    storage = storage,
                    packageStorage = packageStorage,
                    accounts = accounts,
                    recorder = recorder,
                    httpTransport = httpTransport,
                    siblingRuntimes = siblingRuntimes,
                )
            } catch (error: Throwable) {
                siblingRuntimes.forEach { sibling ->
                    try {
                        sibling.close()
                    } catch (_: Throwable) {
                    }
                }
                try {
                    httpTransport.close()
                } catch (_: Throwable) {
                }
                throw error
            }
        }
    }
}

/**
 * Instantiates this [ExtensionDefinition] inside a working [EchoTestRuntime] configured via [EchoTestConfig].
 * Close via `use { ... }` when done, or prefer [test] for automatic `start()`/`stop()` and cleanup.
 *
 * ```kotlin
 * val myExtension = extension {
 *     home { feed { page { _, _ -> emptyList<FeedItem>().toFeedPage() } } }
 * }
 * myExtension.createTestRuntime {
 *     id = "my_ext"
 *     setting("region", "US")
 * }.use { runtime ->
 *     runtime.extension.start()
 *     val tabs = runtime.extension.homeTabs()
 *     val page = runtime.extension.homePage(tabs.firstOrNull())
 *     runtime.extension.stop()
 * }
 * ```
 *
 * @see test
 * @see EchoTestConfig
 * @see EchoTestRuntime
 */
public fun ExtensionDefinition.createTestRuntime(
    configure: EchoTestConfig.() -> Unit = {},
): EchoTestRuntime = EchoTestRuntime.create(this, configure)

/**
 * Runs [block] against this [ExtensionDefinition] inside a managed [EchoTestRuntime], closing
 * resources automatically when done (and invoking `start()` / `stop()` when [start] is `true`).
 *
 * ```kotlin
 * val myExtension = extension {
 *     home {
 *         feed {
 *             page { _, _ ->
 *                 val song = track("t-1", "Midnight")
 *                 listOf(listOf(song).toSection("top", "Top")).toFeedPage()
 *             }
 *         }
 *     }
 *     tracks {
 *         load { it.copy(streamables = listOf(Streamable("mp3", quality = 320))) }
 *         stream { t, s -> "https://cdn.example.com/${t.id}/${s.id}.mp3".toStreamMedia() }
 *     }
 * }
 *
 * myExtension.test(
 *     start = true,
 *     configure = {
 *         id = "my_ext"
 *         permissions { http("api.example.com") }
 *     },
 * ) {
 *     val home = extension.homePage()
 *     val track = home.items.extractTracks().first()
 *     val loaded = extension.loadTrack(track)
 *     val media = extension.resolveStream(loaded, loaded.streamables.first())
 *     require(media is StreamMedia.Http)
 * }
 * ```
 *
 * @see createTestRuntime
 * @see EchoTestConfig
 * @see EchoTestRuntime
 */
public suspend fun ExtensionDefinition.test(
    start: Boolean = false,
    configure: EchoTestConfig.() -> Unit = {},
    block: suspend EchoTestRuntime.() -> Unit,
) {
    createTestRuntime(configure).use { runtime ->
        var started = false
        var primaryFailure: Throwable? = null
        try {
            if (start) {
                runtime.extension.start()
                started = true
                runtime.accounts.current()?.let { active ->
                    runtime.extension.notifyAccountChanged(active, runtime.accounts.getSecrets(active.id))
                }
            }
            runtime.block()
        } catch (t: Throwable) {
            primaryFailure = t
            throw t
        } finally {
            if (started) {
                stopExtensionSafely(runtime, primaryFailure)
            }
        }
    }
}

private fun createTestWebView(
    extensionId: String,
    perms: EchoExtensionPermissions?,
    customHandler: (suspend (WebViewTask) -> WebViewResult)?,
): EchoWebView = object : EchoWebView {
    override suspend fun run(task: WebViewTask): WebViewResult {
        if (perms != null) {
            EchoTestPermissions.checkWebViewUrl(extensionId, perms, task.url)
            task.captureCookieUrls.forEach { cookieUrl ->
                EchoTestPermissions.checkWebViewUrl(extensionId, perms, cookieUrl)
            }
        }
        val handler = customHandler
            ?: throw EchoError.NotSupported.asException(
                "WebView is not configured in EchoTestRuntime; configure `webView { task -> ... }` to test WebView flows.",
            )
        val result = handler(task)
        if (perms == null) return result
        EchoTestPermissions.checkWebViewUrl(extensionId, perms, result.finalUrl)
        val filteredCookies = result.cookies.filterKeys { cookieUrl ->
            EchoTestPermissions.isWebViewUrlAllowed(perms, cookieUrl)
        }
        return if (filteredCookies.size == result.cookies.size) {
            result
        } else {
            result.copy(cookies = filteredCookies)
        }
    }
}

private suspend fun stopExtensionSafely(runtime: EchoTestRuntime, primaryFailure: Throwable?) {
    withContext(NonCancellable) {
        try {
            runtime.extension.stop()
        } catch (stopError: Throwable) {
            primaryFailure?.addSuppressed(stopError) ?: throw stopError
        }
    }
}
