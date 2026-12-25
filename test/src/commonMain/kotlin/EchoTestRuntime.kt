package dev.brahmkshatriya.echo.testing

import dev.brahmkshatriya.echo.EchoDsl
import dev.brahmkshatriya.echo.dsl.EchoEventEmitter
import dev.brahmkshatriya.echo.dsl.EchoHostServices
import dev.brahmkshatriya.echo.dsl.EchoLogger
import dev.brahmkshatriya.echo.dsl.EchoMessages
import dev.brahmkshatriya.echo.dsl.EchoRuntimeInstance
import dev.brahmkshatriya.echo.dsl.EchoSettingCodec
import dev.brahmkshatriya.echo.dsl.EchoStorage
import dev.brahmkshatriya.echo.dsl.EchoWebView
import dev.brahmkshatriya.echo.dsl.ExtensionDefinition
import dev.brahmkshatriya.echo.manifest.EchoCrossExtensionPermission
import dev.brahmkshatriya.echo.manifest.EchoExtensionPermissions
import dev.brahmkshatriya.echo.manifest.EchoSharedPermissions
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.ExtensionInfo
import dev.brahmkshatriya.echo.models.NetworkState
import dev.brahmkshatriya.echo.models.PlatformKind
import dev.brahmkshatriya.echo.models.RuntimeTier
import dev.brahmkshatriya.echo.models.StandardFeedItem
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
 * inside [EchoTestRuntime][dev.brahmkshatriya.echo.testing.EchoTestRuntime].
 *
 * ### Available permissions inside `permissions { ... }`
 * - **Network:** [http][dev.brahmkshatriya.echo.testing.EchoTestPermissionsScope.http], [webSocket][dev.brahmkshatriya.echo.testing.EchoTestPermissionsScope.webSocket] (enforced), plus [tcp][dev.brahmkshatriya.echo.testing.EchoTestPermissionsScope.tcp] and [udp][dev.brahmkshatriya.echo.testing.EchoTestPermissionsScope.udp] (accepted for Gradle DSL parity; raw sockets are not intercepted by [EchoTestRuntime][dev.brahmkshatriya.echo.testing.EchoTestRuntime])
 * - **Storage & secrets:** [storage][dev.brahmkshatriya.echo.testing.EchoTestPermissionsScope.storage], [credentials][dev.brahmkshatriya.echo.testing.EchoTestPermissionsScope.credentials]
 * - **Browser & IPC:** [webView][dev.brahmkshatriya.echo.testing.EchoTestPermissionsScope.webView], [extensions][dev.brahmkshatriya.echo.testing.EchoTestPermissionsScope.extensions]
 */
@EchoDsl
public class EchoTestPermissionsScope internal constructor() {
    private val httpHosts = mutableListOf<String>()
    private val webSocketHosts = mutableListOf<String>()
    private val tcpEndpoints = mutableListOf<String>()
    private val udpEndpoints = mutableListOf<String>()
    private val webViewHosts = mutableListOf<String>()
    private var storageEnabled: Boolean = false
    private var credentialsEnabled: Boolean = false
    private var crossExtEnabled: Boolean = false
    private val crossExtIds = mutableListOf<String>()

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

    /** Grants sandboxed [EchoStorage][dev.brahmkshatriya.echo.dsl.EchoStorage] access. */
    public fun storage() {
        storageEnabled = true
    }

    /** Grants [dev.brahmkshatriya.echo.dsl.EchoCredentials] access. */
    public fun credentials() {
        credentialsEnabled = true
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

    internal fun build(): EchoExtensionPermissions = EchoExtensionPermissions(
        http = httpHosts.distinct(),
        webSocket = webSocketHosts.distinct(),
        tcp = tcpEndpoints.distinct(),
        udp = udpEndpoints.distinct(),
        storage = storageEnabled,
        credentials = credentialsEnabled,
        webView = webViewHosts.distinct(),
        extensions = EchoCrossExtensionPermission(
            enabled = crossExtEnabled,
            ids = crossExtIds.distinct(),
        ),
    )
}

internal data class SiblingExtensionRegistration(
    val id: String,
    val name: String,
    val definition: ExtensionDefinition,
    val configure: EchoTestConfig.() -> Unit,
)

/**
 * Configuration DSL for [EchoTestRuntime][dev.brahmkshatriya.echo.testing.EchoTestRuntime], used by [ExtensionDefinition.test][dev.brahmkshatriya.echo.testing.test] and
 * [ExtensionDefinition.createTestRuntime][dev.brahmkshatriya.echo.testing.createTestRuntime].
 *
 * ### Available options inside `configure = { ... }` (all optional)
 * - **Metadata & state:** [id][dev.brahmkshatriya.echo.testing.EchoTestConfig.id], [packageId][dev.brahmkshatriya.echo.testing.EchoTestConfig.packageId], [name][dev.brahmkshatriya.echo.testing.EchoTestConfig.name], [version][dev.brahmkshatriya.echo.testing.EchoTestConfig.version], [platform][dev.brahmkshatriya.echo.testing.EchoTestConfig.platform], [runtime][dev.brahmkshatriya.echo.testing.EchoTestConfig.runtime], [networkState][dev.brahmkshatriya.echo.testing.EchoTestConfig.networkState], [printLogs][dev.brahmkshatriya.echo.testing.EchoTestConfig.printLogs]
 * - **Permissions:** [permissions][dev.brahmkshatriya.echo.testing.EchoTestConfig.permissions] (mirrors Gradle `permissions { ... }`), [sharedPermissions][dev.brahmkshatriya.echo.testing.EchoTestConfig.sharedPermissions]
 * - **Pre-seeded data:** [setting][dev.brahmkshatriya.echo.testing.EchoTestConfig.setting] / [settings][dev.brahmkshatriya.echo.testing.EchoTestConfig.settings], [credential][dev.brahmkshatriya.echo.testing.EchoTestConfig.credential] / [packageCredential][dev.brahmkshatriya.echo.testing.EchoTestConfig.packageCredential], [storageFile][dev.brahmkshatriya.echo.testing.EchoTestConfig.storageFile] / [packageStorageFile][dev.brahmkshatriya.echo.testing.EchoTestConfig.packageStorageFile]
 * - **Network & WebView:** [http][dev.brahmkshatriya.echo.testing.EchoTestConfig.http] (replace live Ktor HTTP), [httpInterceptor][dev.brahmkshatriya.echo.testing.EchoTestConfig.httpInterceptor] (wrap live HTTP), [webView][dev.brahmkshatriya.echo.testing.EchoTestConfig.webView]
 * - **Cross-extension:** [siblingExtension][dev.brahmkshatriya.echo.testing.EchoTestConfig.siblingExtension] (reachable via `EchoScope.extensions`)
 *
 * ```kotlin
 * myExtension.test(
 *     start = true,
 *     configure = {
 *         id = "my_ext"
 *         setting("page_size", 20)
 *         permissions {
 *             http("api.example.com")
 *             storage()
 *             credentials()
 *         }
 *     },
 * ) {
 *     val page = extension.homePage()
 *     assertTrue(page.items.isNotEmpty())
 * }
 * ```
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
     * Optional Wasm sandbox permission policy enforced on HTTP, storage, credentials, WebView, and cross-extension calls.
     *
     * When `null` (default), all host services are unrestricted (matching native extensions and
     * allowing tests to focus on extension logic); configure via [permissions][dev.brahmkshatriya.echo.testing.EchoTestConfig.permissions]
     * to verify a Wasm extension respects its declared sandbox permissions.
     */
    public var permissions: EchoExtensionPermissions? = null

    /** Optional Wasm shared package permission policy enforced on `packageStorage` and `packageCredentials`. */
    public var sharedPermissions: EchoSharedPermissions? = null

    internal val initialSettings = linkedMapOf<String, String>()
    internal val initialCredentials = linkedMapOf<String, String>()
    internal val initialPackageCredentials = linkedMapOf<String, String>()
    internal val initialStorageFiles =
        linkedMapOf<Pair<EchoStorage.StorageArea, String>, ByteArray>()
    internal val initialPackageStorageFiles =
        linkedMapOf<Pair<EchoStorage.StorageArea, String>, ByteArray>()
    internal var customHttpHandler: (suspend (EchoTestHttpRequest) -> EchoTestHttpResponse)? = null
    internal var httpInterceptorFn: (
    suspend (EchoTestHttpRequest, proceed: suspend (EchoTestHttpRequest) -> EchoTestHttpResponse) -> EchoTestHttpResponse
    )? = null
    internal var customWebViewHandler: (suspend (WebViewTask) -> WebViewResult)? = null
    internal val siblings = mutableListOf<SiblingExtensionRegistration>()

    /**
     * Configures sandbox permissions enforced by this test runtime.
     *
     * - **Available inside:** [http][dev.brahmkshatriya.echo.testing.EchoTestPermissionsScope.http], [webSocket][dev.brahmkshatriya.echo.testing.EchoTestPermissionsScope.webSocket],
     *   [tcp][dev.brahmkshatriya.echo.testing.EchoTestPermissionsScope.tcp], [udp][dev.brahmkshatriya.echo.testing.EchoTestPermissionsScope.udp],
     *   [storage][dev.brahmkshatriya.echo.testing.EchoTestPermissionsScope.storage], [credentials][dev.brahmkshatriya.echo.testing.EchoTestPermissionsScope.credentials],
     *   [webView][dev.brahmkshatriya.echo.testing.EchoTestPermissionsScope.webView], [extensions][dev.brahmkshatriya.echo.testing.EchoTestPermissionsScope.extensions]
     *
     * ```kotlin
     * permissions {
     *     http("api.example.com", "*.cdn.example.com")
     *     storage()
     *     credentials()
     * }
     * ```
     */
    public fun permissions(block: EchoTestPermissionsScope.() -> Unit) {
        permissions = EchoTestPermissionsScope().apply(block).build()
    }

    /** Configures package-shared storage/credentials permissions enforced by this test runtime. */
    public fun sharedPermissions(storage: Boolean = false, credentials: Boolean = false) {
        sharedPermissions = EchoSharedPermissions(storage = storage, credentials = credentials)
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

    /** Seeds an initial secret in extension-scoped [EchoTestRuntime.credentials][dev.brahmkshatriya.echo.testing.EchoTestRuntime.credentials]. */
    public fun credential(key: String, value: String) {
        initialCredentials[key] = value
    }

    /** Seeds an initial secret in package-scoped [EchoTestRuntime.packageCredentials][dev.brahmkshatriya.echo.testing.EchoTestRuntime.packageCredentials]. */
    public fun packageCredential(key: String, value: String) {
        initialPackageCredentials[key] = value
    }

    /** Seeds an initial UTF-8 text file in [EchoTestRuntime.storage][dev.brahmkshatriya.echo.testing.EchoTestRuntime.storage]. */
    public fun storageFile(area: EchoStorage.StorageArea, path: String, content: String) {
        initialStorageFiles[area to path] = content.encodeToByteArray()
    }

    /** Seeds an initial binary file in [EchoTestRuntime.storage][dev.brahmkshatriya.echo.testing.EchoTestRuntime.storage]. */
    public fun storageFile(area: EchoStorage.StorageArea, path: String, content: ByteArray) {
        initialStorageFiles[area to path] = content.copyOf()
    }

    /** Seeds an initial UTF-8 text file in [EchoTestRuntime.packageStorage][dev.brahmkshatriya.echo.testing.EchoTestRuntime.packageStorage]. */
    public fun packageStorageFile(area: EchoStorage.StorageArea, path: String, content: String) {
        initialPackageStorageFiles[area to path] = content.encodeToByteArray()
    }

    /** Seeds an initial binary file in [EchoTestRuntime.packageStorage][dev.brahmkshatriya.echo.testing.EchoTestRuntime.packageStorage]. */
    public fun packageStorageFile(area: EchoStorage.StorageArea, path: String, content: ByteArray) {
        initialPackageStorageFiles[area to path] = content.copyOf()
    }

    /**
     * Replaces the default live HTTP transport with a custom [handler].
     *
     * Permission checks (when [permissions][dev.brahmkshatriya.echo.testing.EchoTestConfig.permissions] is configured), host-bound `credential` header
     * injection, and request recording in [EchoTestRuntime.httpRequests][dev.brahmkshatriya.echo.testing.EchoTestRuntime.httpRequests] still run automatically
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

    /**
     * Registers a sibling extension reachable through `EchoScope.extensions` during the test.
     *
     * ```kotlin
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

/**
 * Self-contained working Echo host runtime for testing an [ExtensionDefinition][dev.brahmkshatriya.echo.dsl.ExtensionDefinition] without launching
 * the Echo application.
 *
 * Create an instance with [ExtensionDefinition.createTestRuntime][dev.brahmkshatriya.echo.testing.createTestRuntime] or run a scoped test with
 * [ExtensionDefinition.test][dev.brahmkshatriya.echo.testing.test]. Always close instances created with `createTestRuntime` via `use { ... }`
 * (or [close][dev.brahmkshatriya.echo.testing.EchoTestRuntime.close]) so any underlying HTTP client resources are released cleanly.
 */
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

public class EchoTestRuntime internal constructor(
    /** Instantiated extension runtime ready for `start()` and capability calls. */
    public val extension: EchoRuntimeInstance<StandardFeedItem>,
    /** Metadata identifying this test extension instance. */
    public val info: ExtensionInfo,
    /** Working sandboxed extension storage. */
    public val storage: EchoTestStorage,
    /** Working package-shared storage. */
    public val packageStorage: EchoTestStorage,
    /** Working extension credential vault (including `bindHttpHeader` HTTP injection). */
    public val credentials: EchoTestCredentials,
    /** Working package-shared credential vault. */
    public val packageCredentials: EchoTestCredentials,
    private val recorder: TestRuntimeRecorder,
    private val httpTransport: EchoTestHttpTransport,
    private val siblingRuntimes: List<EchoTestRuntime>,
) : AutoCloseable {
    /** Snapshot of all outgoing [EchoTestHttpRequest][dev.brahmkshatriya.echo.testing.EchoTestHttpRequest]s executed so far (including injected credential headers). */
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
     * invoking registered `SettingProperty.onChange` listeners), or removing [key] when `null`
     * (reverting `.value` to its default without invoking `onChange`).
     */
    public suspend fun setSetting(key: String, encodedValue: String?) {
        recorder.writeSetting(key, encodedValue)
        extension.applySettingSnapshotUpdate(key, encodedValue)
    }

    /** Updates the simulated host connectivity state observed by `EchoScope.network`. */
    public fun setNetworkState(state: NetworkState) {
        extension.updateNetworkState(state)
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
            val sharedPerms = cfg.sharedPermissions

            val storage = EchoTestStorage(
                checkAllowed = { perms?.let { EchoTestPermissions.checkStorage(info.id, it) } },
            ).apply {
                cfg.initialStorageFiles.forEach { (key, bytes) -> seedBytes(key.first, key.second, bytes) }
            }
            val packageStorage = EchoTestStorage(
                checkAllowed = { sharedPerms?.let { EchoTestPermissions.checkSharedStorage(info.id, it) } },
            ).apply {
                cfg.initialPackageStorageFiles.forEach { (key, bytes) -> seedBytes(key.first, key.second, bytes) }
            }
            val credentials = EchoTestCredentials(
                checkAllowed = { perms?.let { EchoTestPermissions.checkCredentials(info.id, it) } },
            ).apply {
                cfg.initialCredentials.forEach { (k, v) -> seedSecret(k, v) }
            }
            val packageCredentials = EchoTestCredentials(
                checkAllowed = { sharedPerms?.let { EchoTestPermissions.checkSharedCredentials(info.id, it) } },
            ).apply {
                cfg.initialPackageCredentials.forEach { (k, v) -> seedSecret(k, v) }
            }

            val recorder = TestRuntimeRecorder(cfg.initialSettings)

            val httpTransport = EchoTestHttpTransport(
                extensionId = info.id,
                permissions = perms,
                credentials = credentials,
                packageCredentials = packageCredentials,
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
            val siblingInstances = linkedMapOf<String, EchoRuntimeInstance<StandardFeedItem>>()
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

                val services = EchoHostServices(
                    info = info,
                    http = httpTransport.client,
                    storage = storage,
                    credentials = credentials,
                    messages = messages,
                    webView = webView,
                    extensions = extensionsService,
                    initialNetworkState = cfg.networkState,
                    log = logger,
                    events = events,
                    packageStorage = if (sharedPerms == null || sharedPerms.storage) packageStorage else null,
                    packageCredentials = if (sharedPerms == null || sharedPerms.credentials) packageCredentials else null,
                    initialSettings = recorder.settingsSnapshot,
                    writeSetting = { key, encodedValue ->
                        recorder.writeSetting(key, encodedValue)
                    },
                )

                val instance = definition.instantiate(services)
                return EchoTestRuntime(
                    extension = instance,
                    info = info,
                    storage = storage,
                    packageStorage = packageStorage,
                    credentials = credentials,
                    packageCredentials = packageCredentials,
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
 * Instantiates this [ExtensionDefinition][dev.brahmkshatriya.echo.dsl.ExtensionDefinition] inside a working [EchoTestRuntime][dev.brahmkshatriya.echo.testing.EchoTestRuntime].
 *
 * Close the returned runtime via `use { ... }` when done (or use [ExtensionDefinition.test][dev.brahmkshatriya.echo.testing.test] for
 * automatic `start()` / `stop()` and cleanup).
 *
 * ### Available inside `configure = { ... }` ([EchoTestConfig][dev.brahmkshatriya.echo.testing.EchoTestConfig])
 * - **Permissions:** [permissions][dev.brahmkshatriya.echo.testing.EchoTestConfig.permissions], [sharedPermissions][dev.brahmkshatriya.echo.testing.EchoTestConfig.sharedPermissions]
 * - **Seeded state:** [setting][dev.brahmkshatriya.echo.testing.EchoTestConfig.setting], [credential][dev.brahmkshatriya.echo.testing.EchoTestConfig.credential], [storageFile][dev.brahmkshatriya.echo.testing.EchoTestConfig.storageFile], [networkState][dev.brahmkshatriya.echo.testing.EchoTestConfig.networkState]
 * - **Overrides:** [http][dev.brahmkshatriya.echo.testing.EchoTestConfig.http], [httpInterceptor][dev.brahmkshatriya.echo.testing.EchoTestConfig.httpInterceptor], [webView][dev.brahmkshatriya.echo.testing.EchoTestConfig.webView], [siblingExtension][dev.brahmkshatriya.echo.testing.EchoTestConfig.siblingExtension]
 *
 * ```kotlin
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
 */
public fun ExtensionDefinition.createTestRuntime(
    configure: EchoTestConfig.() -> Unit = {},
): EchoTestRuntime = EchoTestRuntime.create(this, configure)

/**
 * Runs [block] against this [ExtensionDefinition][dev.brahmkshatriya.echo.dsl.ExtensionDefinition] inside a managed [EchoTestRuntime][dev.brahmkshatriya.echo.testing.EchoTestRuntime], closing
 * resources automatically when [block] completes.
 *
 * When [start] is `true`, calls `extension.start()` before [block] and `extension.stop()` in a
 * `finally` block afterward.
 *
 * ### Available inside `configure = { ... }` ([EchoTestConfig][dev.brahmkshatriya.echo.testing.EchoTestConfig])
 * - **Permissions:** [permissions][dev.brahmkshatriya.echo.testing.EchoTestConfig.permissions], [sharedPermissions][dev.brahmkshatriya.echo.testing.EchoTestConfig.sharedPermissions]
 * - **Seeded state:** [setting][dev.brahmkshatriya.echo.testing.EchoTestConfig.setting], [credential][dev.brahmkshatriya.echo.testing.EchoTestConfig.credential], [storageFile][dev.brahmkshatriya.echo.testing.EchoTestConfig.storageFile], [networkState][dev.brahmkshatriya.echo.testing.EchoTestConfig.networkState]
 * - **Overrides:** [http][dev.brahmkshatriya.echo.testing.EchoTestConfig.http], [httpInterceptor][dev.brahmkshatriya.echo.testing.EchoTestConfig.httpInterceptor], [webView][dev.brahmkshatriya.echo.testing.EchoTestConfig.webView], [siblingExtension][dev.brahmkshatriya.echo.testing.EchoTestConfig.siblingExtension]
 * - **Live runtime handles inside `block`:** [extension][dev.brahmkshatriya.echo.testing.EchoTestRuntime.extension], [storage][dev.brahmkshatriya.echo.testing.EchoTestRuntime.storage], [credentials][dev.brahmkshatriya.echo.testing.EchoTestRuntime.credentials], [httpRequests][dev.brahmkshatriya.echo.testing.EchoTestRuntime.httpRequests], [logs][dev.brahmkshatriya.echo.testing.EchoTestRuntime.logs], [messages][dev.brahmkshatriya.echo.testing.EchoTestRuntime.messages], [events][dev.brahmkshatriya.echo.testing.EchoTestRuntime.events], [setSetting][dev.brahmkshatriya.echo.testing.EchoTestRuntime.setSetting]
 *
 * ```kotlin
 * @Test
 * fun homeAndStreamsWork() = runTest {
 *     myExtension.test(start = true) {
 *         val home = extension.homePage()
 *         val track = home.items
 *             .filterIsInstance<StandardFeedItem.Section>()
 *             .flatMap { it.items }
 *             .filterIsInstance<Track>()
 *             .first()
 *         val loaded = extension.loadTrack(track)
 *         val stream = loaded.streamables.first()
 *         val media = extension.resolveStream(loaded, stream)
 *         assertTrue(media is StreamMedia.Http)
 *     }
 * }
 * ```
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
            if (primaryFailure != null) {
                primaryFailure.addSuppressed(stopError)
            } else {
                throw stopError
            }
        }
    }
}
