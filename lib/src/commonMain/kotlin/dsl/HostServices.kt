package dev.brahmkshatriya.echo.dsl

import dev.brahmkshatriya.echo.EchoDsl
import dev.brahmkshatriya.echo.models.Album
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.ChoiceOption
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.ExtensionInfo
import dev.brahmkshatriya.echo.models.FeedPage
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.Lyrics
import dev.brahmkshatriya.echo.models.NetworkState
import dev.brahmkshatriya.echo.models.Playlist
import dev.brahmkshatriya.echo.models.QuickSearchItem
import dev.brahmkshatriya.echo.models.RemoteExtensionInfo
import dev.brahmkshatriya.echo.models.StandardFeedItem
import dev.brahmkshatriya.echo.models.StreamMedia
import dev.brahmkshatriya.echo.models.Streamable
import dev.brahmkshatriya.echo.models.Tab
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.models.WebViewResult
import dev.brahmkshatriya.echo.models.WebViewTask
import io.ktor.client.HttpClient
import io.ktor.http.HttpMessageBuilder
import kotlinx.serialization.Serializable
import kotlin.properties.ReadOnlyProperty

/**
 * Internal HTTP/WebSocket request header interpreted and stripped host-side to inject a
 * host-bound secret registered with [EchoCredentials.bindHttpHeader][dev.brahmkshatriya.echo.dsl.EchoCredentials.bindHttpHeader].
 *
 * Prefer calling [credential][dev.brahmkshatriya.echo.dsl.credential] inside Ktor request builders
 * instead of setting this header manually.
 */
public const val ECHO_CREDENTIAL_HEADER: String = "X-Wasmtime-Credential"

/**
 * Attaches a host-bound credential registered via
 * [EchoCredentials.bindHttpHeader][dev.brahmkshatriya.echo.dsl.EchoCredentials.bindHttpHeader] to this Ktor HTTP or WebSocket request.
 *
 * The Echo host resolves [name] (or `"package:<name>"` for bindings registered on
 * [EchoScope.packageCredentials][dev.brahmkshatriya.echo.dsl.EchoScope.packageCredentials]), verifies the target host against `allowedHosts`,
 * strips the marker header, and injects the bound secret header before dispatching the request.
 *
 * Calling [credential][dev.brahmkshatriya.echo.dsl.credential] replaces any previous [ECHO_CREDENTIAL_HEADER][dev.brahmkshatriya.echo.dsl.ECHO_CREDENTIAL_HEADER]
 * on the same request (at most one binding per request via this helper). Always invoke it on requests
 * sent through [EchoScope.http][dev.brahmkshatriya.echo.dsl.EchoScope.http] (or a client derived via `http.config { ... }`); a standalone
 * `HttpClient` on Native does not install Echo's credential interceptor and would send the marker header raw.
 *
 * ```kotlin
 * val resp = http.get("https://api.example.com/v1/me") {
 *     credential("api_token")
 * }
 * ```
 *
 * @param name Logical binding name passed to [EchoCredentials.bindHttpHeader][dev.brahmkshatriya.echo.dsl.EchoCredentials.bindHttpHeader] (or `"package:<name>"`).
 */
public fun HttpMessageBuilder.credential(name: String) {
    headers.remove(ECHO_CREDENTIAL_HEADER)
    headers.append(ECHO_CREDENTIAL_HEADER, name)
}

/**
 * Live handle to a user-configurable preference declared on [SettingsScope][dev.brahmkshatriya.echo.dsl.SettingsScope].
 *
 * Reading [value][dev.brahmkshatriya.echo.dsl.SettingProperty.value] returns the latest persisted value synchronously (hydrated before the
 * `extension { ... }` block executes, so it is readable even before `onStart`), while
 * [set][dev.brahmkshatriya.echo.dsl.SettingProperty.set] persists the preference and notifies registered
 * [onChange][dev.brahmkshatriya.echo.dsl.SettingProperty.onChange] listeners.
 *
 * @param T Preference value type (`Boolean`, `Int`, `String`, or `Set<String>`).
 * @see SettingsScope
 */
public interface SettingProperty<T> {
    /** Unique setting key declared in [SettingsScope][dev.brahmkshatriya.echo.dsl.SettingsScope]. */
    public val key: String

    /** Current setting value (or the declared default when unset or unparseable). */
    public val value: T

    /**
     * Programmatically updates this setting and persists the new value host-side.
     *
     * Always persists and invokes registered [onChange][dev.brahmkshatriya.echo.dsl.SettingProperty.onChange] listeners, even if [value] equals the
     * current value.
     *
     * @param value New setting value.
     */
    public suspend fun set(value: T)

    /**
     * Registers a listener invoked whenever the user (or [set][dev.brahmkshatriya.echo.dsl.SettingProperty.set]) updates this setting.
     *
     * Multiple listeners accumulate in registration order and remain active for the lifetime of
     * the extension instance (cannot be unregistered). Does not fire on initial hydration before
     * `onStart` or when a setting is cleared (`null`).
     *
     * @param listener Suspending callback receiving the updated value.
     */
    public fun onChange(listener: suspend (T) -> Unit)
}

/**
 * Declarative settings builder exposed via [EchoScope.settings][dev.brahmkshatriya.echo.dsl.EchoScope.settings].
 *
 * Declare settings directly inside `extension { ... }` using property delegation; Echo serializes
 * the schema to render native settings UI on every platform. Controls register eagerly as soon as
 * the builder method is called (even if the returned delegate is not bound with `by`), and their
 * [SettingProperty.value][dev.brahmkshatriya.echo.dsl.SettingProperty.value] is already hydrated from persisted values before `onStart`.
 *
 * ### Available controls
 * - [switch][dev.brahmkshatriya.echo.dsl.SettingsScope.switch]: boolean toggle (`SettingProperty<Boolean>`)
 * - [text][dev.brahmkshatriya.echo.dsl.SettingsScope.text]: text or masked password/token input (`SettingProperty<String>`)
 * - [slider][dev.brahmkshatriya.echo.dsl.SettingsScope.slider]: integer slider over an `IntRange` (`SettingProperty<Int>`)
 * - [choice][dev.brahmkshatriya.echo.dsl.SettingsScope.choice]: single-selection dropdown/radio list (`SettingProperty<String>`)
 * - [multiChoice][dev.brahmkshatriya.echo.dsl.SettingsScope.multiChoice]: multi-selection checklist (`SettingProperty<Set<String>>`)
 * - [action][dev.brahmkshatriya.echo.dsl.SettingsScope.action]: clickable button row (e.g., "Clear Cache")
 * - [category][dev.brahmkshatriya.echo.dsl.SettingsScope.category]: collapsible/grouped section of child settings
 *
 * ```kotlin
 * val hq by settings.switch("hq", "High Quality Audio", default = true)
 * val region by settings.choice(
 *     key = "region",
 *     title = "Storefront Region",
 *     options = listOf(
 *         ChoiceOption("US", "United States"),
 *         ChoiceOption("JP", "Japan"),
 *     ),
 *     default = "US",
 * )
 *
 * // Read any setting synchronously via `.value`:
 * val preferHq = hq.value
 * ```
 *
 * Value setting keys (`switch`/`text`/`slider`/`choice`/`multiChoice`) must be non-blank and
 * unique among value settings; [action][dev.brahmkshatriya.echo.dsl.SettingsScope.action] keys must be non-blank and unique among actions. Keep
 * all value, action, and [category][dev.brahmkshatriya.echo.dsl.SettingsScope.category] keys distinct across the extension.
 */
@EchoDsl
public interface SettingsScope {
    /**
     * Declares a boolean toggle switch preference.
     *
     * @param key Unique preference key.
     * @param title User-visible setting title.
     * @param default Initial value when unset.
     * @param summary Optional subtitle shown beneath [title].
     * @return Property delegate yielding a [SettingProperty][dev.brahmkshatriya.echo.dsl.SettingProperty]`<Boolean>`.
     */
    public fun switch(
        key: String,
        title: String,
        default: Boolean = false,
        summary: String? = null,
    ): ReadOnlyProperty<Any?, SettingProperty<Boolean>>

    /**
     * Declares a text input preference.
     *
     * @param key Unique preference key.
     * @param title User-visible setting title.
     * @param default Initial string value when unset.
     * @param hint Optional placeholder shown when empty.
     * @param secret When `true`, masks entered text as a password/token in UI.
     * @param summary Optional subtitle shown beneath [title].
     * @return Property delegate yielding a [SettingProperty][dev.brahmkshatriya.echo.dsl.SettingProperty]`<String>`.
     */
    public fun text(
        key: String,
        title: String,
        default: String = "",
        hint: String? = null,
        secret: Boolean = false,
        summary: String? = null,
    ): ReadOnlyProperty<Any?, SettingProperty<String>>

    /**
     * Declares an integer slider preference bounded by `range`.
     *
     * ```kotlin
     * val pageSize by settings.slider(
     *     key = "page_size",
     *     title = "Page Size",
     *     range = 10..50,
     *     step = 5,
     *     default = 20,
     * )
     * ```
     *
     * @param key Unique preference key.
     * @param title User-visible setting title.
     * @param range Inclusive minimum and maximum values (must be non-empty).
     * @param step Increment between discrete slider steps (must be positive).
     * @param default Initial value (defaults to `range.first`).
     * @param summary Optional subtitle shown beneath [title].
     * @return Property delegate yielding a [SettingProperty][dev.brahmkshatriya.echo.dsl.SettingProperty]`<Int>`.
     */
    public fun slider(
        key: String,
        title: String,
        range: IntRange,
        step: Int = 1,
        default: Int = range.first,
        summary: String? = null,
    ): ReadOnlyProperty<Any?, SettingProperty<Int>>

    /**
     * Declares a single-choice option picker.
     *
     * ```kotlin
     * val quality by settings.choice(
     *     key = "quality",
     *     title = "Audio Quality",
     *     options = listOf(
     *         ChoiceOption("high", "High (320k)"),
     *         ChoiceOption("low", "Low (128k)"),
     *     ),
     *     default = "high",
     * )
     * ```
     *
     * @param key Unique preference key.
     * @param title User-visible setting title.
     * @param options Non-empty list of selectable [ChoiceOption][dev.brahmkshatriya.echo.models.ChoiceOption] items.
     * @param default Initial [ChoiceOption.value][dev.brahmkshatriya.echo.models.ChoiceOption.value] when unset (defaults to `options.first().value`).
     * @param summary Optional subtitle shown beneath [title].
     * @return Property delegate yielding a [SettingProperty][dev.brahmkshatriya.echo.dsl.SettingProperty]`<String>`.
     */
    public fun choice(
        key: String,
        title: String,
        options: List<ChoiceOption>,
        default: String = options.firstOrNull()?.value.orEmpty(),
        summary: String? = null,
    ): ReadOnlyProperty<Any?, SettingProperty<String>>

    /**
     * Declares a multi-choice checkbox preference.
     *
     * ```kotlin
     * val hidden by settings.multiChoice(
     *     key = "hidden_types",
     *     title = "Hide Content Types",
     *     options = listOf(
     *         ChoiceOption("reposts", "Reposts"),
     *         ChoiceOption("snippets", "Previews"),
     *     ),
     * )
     * ```
     *
     * @param key Unique preference key.
     * @param title User-visible setting title.
     * @param options List of selectable [ChoiceOption][dev.brahmkshatriya.echo.models.ChoiceOption] items.
     * @param default Initially selected [ChoiceOption.value][dev.brahmkshatriya.echo.models.ChoiceOption.value] entries.
     * @param summary Optional subtitle shown beneath [title].
     * @return Property delegate yielding a [SettingProperty][dev.brahmkshatriya.echo.dsl.SettingProperty]`<Set<String>>`.
     */
    public fun multiChoice(
        key: String,
        title: String,
        options: List<ChoiceOption>,
        default: Set<String> = emptySet(),
        summary: String? = null,
    ): ReadOnlyProperty<Any?, SettingProperty<Set<String>>>

    /**
     * Declares a host-populated multi-select list of installed Echo extensions.
     *
     * ```kotlin
     * val disabled by settings.extensionPicker(
     *     key = "disabled_extensions",
     *     title = "Disable for Extensions",
     *     contentOnly = true,
     * )
     * ```
     *
     * @param key Unique preference key.
     * @param title User-visible setting title.
     * @param requiredCapabilities Optional capability filter; when non-empty, only extensions advertising at least one of these capabilities are shown.
     * @param contentOnly When `true` and [requiredCapabilities] is empty, limits the list to music/content extensions.
     * @param excludeSelf When `true`, omits this extension from the selectable list.
     * @param default Initially selected extension IDs.
     * @param summary Optional subtitle shown beneath [title].
     * @return Property delegate yielding a [SettingProperty][dev.brahmkshatriya.echo.dsl.SettingProperty]`<Set<String>>` of selected extension IDs.
     */
    public fun extensionPicker(
        key: String,
        title: String,
        requiredCapabilities: Set<Capability> = emptySet(),
        contentOnly: Boolean = true,
        excludeSelf: Boolean = true,
        default: Set<String> = emptySet(),
        summary: String? = null,
    ): ReadOnlyProperty<Any?, SettingProperty<Set<String>>>

    /**
     * Declares a clickable button row inside the extension settings screen (e.g., "Clear Cache").
     *
     * ```kotlin
     * settings.action("clear_cache", "Clear Cache") {
     *     storage.delete(EchoStorage.StorageArea.Cache, "home.json")
     *     messages.show("Cache cleared")
     * }
     * ```
     *
     * @param key Unique action key.
     * @param title User-visible button label.
     * @param summary Optional subtitle shown beneath [title].
     * @param onClick Suspending callback invoked when the user taps the setting row.
     */
    public fun action(
        key: String,
        title: String,
        summary: String? = null,
        onClick: suspend () -> Unit,
    )

    /**
     * Groups nested preferences and actions under a named category section and returns the result
     * of [block] (so callers can return grouped setting handles without `lateinit var`).
     *
     * ```kotlin
     * val lossless = settings.category("playback", "Playback") {
     *     val lossless by switch("lossless", "Lossless", default = true)
     *     lossless
     * }
     * ```
     *
     * @param key Unique category identifier.
     * @param title Category header title.
     * @param summary Optional category description.
     * @param block Builder block registering child settings.
     */
    public fun <T> category(
        key: String,
        title: String,
        summary: String? = null,
        block: SettingsScope.() -> T,
    ): T

    /**
     * Registers a listener invoked whenever any setting value changes (host-pushed or updated via
     * [SettingProperty.set][dev.brahmkshatriya.echo.dsl.SettingProperty.set]).
     *
     * Repeated calls accumulate and run in registration order.
     *
     * @param listener Suspending callback receiving the changed setting `key` and its new encoded value (`null` if reset to default).
     */
    public fun onChange(listener: suspend (key: String, encodedValue: String?) -> Unit)
}

/**
 * Sandboxed host-managed file storage exposed via [EchoScope.storage][dev.brahmkshatriya.echo.dsl.EchoScope.storage] (and optionally shared
 * package-wide via [EchoScope.packageStorage][dev.brahmkshatriya.echo.dsl.EchoScope.packageStorage]).
 *
 * In Wasm extensions, requires Gradle `permissions { storage() }` (or `sharedPermissions { storage() }` for package storage); native extensions do not declare permissions.
 * Use relative POSIX-style paths (for example `"state/cursor.json"`); path traversal outside the
 * extension sandbox is rejected host-side.
 *
 * ```kotlin
 * val cache = EchoStorage.StorageArea.Cache
 * storage.writeText(cache, "home.json", rawJson)
 * val cached = storage.readText(cache, "home.json")
 * ```
 *
 * @see dev.brahmkshatriya.echo.dsl.EchoStorage.StorageArea
 */
public interface EchoStorage {
    /**
     * Reads raw bytes stored at [path] in [area], returning `null` if missing or if [path] is a directory.
     *
     * Paths must be non-blank, relative (no leading `/` or `..` segments, no NUL characters; `\` is normalized to `/`).
     *
     * @param area Storage lifecycle scope ([StorageArea][dev.brahmkshatriya.echo.dsl.EchoStorage.StorageArea]).
     * @param path Sandbox-relative file path.
     * @return File contents, or `null` if missing or not a regular file.
     */
    public suspend fun readBytes(area: StorageArea, path: String): ByteArray?

    /**
     * Writes (creating parent directories if needed, or overwriting) [bytes] at [path] inside [area].
     *
     * Paths must be non-blank and relative (no leading `/` or `..` segments, no NUL characters).
     *
     * @param area Storage lifecycle scope ([StorageArea][dev.brahmkshatriya.echo.dsl.EchoStorage.StorageArea]).
     * @param path Sandbox-relative file path.
     * @param bytes Payload bytes to persist.
     */
    public suspend fun writeBytes(area: StorageArea, path: String, bytes: ByteArray)

    /**
     * Deletes the file or directory (recursively) at [path] in [area] if present.
     *
     * @param area Storage lifecycle scope ([StorageArea][dev.brahmkshatriya.echo.dsl.EchoStorage.StorageArea]).
     * @param path Sandbox-relative file or directory path.
     * @return `true` if a file or directory existed and was deleted, `false` otherwise.
     */
    public suspend fun delete(area: StorageArea, path: String): Boolean

    /**
     * Lists sorted immediate child entry names (both files and subdirectories, non-recursive,
     * without the [dir] prefix) inside [dir] within [area].
     *
     * Returns an empty list if [dir] does not exist or refers to a regular file. When [dir] is
     * non-empty, prepend `"$dir/"` before passing an entry name back to [readBytes][dev.brahmkshatriya.echo.dsl.EchoStorage.readBytes] or [delete][dev.brahmkshatriya.echo.dsl.EchoStorage.delete].
     *
     * @param area Storage lifecycle scope ([StorageArea][dev.brahmkshatriya.echo.dsl.EchoStorage.StorageArea]).
     * @param dir Relative directory prefix (or `""` for the area root).
     * @return Sorted immediate child names inside [dir].
     */
    public suspend fun list(area: StorageArea, dir: String = ""): List<String>

    /**
     * Convenience wrapper decoding UTF-8 text from [readBytes][dev.brahmkshatriya.echo.dsl.EchoStorage.readBytes].
     *
     * @param area Storage lifecycle scope ([StorageArea][dev.brahmkshatriya.echo.dsl.EchoStorage.StorageArea]).
     * @param path Sandbox-relative file path.
     * @return Decoded UTF-8 string, or `null` if missing.
     */
    public suspend fun readText(area: StorageArea, path: String): String? =
        readBytes(area, path)?.decodeToString()

    /**
     * Convenience wrapper encoding [text] as UTF-8 via [writeBytes][dev.brahmkshatriya.echo.dsl.EchoStorage.writeBytes].
     *
     * @param area Storage lifecycle scope ([StorageArea][dev.brahmkshatriya.echo.dsl.EchoStorage.StorageArea]).
     * @param path Sandbox-relative file path.
     * @param text UTF-8 string content to store.
     */
    public suspend fun writeText(area: StorageArea, path: String, text: String): Unit =
        writeBytes(area, path, text.encodeToByteArray())

    /**
     * Storage persistence buckets managed by the Echo host.
     */
    @Serializable
    public enum class StorageArea {
        /** Durable data preserved across app restarts and extension updates (do not store raw secrets here; use [EchoCredentials][dev.brahmkshatriya.echo.dsl.EchoCredentials]). */
        Persistent,
        /** Recreated/evictable cache directory (suitable for parsed indexes, thumbnails, or API response caches). */
        Cache,
        /** Short-lived scratch files that may be cleared on host restart. */
        Temporary,
    }
}

/**
 * Encrypted host-backed secret store exposed via [EchoScope.credentials][dev.brahmkshatriya.echo.dsl.EchoScope.credentials] (and optionally shared
 * package-wide via [EchoScope.packageCredentials][dev.brahmkshatriya.echo.dsl.EchoScope.packageCredentials]).
 *
 * In Wasm extensions, requires Gradle `permissions { credentials() }` (or `sharedPermissions { credentials() }` for
 * package credentials); native extensions do not declare permissions. Backed by platform keystores/keyrings (`libsecret` / DPAPI / Keychain /
 * Android Keystore).
 *
 * Prefer [bindHttpHeader][dev.brahmkshatriya.echo.dsl.EchoCredentials.bindHttpHeader] for API tokens and `Authorization` headers so secrets stay inside the
 * host process rather than crossing the bridge on every HTTP call:
 *
 * ```kotlin
 * credentials.bindHttpHeader(
 *     name = "api_token",
 *     headerName = "Authorization",
 *     headerValue = "OAuth $token",
 *     allowedHosts = listOf("api.example.com"),
 * )
 * val resp = http.get("https://api.example.com/me") {
 *     credential("api_token")
 * }
 * ```
 */
public interface EchoCredentials {
    /**
     * Reads a previously stored secret under [key], or `null` if unset.
     *
     * @param key Secret identifier within the extension vault namespace.
     * @return Decrypted secret string, or `null`.
     */
    public suspend fun get(key: String): String?

    /**
     * Stores or overwrites secret [value] under [key] in the encrypted vault.
     *
     * @param key Secret identifier within the extension vault namespace.
     * @param value Sensitive value to encrypt and persist.
     */
    public suspend fun put(key: String, value: String)

    /**
     * Removes any stored secret or HTTP header binding registered under [key].
     *
     * @param key Secret or header binding identifier to delete.
     */
    public suspend fun remove(key: String)

    /**
     * Registers an HTTP/WebSocket header credential handled host-side (for example an `Authorization` header).
     *
     * Future Ktor requests on [EchoScope.http][dev.brahmkshatriya.echo.dsl.EchoScope.http] calling [credential][dev.brahmkshatriya.echo.dsl.credential]`(name)` (or
     * `credential("package:$name")` when bound on [EchoScope.packageCredentials][dev.brahmkshatriya.echo.dsl.EchoScope.packageCredentials]) will inject
     * [headerName]: [headerValue] only when the request host matches [allowedHosts].
     *
     * @param name Logical binding name passed to [credential][dev.brahmkshatriya.echo.dsl.credential].
     * @param headerName HTTP header name to inject (for example `"Authorization"`).
     * @param headerValue HTTP header value kept encrypted in the host vault.
     * @param allowedHosts Host allowlist patterns permitted to receive this credential header
     * (exact hosts, `"*.domain"`, or `"*"`).
     */
    public suspend fun bindHttpHeader(
        name: String,
        headerName: String,
        headerValue: String,
        allowedHosts: List<String>,
    )
}

/**
 * User-visible notification/toast surface exposed via [EchoScope.messages][dev.brahmkshatriya.echo.dsl.EchoScope.messages].
 *
 * ```kotlin
 * // Informational message:
 * messages.show("Cache cleared")
 *
 * // Actionable message with a button callback:
 * messages.show(text = "Removed from queue", actionLabel = "Undo") {
 *     api.undoLastAction()
 * }
 * ```
 */
public interface EchoMessages {
    /**
     * Displays a brief informational banner or snackbar message in the Echo host UI.
     *
     * @param text User-visible message text.
     */
    public suspend fun show(text: String)

    /**
     * Displays a banner or snackbar message with an interactive action button in the Echo host UI.
     *
     * @param text User-visible message text.
     * @param actionLabel Button label shown beside [text].
     * @param onAction Suspending callback invoked if the user taps the action button.
     */
    public suspend fun show(
        text: String,
        actionLabel: String,
        onAction: suspend () -> Unit,
    )
}

/**
 * Current host connectivity state exposed via [EchoScope.network][dev.brahmkshatriya.echo.dsl.EchoScope.network].
 */
public interface EchoNetwork {
    /** Latest [NetworkState][dev.brahmkshatriya.echo.models.NetworkState] observed by the Echo host. */
    public val state: NetworkState
}

/**
 * Structured host logger exposed via [EchoScope.log][dev.brahmkshatriya.echo.dsl.EchoScope.log], tagged with the extension ID.
 */
public interface EchoLogger {
    /** Logs a verbose diagnostic message. */
    public suspend fun debug(message: String)

    /** Logs an informational lifecycle/progress message. */
    public suspend fun info(message: String)

    /** Logs a recoverable anomaly or deprecation warning. */
    public suspend fun warn(message: String)

    /**
     * Logs an error message with an optional diagnostic [cause] summary.
     *
     * @param message Human-readable failure summary.
     * @param cause Optional formatted exception message or stack trace text.
     */
    public suspend fun error(message: String, cause: String? = null)
}

/**
 * Host WebView automation/login runner exposed via [EchoScope.webView][dev.brahmkshatriya.echo.dsl.EchoScope.webView].
 *
 * In Wasm extensions, requires target hosts to be declared in Gradle `permissions { webView(...) }` (not applicable to native extensions).
 *
 * ```kotlin
 * val result = webView.run(
 *     WebViewTask(
 *         url = "https://example.com/challenge",
 *         interactive = false,
 *         evaluateJsOnStop = "window.__TOKEN__",
 *     ),
 * )
 * val token = result.jsResult
 * ```
 *
 * @see dev.brahmkshatriya.echo.models.WebViewTask
 * @see dev.brahmkshatriya.echo.models.WebViewResult
 */
public interface EchoWebView {
    /**
     * Executes [task] in a foreground interactive or hidden background browser WebView and returns
     * captured URL, cookies, JS evaluation result, and posted messages.
     *
     * @param task WebView automation/login specification.
     * @return Result captured once [WebViewTask.stopUrlPattern][dev.brahmkshatriya.echo.models.WebViewTask.stopUrlPattern] matches, a page `postMessage`
     * arrives when [WebViewTask.awaitPostMessage][dev.brahmkshatriya.echo.models.WebViewTask.awaitPostMessage] is `true` (and `stopUrlPattern` is unset), or the
     * initial page finishes loading.
     */
    public suspend fun run(task: WebViewTask): WebViewResult
}

/**
 * Cross-extension discovery and invocation service exposed via [EchoScope.extensions][dev.brahmkshatriya.echo.dsl.EchoScope.extensions].
 *
 * Currently supported between Wasm extensions (a Wasm extension can discover and call other loaded
 * Wasm extensions permitted by Gradle `permissions { extensions(...) }`; native hosts currently
 * return an empty list / `null`). Host-enforced call-stack tracking rejects cycles and call stacks
 * deeper than 4 extensions (at most 3 cross-extension hops) to prevent infinite recursion.
 *
 * ```kotlin
 * val providers = extensions.listWith(Capability.LyricsForTrack)
 * val remote = providers.firstOrNull()?.let { extensions.get(it.id) }
 * val lyrics = remote?.lyricsForTrack(track)?.items?.firstOrNull()
 * ```
 *
 * @see RemoteExtension
 */
public interface EchoExtensions {
    /**
     * Lists loaded sibling extensions visible to this extension (excluding itself; in Wasm
     * extensions, restricted by `permissions { extensions(...) }` and empty when not granted).
     */
    public suspend fun list(): List<RemoteExtensionInfo>

    /**
     * Lists loaded sibling extensions visible to this extension that advertise [capability].
     *
     * @param capability Required [Capability][dev.brahmkshatriya.echo.models.Capability] filter.
     * @return Matching [RemoteExtensionInfo][dev.brahmkshatriya.echo.models.RemoteExtensionInfo] entries.
     */
    public suspend fun listWith(capability: Capability): List<RemoteExtensionInfo>

    /**
     * Returns a typed handle for calling sibling extension [id], or `null` if [id] is this
     * extension itself, not loaded, or (for Wasm extensions) not permitted by `permissions { extensions(...) }`.
     *
     * @param id Target extension ID.
     * @return Proxy handle to the target extension, or `null`.
     */
    public suspend fun get(id: String): RemoteExtension?
}

/**
 * Authorized proxy handle to a sibling Echo extension obtained from [EchoExtensions.get][dev.brahmkshatriya.echo.dsl.EchoExtensions.get].
 *
 * Supports cross-extension delegation such as resolving metadata from a music extension or
 * querying lyrics from a dedicated lyrics extension.
 */
public interface RemoteExtension {
    /** Summary metadata of the target extension. */
    public val info: RemoteExtensionInfo

    /** Set of [Capability][dev.brahmkshatriya.echo.models.Capability] flags supported by the target extension. */
    public val capabilities: Set<Capability>

    /** Runs search on the target extension. */
    public suspend fun search(query: String, tab: Tab? = null, cursor: String? = null): FeedPage<StandardFeedItem>

    /** Requests autocomplete suggestions from the target extension. */
    public suspend fun quickSearch(query: String): List<QuickSearchItem>

    /** Loads full track metadata (and [Streamable][dev.brahmkshatriya.echo.models.Streamable] entries when supported) from the target extension. */
    public suspend fun loadTrack(track: Track): Track

    /** Resolves a [Streamable][dev.brahmkshatriya.echo.models.Streamable] from [track] into a playable [StreamMedia][dev.brahmkshatriya.echo.models.StreamMedia] via the target extension. */
    public suspend fun resolveStream(track: Track, streamable: Streamable): StreamMedia

    /** Loads full [Album][dev.brahmkshatriya.echo.models.Album] metadata from the target extension. */
    public suspend fun loadAlbum(album: Album): Album

    /** Loads full [Artist][dev.brahmkshatriya.echo.models.Artist] metadata from the target extension. */
    public suspend fun loadArtist(artist: Artist): Artist

    /** Loads full [Playlist][dev.brahmkshatriya.echo.models.Playlist] metadata from the target extension. */
    public suspend fun loadPlaylist(playlist: Playlist): Playlist

    /** Searches lyrics entries matching [query] on the target extension. */
    public suspend fun searchLyrics(query: String, cursor: String? = null): FeedPage<Lyrics>

    /** Finds lyrics candidates matching [track] on the target extension. */
    public suspend fun lyricsForTrack(track: Track, cursor: String? = null): FeedPage<Lyrics>

    /** Loads full lyrics content for [lyrics] from the target extension. */
    public suspend fun loadLyrics(lyrics: Lyrics): Lyrics

    /** Loads a dynamic feed page referenced by [ref] from the target extension. */
    public suspend fun loadFeed(ref: FeedRef, tab: Tab? = null, cursor: String? = null): FeedPage<StandardFeedItem>
}

/**
 * Host push-event channel exposed via [EchoScope.events][dev.brahmkshatriya.echo.dsl.EchoScope.events].
 *
 * Extensions can push real-time [ExtensionEvent][dev.brahmkshatriya.echo.models.ExtensionEvent]s (feed invalidations, auth changes, task
 * progress, live metadata, or custom events) to the Echo host during any handler invocation:
 *
 * ```kotlin
 * events.emit(
 *     ExtensionEvent.FeedInvalidated(
 *         scope = ExtensionEvent.FeedInvalidated.Scope.Playlist,
 *         feedId = playlist.id,
 *     ),
 * )
 * ```
 */
public fun interface EchoEventEmitter {
    /** Emits [event] to the host immediately. */
    public suspend fun emit(event: ExtensionEvent)
}

/** No-op [EchoEventEmitter][dev.brahmkshatriya.echo.dsl.EchoEventEmitter] used when no event listener is attached. */
public object NoOpEchoEventEmitter : EchoEventEmitter {
    override suspend fun emit(event: ExtensionEvent): Unit = Unit
}

/**
 * Host service bundle injected by the Echo runtime when instantiating an [ExtensionDefinition][dev.brahmkshatriya.echo.dsl.ExtensionDefinition].
 *
 * @property info Runtime metadata identifying this extension instance.
 * @property http Sandbox-filtered Ktor `HttpClient`.
 * @property storage Extension-scoped persistent/cache/temporary storage.
 * @property credentials Extension-scoped encrypted credential store.
 * @property messages User notification/snackbar channel.
 * @property webView Interactive/headless WebView runner.
 * @property extensions Cross-extension lookup and invocation bridge.
 * @property initialNetworkState Initial [NetworkState][dev.brahmkshatriya.echo.models.NetworkState] snapshot before updates arrive (defaults to [NetworkState.Unmetered][dev.brahmkshatriya.echo.models.NetworkState.Unmetered]).
 * @property log Structured logger tagged with [ExtensionInfo.id][dev.brahmkshatriya.echo.models.ExtensionInfo.id].
 * @property events Real-time push channel for emitting [ExtensionEvent][dev.brahmkshatriya.echo.models.ExtensionEvent]s to the host (defaults to [NoOpEchoEventEmitter][dev.brahmkshatriya.echo.dsl.NoOpEchoEventEmitter]).
 * @property packageStorage Optional shared package storage (defaults to `null`; in Wasm extensions, requires Gradle `sharedPermissions { storage() }`).
 * @property packageCredentials Optional shared package credential store (defaults to `null`; in Wasm extensions, requires Gradle `sharedPermissions { credentials() }`).
 * @property initialSettings Hydrated raw setting snapshot persisted from previous sessions (defaults to `emptyMap()`). Encodings: `"true"`/`"false"` for `Boolean`, base-10 string for `Int`, raw string for `String`, and JSON string array (e.g. `["a","b"]`) for `Set<String>`.
 * @property writeSetting Callback persisting setting edits made via [SettingProperty.set][dev.brahmkshatriya.echo.dsl.SettingProperty.set] (defaults to a no-op).
 */
public class EchoHostServices(
    public val info: ExtensionInfo,
    public val http: HttpClient,
    public val storage: EchoStorage,
    public val credentials: EchoCredentials,
    public val messages: EchoMessages,
    public val webView: EchoWebView,
    public val extensions: EchoExtensions,
    public val initialNetworkState: NetworkState = NetworkState.Unmetered,
    public val log: EchoLogger,
    public val events: EchoEventEmitter = NoOpEchoEventEmitter,
    public val packageStorage: EchoStorage? = null,
    public val packageCredentials: EchoCredentials? = null,
    public val initialSettings: Map<String, String> = emptyMap(),
    public val writeSetting: suspend (key: String, encodedValue: String) -> Unit = { _, _ -> },
)
