package dev.brahmkshatriya.echo.dsl

import dev.brahmkshatriya.echo.EchoDsl
import dev.brahmkshatriya.echo.models.Account
import dev.brahmkshatriya.echo.models.Actionable
import dev.brahmkshatriya.echo.models.Album
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.AuthResult
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.Chapter
import dev.brahmkshatriya.echo.models.ChoiceOption
import dev.brahmkshatriya.echo.models.DbFilter
import dev.brahmkshatriya.echo.models.DbMutation
import dev.brahmkshatriya.echo.models.DbMutationBuilder
import dev.brahmkshatriya.echo.models.DbPageResult
import dev.brahmkshatriya.echo.models.DbQuery
import dev.brahmkshatriya.echo.models.DbSchema
import dev.brahmkshatriya.echo.models.DbValue
import dev.brahmkshatriya.echo.models.DeepLinkTarget
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.EchoFileRoot
import dev.brahmkshatriya.echo.models.EchoFileScanChunk
import dev.brahmkshatriya.echo.models.EchoFileSliceResult
import dev.brahmkshatriya.echo.models.EchoFilesCapabilities
import dev.brahmkshatriya.echo.models.EchoUiActionResponse
import dev.brahmkshatriya.echo.models.EncodedImage
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.ExtensionInfo
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.FeedPage
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.ImageEncodeOptions
import dev.brahmkshatriya.echo.models.ImageFormat
import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.models.Lyrics
import dev.brahmkshatriya.echo.models.NetworkState
import dev.brahmkshatriya.echo.models.PlayerBackground
import dev.brahmkshatriya.echo.models.Playlist
import dev.brahmkshatriya.echo.models.QuickSearchItem
import dev.brahmkshatriya.echo.models.Radio
import dev.brahmkshatriya.echo.models.RemoteExtensionInfo
import dev.brahmkshatriya.echo.models.SettingCondition
import dev.brahmkshatriya.echo.models.StreamMedia
import dev.brahmkshatriya.echo.models.Streamable
import dev.brahmkshatriya.echo.models.Tab
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.models.WebViewResult
import dev.brahmkshatriya.echo.models.WebViewTask
import dev.brahmkshatriya.echo.models.asException
import dev.brahmkshatriya.echo.models.dbMutations
import dev.brahmkshatriya.echo.protocol.EchoCbor
import io.ktor.client.HttpClient
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.serializer
import kotlin.properties.ReadOnlyProperty

/**
 * Live handle to a persisted preference declared on [SettingsScope] or [SettingStateScope].
 *
 * Reading [value] returns the latest persisted value synchronously (hydrated before `extension { ... }`
 * runs); [set] persists the update and notifies registered [onChange] listeners.
 *
 * @param T Preference value type (`Boolean`, `Int`, `Long`, `String`, `Set<String>`, or custom via `state`/`jsonState`).
 * @see SettingsScope
 * @see SettingStateScope
 */
public interface SettingProperty<T> {
    /** Unique setting key declared in [SettingsScope] or [SettingStateScope]. */
    public val key: String

    /** Current setting value (or the declared default when unset or unparseable). */
    public val value: T

    /** Persists [value] host-side and invokes registered [onChange] listeners. */
    public suspend fun set(value: T)

    /**
     * Registers a listener invoked whenever the user or [set] updates this setting (including with
     * the declared default value when reset to `null`). Does not fire on initial hydration.
     *
     * Registering any `onChange` listener tells Echo to wake a hibernated extension when settings
     * change so validation, rollback, and side effects always run.
     */
    public fun onChange(listener: suspend (T) -> Unit)
}

/** Matches when this boolean setting is `true`. */
public fun SettingProperty<Boolean>.isTrue(): SettingCondition =
    SettingCondition.Equals(key, EchoSettingCodec.encodeBoolean(true))

/** Matches when this boolean setting is `false`. */
public fun SettingProperty<Boolean>.isFalse(): SettingCondition =
    SettingCondition.Equals(key, EchoSettingCodec.encodeBoolean(false))

/** Matches when this boolean setting equals [value]. */
public fun SettingProperty<Boolean>.isEqualTo(value: Boolean): SettingCondition =
    SettingCondition.Equals(key, EchoSettingCodec.encodeBoolean(value))

/** Matches when this string/choice setting equals [value]. */
public fun SettingProperty<String>.isEqualTo(value: String): SettingCondition =
    SettingCondition.Equals(key, value)

/** Matches when this string/choice setting does not equal [value]. */
public fun SettingProperty<String>.isNotEqualTo(value: String): SettingCondition =
    SettingCondition.NotEquals(key, value)

/** Matches when this string/choice setting equals any of [values]. */
public fun SettingProperty<String>.isIn(vararg values: String): SettingCondition =
    SettingCondition.In(key, values.toSet())

/** Matches when this string/choice setting equals any value in [values]. */
public fun SettingProperty<String>.isIn(values: Iterable<String>): SettingCondition =
    SettingCondition.In(key, values.toSet())

/** Matches when this string/choice setting is not among [values]. */
public fun SettingProperty<String>.isNotIn(vararg values: String): SettingCondition =
    SettingCondition.Not(SettingCondition.In(key, values.toSet()))

/** Matches when this string/choice setting is not in [values]. */
public fun SettingProperty<String>.isNotIn(values: Iterable<String>): SettingCondition =
    SettingCondition.Not(SettingCondition.In(key, values.toSet()))

/** Matches when this string setting is non-blank. */
public fun SettingProperty<String>.isNotBlank(): SettingCondition =
    SettingCondition.NotEmpty(key)

/** Matches when this string setting is empty or blank. */
public fun SettingProperty<String>.isBlank(): SettingCondition =
    SettingCondition.Not(SettingCondition.NotEmpty(key))

/** Matches when this multi-choice or extension-picker setting contains [value]. */
public fun SettingProperty<Set<String>>.contains(value: String): SettingCondition =
    SettingCondition.Contains(key, value)

/** Matches when this multi-choice or extension-picker setting has at least one selection. */
public fun SettingProperty<Set<String>>.isNotEmpty(): SettingCondition =
    SettingCondition.NotEmpty(key)

/** Matches when this multi-choice or extension-picker setting has no selections. */
public fun SettingProperty<Set<String>>.isEmpty(): SettingCondition =
    SettingCondition.Not(SettingCondition.NotEmpty(key))

/** Matches when this integer setting equals [value]. */
public fun SettingProperty<Int>.isEqualTo(value: Int): SettingCondition =
    SettingCondition.Equals(key, EchoSettingCodec.encodeInt(value))

/** Matches when this integer setting does not equal [value]. */
public fun SettingProperty<Int>.isNotEqualTo(value: Int): SettingCondition =
    SettingCondition.NotEquals(key, EchoSettingCodec.encodeInt(value))

/** Matches when this integer setting is strictly greater than [value]. */
public fun SettingProperty<Int>.isGreaterThan(value: Int): SettingCondition =
    SettingCondition.GreaterThan(key, value.toLong())

/** Matches when this integer setting is greater than or equal to [value]. */
public fun SettingProperty<Int>.isAtLeast(value: Int): SettingCondition =
    SettingCondition.GreaterOrEqual(key, value.toLong())

/** Matches when this integer setting is strictly less than [value]. */
public fun SettingProperty<Int>.isLessThan(value: Int): SettingCondition =
    SettingCondition.LessThan(key, value.toLong())

/** Matches when this integer setting is less than or equal to [value]. */
public fun SettingProperty<Int>.isAtMost(value: Int): SettingCondition =
    SettingCondition.LessOrEqual(key, value.toLong())

/** Matches when this 64-bit integer setting equals [value]. */
public fun SettingProperty<Long>.isEqualTo(value: Long): SettingCondition =
    SettingCondition.Equals(key, EchoSettingCodec.encodeLong(value))

/** Matches when this 64-bit integer setting does not equal [value]. */
public fun SettingProperty<Long>.isNotEqualTo(value: Long): SettingCondition =
    SettingCondition.NotEquals(key, EchoSettingCodec.encodeLong(value))

/** Matches when this 64-bit integer setting is strictly greater than [value]. */
public fun SettingProperty<Long>.isGreaterThan(value: Long): SettingCondition =
    SettingCondition.GreaterThan(key, value)

/** Matches when this 64-bit integer setting is greater than or equal to [value]. */
public fun SettingProperty<Long>.isAtLeast(value: Long): SettingCondition =
    SettingCondition.GreaterOrEqual(key, value)

/** Matches when this 64-bit integer setting is strictly less than [value]. */
public fun SettingProperty<Long>.isLessThan(value: Long): SettingCondition =
    SettingCondition.LessThan(key, value)

/** Matches when this 64-bit integer setting is less than or equal to [value]. */
public fun SettingProperty<Long>.isAtMost(value: Long): SettingCondition =
    SettingCondition.LessOrEqual(key, value)

/**
 * Declares unrendered persisted setting properties backed by Echo's settings store.
 *
 * Values hydrate synchronously before `onStart`, persist on [SettingProperty.set], and are included
 * in settings export/import. See [jsonState] for storing `@Serializable` types.
 *
 * @see SettingsScope
 * @see jsonState
 */
@EchoDsl
public interface SettingStateScope : EchoServices {
    /** Declares an unrendered persisted string setting. */
    public fun state(
        key: String,
        default: String = "",
    ): ReadOnlyProperty<Any?, SettingProperty<String>>

    /** Declares an unrendered persisted boolean setting. */
    public fun state(
        key: String,
        default: Boolean,
    ): ReadOnlyProperty<Any?, SettingProperty<Boolean>>

    /** Declares an unrendered persisted integer setting. */
    public fun state(
        key: String,
        default: Int,
    ): ReadOnlyProperty<Any?, SettingProperty<Int>>

    /** Declares an unrendered persisted 64-bit integer setting. */
    public fun state(
        key: String,
        default: Long,
    ): ReadOnlyProperty<Any?, SettingProperty<Long>>

    /** Declares an unrendered persisted string-set setting. */
    public fun state(
        key: String,
        default: Set<String>,
    ): ReadOnlyProperty<Any?, SettingProperty<Set<String>>>

    /** Declares an unrendered persisted setting with custom string [encode]/[decode] codecs. */
    public fun <T> state(
        key: String,
        default: T,
        encode: (T) -> String,
        decode: (String) -> T?,
    ): ReadOnlyProperty<Any?, SettingProperty<T>>
}

/**
 * Declares an unrendered persisted `@Serializable` setting backed by JSON in Echo's settings store.
 *
 * ```kotlin
 * val recentIds by settings.jsonState("recent_ids", emptyList<String>())
 * ```
 */
public inline fun <reified T> SettingStateScope.jsonState(
    key: String,
    default: T,
): ReadOnlyProperty<Any?, SettingProperty<T>> = state(
    key = key,
    default = default,
    encode = { EchoSettingCodec.encodeJson(serializer<T>(), it) },
    decode = { EchoSettingCodec.decodeJson(serializer<T>(), it) },
)

/**
 * DSL scope configuring an inline declarative Material3 settings block inside
 * `settings.custom(key, ...) { ... }`.
 *
 * @see SettingsScope.custom
 * @see EchoUiRenderScope
 */
@EchoDsl
public interface CustomSettingScope : SettingStateScope {
    /** **Required.** Builds the declarative UI tree rendered for this custom setting entry. */
    public fun render(block: suspend EchoUiRenderScope.() -> Unit)

    /** Handles interactive actions triggered within this custom setting entry. */
    public fun onAction(
        handler: suspend (actionId: String, payload: String?, values: Map<String, String>) -> EchoUiActionResponse,
    )
}

/**
 * Declarative settings builder exposed via [EchoScope.settings].
 *
 * Controls register eagerly when called and hydrate before `onStart`. Value/action/custom keys
 * must be non-blank and distinct from each other, and container keys ([category], [page]) have
 * their own separate namespace so a category and a setting inside it may share the same key.
 *
 * ### Available controls
 * - **Inputs:** [switch] (`Boolean`), [text] (`String`), [slider] (`Int`), [choice] (`String`),
 *   [multiChoice] (`Set<String>`), [extensionPicker] (`Set<String>`)
 * - **Actions & UI:** [action], [custom] ([CustomSettingScope])
 * - **Structure & conditional visibility:** [category], [page], [visibleWhen] (all return the block
 *   result so handles need no `lateinit var`; every control also accepts an optional `visibleWhen`
 *   [SettingCondition])
 * - **Hidden state & listeners:** [state][SettingStateScope.state] / [jsonState][SettingStateScope.jsonState] (inherited from [SettingStateScope]), [onChange]
 *
 * ```kotlin
 * val hq by settings.switch("hq", "High Quality Audio", default = true)
 * val pageSize by settings.slider("page_size", "Page Size", range = 10..50, step = 5, default = 20)
 * val region = settings.category("playback", "Playback") {
 *     val reg by choice(
 *         key = "region",
 *         title = "Storefront Region",
 *         options = listOf(ChoiceOption("US", "United States"), ChoiceOption("JP", "Japan")),
 *         default = "US",
 *     )
 *     action("clear_cache", "Clear Cache") {
 *         storage.cache.delete("home.json")
 *         messages.show("Cache cleared")
 *     }
 *     reg
 * }
 * // Read any setting synchronously via `.value`:
 * val preferHq = hq.value && pageSize.value > 10 && region.value == "US"
 * ```
 *
 * @see SettingProperty
 * @see SettingStateScope
 * @see CustomSettingScope
 * @see ChoiceOption
 */
@EchoDsl
public interface SettingsScope : SettingStateScope {
    /** Declares a boolean toggle switch (`SettingProperty<Boolean>`). See [SettingsScope]. */
    public fun switch(
        key: String,
        title: String,
        default: Boolean = false,
        summary: String? = null,
        visibleWhen: SettingCondition? = null,
    ): ReadOnlyProperty<Any?, SettingProperty<Boolean>>

    /**
     * Declares a single-line or masked [secret] text input (`SettingProperty<String>`).
     *
     * Setting `secret = true` masks input in the UI and omits the key from JSON settings exports,
     * while storing it in regular settings storage. For OAuth tokens, cookies, or passwords, store
     * credentials via [EchoAccounts.putSecret] / [AuthResult.secrets], which use OS-encrypted vault
     * storage. See [SettingsScope].
     */
    public fun text(
        key: String,
        title: String,
        default: String = "",
        hint: String? = null,
        secret: Boolean = false,
        summary: String? = null,
        visibleWhen: SettingCondition? = null,
    ): ReadOnlyProperty<Any?, SettingProperty<String>>

    /** Declares an integer slider over non-empty [range] with positive [step] (`SettingProperty<Int>`). See [SettingsScope]. */
    public fun slider(
        key: String,
        title: String,
        range: IntRange,
        step: Int = 1,
        default: Int = range.first,
        summary: String? = null,
        visibleWhen: SettingCondition? = null,
    ): ReadOnlyProperty<Any?, SettingProperty<Int>>

    /**
     * Declares a single-choice picker over non-empty [options] (`SettingProperty<String>`).
     * Set [searchBar] to override whether the picker dialog shows a filter search bar. See [SettingsScope].
     */
    public fun choice(
        key: String,
        title: String,
        options: List<ChoiceOption>,
        default: String = options.firstOrNull()?.value.orEmpty(),
        summary: String? = null,
        searchBar: Boolean? = null,
        visibleWhen: SettingCondition? = null,
    ): ReadOnlyProperty<Any?, SettingProperty<String>>

    /**
     * Declares a multi-choice checkbox picker (`SettingProperty<Set<String>>`).
     * Set [searchBar] to override whether the picker dialog shows a filter search bar.
     *
     * ```kotlin
     * val hidden by settings.multiChoice(
     *     key = "hidden_types",
     *     title = "Hide Content Types",
     *     options = listOf(ChoiceOption("reposts", "Reposts"), ChoiceOption("previews", "Previews")),
     * )
     * ```
     */
    public fun multiChoice(
        key: String,
        title: String,
        options: List<ChoiceOption>,
        default: Set<String> = emptySet(),
        summary: String? = null,
        searchBar: Boolean? = null,
        visibleWhen: SettingCondition? = null,
    ): ReadOnlyProperty<Any?, SettingProperty<Set<String>>>

    /**
     * Declares a host-populated multi-select list of installed Echo extensions (`SettingProperty<Set<String>>` of extension IDs).
     *
     * ```kotlin
     * val disabled by settings.extensionPicker(
     *     key = "disabled_extensions",
     *     title = "Disable for Extensions",
     *     contentOnly = true,
     * )
     * ```
     */
    public fun extensionPicker(
        key: String,
        title: String,
        requiredCapabilities: Set<Capability> = emptySet(),
        contentOnly: Boolean = true,
        excludeSelf: Boolean = true,
        default: Set<String> = emptySet(),
        summary: String? = null,
        visibleWhen: SettingCondition? = null,
    ): ReadOnlyProperty<Any?, SettingProperty<Set<String>>>

    /** Declares a clickable button row invoking [onClick]. See [SettingsScope]. */
    public fun action(
        key: String,
        title: String,
        summary: String? = null,
        visibleWhen: SettingCondition? = null,
        onClick: suspend () -> Unit,
    )

    /** Groups nested settings under a named category section and returns the result of [block]. See [SettingsScope]. */
    public fun <T> category(
        key: String,
        title: String,
        summary: String? = null,
        visibleWhen: SettingCondition? = null,
        block: SettingsScope.() -> T,
    ): T

    /**
     * Declares an inline declarative Material3 UI block registered under
     * [EchoUiSurfaceId.setting][dev.brahmkshatriya.echo.models.EchoUiSurfaceId.setting] and returns [block]'s result.
     *
     * ```kotlin
     * val enabled = settings.custom("sync_card", "Sync") {
     *     val flag by state("sync_enabled", false)
     *     render {
     *         switchRow("Background Sync", checked = flag.value, actionId = "toggle")
     *     }
     *     onAction { actionId, _, _ ->
     *         if (actionId == "toggle") flag.set(!flag.value)
     *         EchoUiActionResponse(refresh = true)
     *     }
     *     flag
     * }
     * ```
     */
    public fun <T> custom(
        key: String,
        title: String = "",
        summary: String? = null,
        visibleWhen: SettingCondition? = null,
        block: CustomSettingScope.() -> T,
    ): T

    /**
     * Declares a navigable sub-page opening a dedicated child settings screen and returns [block]'s result.
     *
     * ```kotlin
     * val debug = settings.page("advanced", "Advanced", searchBar = true) {
     *     val flag by switch("debug_logs", "Verbose Logs")
     *     flag
     * }
     * ```
     */
    public fun <T> page(
        key: String,
        title: String,
        summary: String? = null,
        searchBar: Boolean = false,
        visibleWhen: SettingCondition? = null,
        block: SettingsScope.() -> T,
    ): T

    /**
     * Attaches [condition] to every setting, action, custom block, category, or sub-page declared
     * inside [block] without adding a visual section header, and returns the result of [block].
     *
     * Nested [visibleWhen] blocks and per-item `visibleWhen` parameters combine with logical `AND`.
     *
     * ```kotlin
     * val mode by choice("proxy_mode", "Proxy", options = ..., default = "none")
     * visibleWhen(mode.isNotEqualTo("none")) {
     *     val host by text("proxy_host", "Host")
     *     val port by text("proxy_port", "Port")
     *     host to port
     * }
     * ```
     */
    public fun <T> visibleWhen(
        condition: SettingCondition,
        block: SettingsScope.() -> T,
    ): T

    /** Registers a listener invoked whenever any setting changes (`encodedValue == null` on reset). */
    public fun onChange(listener: suspend (key: String, encodedValue: String?) -> Unit)
}

/**
 * Sandboxed host-managed file and SQLite storage exposed via [EchoServices.storage] (and shared
 * package-wide via [EchoServices.packageStorage]).
 *
 * Always available to every extension without declaring Gradle permissions. Use relative POSIX
 * paths (e.g. `"state/cursor.json"`); path traversal outside the sandbox is rejected host-side.
 *
 * ```kotlin
 * // Persistent files (default):
 * storage.writeText("host.txt", "https://api.example.com")
 * val saved = storage.readText("host.txt").orEmpty()
 *
 * // Scoped buckets (persistent / cache / temp) and JSON helpers:
 * storage.cache.writeJson("ids.json", listOf("t-1", "t-2"))
 * val cached: List<String>? = storage.cache.readJson("ids.json")
 * ```
 *
 * @see StorageArea
 * @see EchoStorageBucket
 * @see EchoDatabase
 * @see EchoServices.packageStorage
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

    /** Reads raw bytes from [StorageArea.Persistent] at [path], or `null` if missing. */
    public suspend fun readBytes(path: String): ByteArray? =
        readBytes(StorageArea.Persistent, path)

    /** Writes raw [bytes] to [StorageArea.Persistent] at [path]. */
    public suspend fun writeBytes(path: String, bytes: ByteArray): Unit =
        writeBytes(StorageArea.Persistent, path, bytes)

    /** Reads UTF-8 text from [StorageArea.Persistent] at [path], or `null` if missing. */
    public suspend fun readText(path: String): String? =
        readText(StorageArea.Persistent, path)

    /** Writes UTF-8 [text] to [StorageArea.Persistent] at [path]. */
    public suspend fun writeText(path: String, text: String): Unit =
        writeText(StorageArea.Persistent, path, text)

    /** Deletes [path] from [StorageArea.Persistent], returning `true` if anything was deleted. */
    public suspend fun delete(path: String): Boolean =
        delete(StorageArea.Persistent, path)

    /** Lists sorted immediate child entry names inside [dir] within [StorageArea.Persistent]. */
    public suspend fun list(dir: String = ""): List<String> =
        list(StorageArea.Persistent, dir)

    /** Scoped handle for [StorageArea.Persistent] files and databases. */
    public val persistent: EchoStorageBucket
        get() = EchoStorageBucket(this, StorageArea.Persistent)

    /** Scoped handle for [StorageArea.Cache] files and databases. */
    public val cache: EchoStorageBucket
        get() = EchoStorageBucket(this, StorageArea.Cache)

    /** Scoped handle for [StorageArea.Temporary] files and databases. */
    public val temp: EchoStorageBucket
        get() = EchoStorageBucket(this, StorageArea.Temporary)

    /**
     * Opens or creates an Echo-managed SQLite database scoped to this storage namespace and [area],
     * ensuring all tables and indexes declared in [schema] exist.
     *
     * [name] must be a single safe identifier (ASCII letters, digits, `.`, `_`, `-`; no `/` or
     * spaces). Schema upgrades apply `ALTER TABLE ADD COLUMN` only when `schema.version` increases
     * (columns cannot be dropped/renamed/retyped and downgrades throw). Composite primary keys
     * support `Put`, `DeleteWhere`, and `query`, while single-key helpers (`get`, `getByKeys`,
     * `UpdateByKey`, `DeleteByKey`, `DeleteByKeys`) require a single-column primary key. On Web
     * (IndexedDB), queries scan table rows in memory.
     *
     * @param name Safe database identifier without path separators (for example `"library"` or `"index.db"`).
     * @param schema Declarative table, primary-key, and index schema.
     * @param area Storage lifecycle scope ([StorageArea][dev.brahmkshatriya.echo.dsl.EchoStorage.StorageArea]).
     * @return An open [EchoDatabase] handle; call [EchoDatabase.close] when finished.
     */
    public suspend fun openDatabase(
        name: String,
        schema: DbSchema,
        area: StorageArea = StorageArea.Persistent,
    ): EchoDatabase = throw EchoError.NotSupported.asException("Database storage is not available in this host")

    /**
     * Storage persistence buckets managed by the Echo host.
     */
    @Serializable
    public enum class StorageArea {
        /** Durable data preserved across app restarts and extension updates (do not store raw secrets here; store them on the account via [EchoAccounts][dev.brahmkshatriya.echo.dsl.EchoAccounts] or [AuthResult.secrets][dev.brahmkshatriya.echo.models.AuthResult.secrets]). */
        Persistent,
        /** Recreated/evictable cache directory (suitable for parsed indexes, thumbnails, or API response caches). */
        Cache,
        /** Short-lived scratch files that may be cleared on host restart. */
        Temporary,
    }
}

/**
 * Area-bound view of an [EchoStorage] bucket (accessed via [EchoStorage.persistent],
 * [EchoStorage.cache], or [EchoStorage.temp]) so callers don't have to repeat `StorageArea`.
 */
public class EchoStorageBucket internal constructor(
    private val storage: EchoStorage,
    public val area: EchoStorage.StorageArea,
) {
    public suspend fun readBytes(path: String): ByteArray? = storage.readBytes(area, path)

    public suspend fun writeBytes(path: String, bytes: ByteArray): Unit = storage.writeBytes(area, path, bytes)

    public suspend fun readText(path: String): String? = storage.readText(area, path)

    public suspend fun writeText(path: String, text: String): Unit = storage.writeText(area, path, text)

    public suspend fun delete(path: String): Boolean = storage.delete(area, path)

    public suspend fun list(dir: String = ""): List<String> = storage.list(area, dir)

    public suspend fun openDatabase(name: String, schema: DbSchema): EchoDatabase =
        storage.openDatabase(name, schema, area)
}

/** Reads and decodes a JSON-serialized value of type [T] from [EchoStorage] (defaults to [EchoStorage.StorageArea.Persistent]). */
public suspend inline fun <reified T> EchoStorage.readJson(
    path: String,
    area: EchoStorage.StorageArea = EchoStorage.StorageArea.Persistent,
): T? {
    val raw = readText(area, path) ?: return null
    return EchoSettingCodec.decodeJson(serializer<T>(), raw)
}

/** Encodes [value] as JSON and writes it to [EchoStorage] (defaults to [EchoStorage.StorageArea.Persistent]). */
public suspend inline fun <reified T> EchoStorage.writeJson(
    path: String,
    value: T,
    area: EchoStorage.StorageArea = EchoStorage.StorageArea.Persistent,
) {
    writeText(area, path, EchoSettingCodec.encodeJson(serializer<T>(), value))
}

/** Reads and decodes a JSON-serialized value of type [T] from this [EchoStorageBucket]. */
public suspend inline fun <reified T> EchoStorageBucket.readJson(path: String): T? {
    val raw = readText(path) ?: return null
    return EchoSettingCodec.decodeJson(serializer<T>(), raw)
}

/** Encodes [value] as JSON and writes it to this [EchoStorageBucket]. */
public suspend inline fun <reified T> EchoStorageBucket.writeJson(path: String, value: T) {
    writeText(path, EchoSettingCodec.encodeJson(serializer<T>(), value))
}

/**
 * Structured SQLite database handle opened via [EchoStorage.openDatabase].
 *
 * All queries and mutations use typed, injection-safe models ([DbSchema], [DbQuery], [DbFilter],
 * [DbMutation]) executed host-side with native SQLite performance.
 *
 * ```kotlin
 * val schema = dbSchema(version = 1) {
 *     table("tracks") {
 *         text("id")
 *         text("title")
 *         primaryKey("id")
 *         index("idx_title", "title")
 *     }
 * }
 * val db = storage.openDatabase("library", schema)
 * db.write {
 *     put("tracks") {
 *         text("id", "t-1")
 *         text("title", "Midnight")
 *     }
 * }
 * val rows = db.query(DbQuery("tracks", filter = DbFilter.Contains("title", "mid")))
 * val title = rows.firstOrNull()?.getString("title")
 * db.close()
 * ```
 *
 * @see EchoStorage.openDatabase
 * @see DbSchema
 * @see DbQuery
 * @see DbFilter
 * @see DbMutation
 */
public interface EchoDatabase {
    /** Fetches a single row from [table] matching single-column primary key [key], or `null` if absent. */
    public suspend fun get(table: String, key: DbValue): Map<String, DbValue>?

    /** Fetches all rows from [table] matching single-column primary keys in [keys]. */
    public suspend fun getByKeys(table: String, keys: List<DbValue>): List<Map<String, DbValue>>

    /** Executes [query] and returns the matching rows. */
    public suspend fun query(query: DbQuery): List<Map<String, DbValue>>

    /** Executes [query] and returns both the requested page of rows and the total matching row count. */
    public suspend fun queryPage(query: DbQuery): DbPageResult

    /** Counts rows in [table] matching optional [filter]. */
    public suspend fun count(table: String, filter: DbFilter? = null): Long

    /**
     * Executes [mutations] atomically inside a single transaction (static mutation batch; does not
     * support read-modify-write callbacks across the bridge).
     */
    public suspend fun write(mutations: List<DbMutation>)

    /** Closes this database handle and releases host-side resources. */
    public suspend fun close() {}
}

/**
 * Executes a batch of mutations built with [DbMutationBuilder] atomically inside a single transaction.
 */
public suspend fun EchoDatabase.write(block: DbMutationBuilder.() -> Unit) {
    val mutations = dbMutations(block)
    if (mutations.isNotEmpty()) {
        write(mutations)
    }
}

/**
 * Account and OS-encrypted per-account secret manager exposed via [EchoServices.accounts].
 *
 * Secrets returned via [AuthResult.secrets] or mutated mid-session via [putSecret] / [putSecrets] /
 * [removeSecret] / [upsert] live in the platform keystore/keyring, follow account switches
 * (`auth { onAccountChanged }`), and are deleted on [signOut].
 *
 * ```kotlin
 * val token = accounts.getSecret("access_token")
 * if (token == null) {
 *     accounts.requestReauth("Session expired")
 * } else {
 *     accounts.putSecret("last_used", "ok")
 * }
 * ```
 *
 * @see AuthFeatureScope
 * @see Account
 * @see AuthResult
 */
public interface EchoAccounts {
    /** Currently active signed-in [Account][dev.brahmkshatriya.echo.models.Account], or `null` when signed out / incognito. */
    public suspend fun current(): Account?

    /** All persisted [Account][dev.brahmkshatriya.echo.models.Account] entries registered for this extension. */
    public suspend fun list(): List<Account>

    /**
     * Reads a decrypted secret stored on the active account (or [accountId] when non-null),
     * or `null` when unset or signed out.
     */
    public suspend fun getSecret(key: String, accountId: String? = null): String?

    /**
     * Returns all decrypted secrets stored on the active account (or [accountId] when non-null),
     * or an empty map when unset or signed out.
     */
    public suspend fun getSecrets(accountId: String? = null): Map<String, String>

    /**
     * Persists an encrypted secret on the active account (or [accountId] when non-null).
     * Throws [EchoError.LoginRequired] when no matching signed-in account exists.
     */
    public suspend fun putSecret(key: String, value: String, accountId: String? = null)

    /**
     * Merges encrypted [secrets] onto the active account (or [accountId] when non-null).
     * Throws [EchoError.LoginRequired] when no matching signed-in account exists.
     */
    public suspend fun putSecrets(secrets: Map<String, String>, accountId: String? = null)

    /**
     * Removes [key] from the active account's encrypted secrets (or [accountId] when non-null).
     */
    public suspend fun removeSecret(key: String, accountId: String? = null)

    /**
     * Inserts or updates [account] metadata (such as refreshed display name, subtitle, avatar, or
     * extras) in the host account list.
     *
     * When [secrets] is non-null, merges those encrypted secrets into [account]'s vault entry (or
     * replaces all existing secrets when [replaceSecrets] is `true`). When [select] is `true`,
     * makes [account] active and notifies `auth { onAccountChanged }` only if the active account
     * ID actually changed (calling `upsert` on the already-active account does not re-fire
     * `onAccountChanged`).
     */
    public suspend fun upsert(
        account: Account,
        secrets: Map<String, String>? = null,
        replaceSecrets: Boolean = false,
        select: Boolean = false,
    )

    /**
     * Switches the active account to [accountId] (which must exist in [list]), or `null` to enter
     * signed-out / incognito mode without deleting persisted accounts.
     */
    public suspend fun select(accountId: String?)

    /**
     * Permanently signs out and removes [accountId] (or the currently active account when
     * `accountId == null`) along with all of its encrypted secrets.
     */
    public suspend fun signOut(accountId: String? = null)

    /**
     * Asks the Echo host to prompt the user to sign in or re-authenticate (for example when a
     * refresh token was revoked or a session can no longer be refreshed silently).
     *
     * Returns immediately without awaiting login completion; the host shows the prompt
     * asynchronously ([accountId] is recorded for diagnostics/testing and does not filter the UI).
     *
     * @param message Optional user-facing explanation shown alongside the sign-in prompt.
     * @param accountId Optional account identifier requiring re-authentication.
     */
    public suspend fun requestReauth(message: String? = null, accountId: String? = null)
}

/**
 * In-memory [EchoAccounts][dev.brahmkshatriya.echo.dsl.EchoAccounts] implementation used by default
 * in headless hosts and unit tests.
 */
public open class InMemoryEchoAccounts(
    private val onActiveAccountChanged: (suspend (Account?, Map<String, String>) -> Unit)? = null,
    private val onReauthRequested: (suspend (accountId: String?, message: String?) -> Unit)? = null,
) : EchoAccounts {
    private val lock = Mutex()
    private val accounts = linkedMapOf<String, Account>()
    private val secretsByAccount = linkedMapOf<String, LinkedHashMap<String, String>>()
    private val reauthLog = mutableListOf<Pair<String?, String?>>()
    private var activeId: String? = null

    private fun resolveTargetAccountIdLocked(accountId: String?): String? {
        val target = accountId ?: activeId ?: return null
        return target.takeIf { it in accounts }
    }

    private fun requireTargetAccountIdLocked(accountId: String?): String {
        val target = accountId ?: activeId
            ?: throw EchoError.LoginRequired.asException("No active account")
        if (target !in accounts) {
            throw EchoError.LoginRequired.asException("Account '$target' is not signed in")
        }
        return target
    }

    override suspend fun current(): Account? = lock.withLock { activeId?.let(accounts::get) }

    override suspend fun list(): List<Account> = lock.withLock { accounts.values.toList() }

    override suspend fun getSecret(key: String, accountId: String?): String? = lock.withLock {
        val target = resolveTargetAccountIdLocked(accountId) ?: return@withLock null
        secretsByAccount[target]?.get(key)
    }

    override suspend fun getSecrets(accountId: String?): Map<String, String> = lock.withLock {
        val target = resolveTargetAccountIdLocked(accountId) ?: return@withLock emptyMap()
        secretsByAccount[target]?.toMap().orEmpty()
    }

    override suspend fun putSecret(key: String, value: String, accountId: String?) {
        lock.withLock {
            val target = requireTargetAccountIdLocked(accountId)
            secretsByAccount.getOrPut(target) { linkedMapOf() }[key] = value
        }
    }

    override suspend fun putSecrets(secrets: Map<String, String>, accountId: String?) {
        if (secrets.isEmpty()) return
        lock.withLock {
            val target = requireTargetAccountIdLocked(accountId)
            secretsByAccount.getOrPut(target) { linkedMapOf() }.putAll(secrets)
        }
    }

    override suspend fun removeSecret(key: String, accountId: String?) {
        lock.withLock {
            val target = resolveTargetAccountIdLocked(accountId) ?: return@withLock
            secretsByAccount[target]?.remove(key)
        }
    }

    override suspend fun upsert(
        account: Account,
        secrets: Map<String, String>?,
        replaceSecrets: Boolean,
        select: Boolean,
    ) {
        val notifyTarget: Pair<Account, Map<String, String>>? = lock.withLock {
            accounts[account.id] = account
            if (secrets != null) {
                val map = if (replaceSecrets) {
                    linkedMapOf<String, String>().also { secretsByAccount[account.id] = it }
                } else {
                    secretsByAccount.getOrPut(account.id) { linkedMapOf() }
                }
                map.putAll(secrets)
            }
            val shouldNotify = select && activeId != account.id
            if (select) {
                activeId = account.id
            }
            if (shouldNotify) {
                account to secretsByAccount[account.id]?.toMap().orEmpty()
            } else {
                null
            }
        }
        notifyTarget?.let { [acc, sec] -> onActiveAccountChanged?.invoke(acc, sec) }
    }

    override suspend fun select(accountId: String?) {
        val notification: Pair<Account?, Map<String, String>>? = lock.withLock {
            val target = accountId?.let { id ->
                accounts[id] ?: throw EchoError.Custom("account_not_found", "Account '$id' not found")
                    .asException("Account '$id' not found")
            }
            val changed = activeId != target?.id
            activeId = target?.id
            if (changed) {
                val sec = target?.let { secretsByAccount[it.id]?.toMap().orEmpty() }.orEmpty()
                target to sec
            } else {
                null
            }
        }
        notification?.let { [acc, sec] -> onActiveAccountChanged?.invoke(acc, sec) }
    }

    override suspend fun signOut(accountId: String?) {
        val notification: Pair<Account?, Map<String, String>>? = lock.withLock {
            val targetId = accountId ?: activeId ?: return@withLock null
            val removed = accounts.remove(targetId)
            secretsByAccount.remove(targetId)
            val wasActive = activeId == targetId
            if (!wasActive && removed == null) return@withLock null
            if (!wasActive) return@withLock null
            val next = accounts.values.firstOrNull()
            activeId = next?.id
            val nextSecrets = next?.let { secretsByAccount[it.id]?.toMap().orEmpty() }.orEmpty()
            next to nextSecrets
        }
        notification?.let { [acc, sec] -> onActiveAccountChanged?.invoke(acc, sec) }
    }

    override suspend fun requestReauth(message: String?, accountId: String?) {
        lock.withLock {
            reauthLog += accountId to message
        }
        onReauthRequested?.invoke(accountId, message)
    }

    /** Returns an immutable snapshot of `(accountId, message)` pairs passed to [requestReauth]. */
    public suspend fun snapshotReauthRequests(): List<Pair<String?, String?>> = lock.withLock {
        reauthLog.toList()
    }

    /** Applies an [AuthResult] (matching Echo host login behavior) and notifies active account listeners. */
    public suspend fun applyAuthResult(result: AuthResult) {
        val notification: Pair<Account?, Map<String, String>> = lock.withLock {
            result.accounts.forEach { acc ->
                accounts[acc.id] = acc
                if (result.secrets.data.isNotEmpty()) {
                    secretsByAccount[acc.id] = LinkedHashMap(result.secrets.data)
                }
            }
            val active = result.accounts.firstOrNull()
            if (active != null) {
                activeId = active.id
            }
            val resolved = activeId?.let(accounts::get)
            val sec = resolved?.let { secretsByAccount[it.id]?.toMap().orEmpty() }.orEmpty()
            resolved to sec
        }
        onActiveAccountChanged?.invoke(notification.first, notification.second)
    }

    /** Seeds an account and optional secrets synchronously during test setup without firing listeners. */
    public fun seedAccount(
        account: Account,
        secrets: Map<String, String> = emptyMap(),
        active: Boolean = activeId == null,
    ) {
        accounts[account.id] = account
        if (secrets.isNotEmpty()) {
            secretsByAccount[account.id] = LinkedHashMap(secrets)
        }
        if (active) {
            activeId = account.id
        }
    }

    /** Returns an immutable snapshot of all persisted accounts. */
    public suspend fun snapshotAccounts(): List<Account> = list()

    /** Returns an immutable snapshot of all stored secrets keyed by account ID. */
    public suspend fun snapshotSecrets(): Map<String, Map<String, String>> = lock.withLock {
        secretsByAccount.mapValues { entry -> entry.value.toMap() }
    }

    /** Clears all accounts and secrets without firing listeners. */
    public suspend fun clear() {
        lock.withLock {
            accounts.clear()
            secretsByAccount.clear()
            reauthLog.clear()
            activeId = null
        }
    }
}

/**
 * User-visible notification/toast surface exposed via [EchoServices.messages].
 *
 * ```kotlin
 * messages.show("Cache cleared")
 * messages.show(text = "Removed item", actionLabel = "Undo") {
 *     log.info("Undo tapped")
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
 * Host WebView automation/login runner exposed via [EchoServices.webView].
 *
 * Requires target hosts (`url`, `captureCookieUrls`, and the resulting `finalUrl`) in Gradle
 * `permissions { webView(...) }`. Hidden tasks (`interactive = false`) time out after 120 s, and
 * launching an `interactive = true` task cancels any other active interactive WebView.
 *
 * ```kotlin
 * val result = webView.run(
 *     WebViewTask(
 *         url = "https://example.com/challenge",
 *         interactive = false,
 *         stopUrlPattern = "^https://example\\.com/done",
 *         captureCookieUrls = listOf("https://example.com"),
 *         evaluateJsOnStop = "window.__TOKEN__",
 *     ),
 * )
 * val token = result.jsResult?.trim('"')
 *     ?: result.cookies["https://example.com"]?.firstOrNull { it.name == "sid" }?.value
 * ```
 *
 * @see WebViewTask
 * @see WebViewResult
 * @see WebLoginScope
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
 * Cross-extension discovery and invocation service exposed via [EchoServices.extensions].
 *
 * Requires Gradle `permissions { extensions(...) }`. Host-enforced call-stack tracking rejects
 * cycles and call stacks deeper than 4 extensions (at most 3 cross-extension hops).
 *
 * ```kotlin
 * val providers = extensions.listWith(Capability.LyricsForTrack)
 * val remote = providers.firstOrNull()?.let { extensions.get(it.id) }
 * val lyrics = remote?.lyricsForTrack(track("t-1", "Midnight"))?.items?.firstOrNull()
 * ```
 *
 * @see RemoteExtension
 */
public interface EchoExtensions {
    /**
     * Lists loaded sibling extensions visible to this extension (excluding itself, restricted by
     * `permissions { extensions(...) }`, and empty when not granted).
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
     * extension itself, not loaded, or not permitted by `permissions { extensions(...) }`.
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

    /** Loads tabs for the target extension's home feed. */
    public suspend fun homeTabs(): List<Tab>

    /** Loads a page of the target extension's home feed. */
    public suspend fun homePage(tab: Tab? = null, cursor: String? = null): FeedPage<FeedItem>

    /** Loads tabs for the target extension's library feed. */
    public suspend fun libraryTabs(): List<Tab>

    /** Loads a page of the target extension's library feed. */
    public suspend fun libraryPage(tab: Tab? = null, cursor: String? = null): FeedPage<FeedItem>

    /** Loads search filter tabs for [query] on the target extension. */
    public suspend fun searchTabs(query: String): List<Tab>

    /** Runs search on the target extension. */
    public suspend fun search(query: String, tab: Tab? = null, cursor: String? = null): FeedPage<FeedItem>

    /** Requests autocomplete suggestions from the target extension. */
    public suspend fun quickSearch(query: String): List<QuickSearchItem>

    /** Loads tabs for a dynamic feed referenced by [ref] from the target extension. */
    public suspend fun loadFeedTabs(ref: FeedRef): List<Tab>

    /** Loads a dynamic feed page referenced by [ref] from the target extension. */
    public suspend fun loadFeed(ref: FeedRef, tab: Tab? = null, cursor: String? = null): FeedPage<FeedItem>

    /** Loads full track metadata (and [Streamable][dev.brahmkshatriya.echo.models.Streamable] entries when supported) from the target extension. */
    public suspend fun loadTrack(track: Track): Track

    /** Resolves a [Streamable][dev.brahmkshatriya.echo.models.Streamable] from [track] into a playable [StreamMedia][dev.brahmkshatriya.echo.models.StreamMedia] via the target extension. */
    public suspend fun resolveStream(track: Track, streamable: Streamable): StreamMedia

    /** Loads chapter markers for [track] from the target extension. */
    public suspend fun loadTrackChapters(track: Track): List<Chapter>

    /** Loads related-feed tabs for [track] from the target extension. */
    public suspend fun loadTrackFeedTabs(track: Track): List<Tab>

    /** Loads a page of the related feed for [track] from the target extension. */
    public suspend fun loadTrackFeed(track: Track, tab: Tab? = null, cursor: String? = null): FeedPage<FeedItem>

    /** Loads full [Album][dev.brahmkshatriya.echo.models.Album] metadata from the target extension. */
    public suspend fun loadAlbum(album: Album): Album

    /** Loads paginated tracks for [album] from the target extension. */
    public suspend fun loadAlbumTracks(album: Album, cursor: String? = null): FeedPage<Track>

    /** Loads related-feed tabs for [album] from the target extension. */
    public suspend fun loadAlbumFeedTabs(album: Album): List<Tab>

    /** Loads a page of the related feed for [album] from the target extension. */
    public suspend fun loadAlbumFeed(album: Album, tab: Tab? = null, cursor: String? = null): FeedPage<FeedItem>

    /** Loads full [Artist][dev.brahmkshatriya.echo.models.Artist] metadata from the target extension. */
    public suspend fun loadArtist(artist: Artist): Artist

    /** Loads feed tabs for [artist] from the target extension. */
    public suspend fun loadArtistFeedTabs(artist: Artist): List<Tab>

    /** Loads a page of the feed for [artist] from the target extension. */
    public suspend fun loadArtistFeed(artist: Artist, tab: Tab? = null, cursor: String? = null): FeedPage<FeedItem>

    /** Loads full [Playlist][dev.brahmkshatriya.echo.models.Playlist] metadata from the target extension. */
    public suspend fun loadPlaylist(playlist: Playlist): Playlist

    /** Loads paginated tracks for [playlist] from the target extension. */
    public suspend fun loadPlaylistTracks(playlist: Playlist, cursor: String? = null): FeedPage<Track>

    /** Loads related-feed tabs for [playlist] from the target extension. */
    public suspend fun loadPlaylistFeedTabs(playlist: Playlist): List<Tab>

    /** Loads a page of the related feed for [playlist] from the target extension. */
    public suspend fun loadPlaylistFeed(playlist: Playlist, tab: Tab? = null, cursor: String? = null): FeedPage<FeedItem>

    /** Creates or resolves a [Radio][dev.brahmkshatriya.echo.models.Radio] station seeded from [item] (and optional [context]) on the target extension. */
    public suspend fun radioFrom(item: Actionable, context: Actionable? = null): Radio

    /** Loads paginated tracks for [radio] from the target extension. */
    public suspend fun loadRadioTracks(radio: Radio, cursor: String? = null): FeedPage<Track>

    /** Searches lyrics entries matching [query] on the target extension. */
    public suspend fun searchLyrics(query: String, cursor: String? = null): FeedPage<Lyrics>

    /** Finds lyrics candidates matching [track] on the target extension. */
    public suspend fun lyricsForTrack(track: Track, cursor: String? = null): FeedPage<Lyrics>

    /** Loads full lyrics content for [lyrics] from the target extension. */
    public suspend fun loadLyrics(lyrics: Lyrics): Lyrics

    /** Queries candidate player backgrounds for [track] (originating from [extensionId]) on the target extension. */
    public suspend fun backgroundsForTrack(track: Track, extensionId: String): List<PlayerBackground>

    /** Resolves [PlayerBackground.media] for [background] on the target extension. */
    public suspend fun loadBackground(background: PlayerBackground): PlayerBackground

    /** Resolves the canonical share URL for [item] via the target extension's `actions { share { ... } }` handler. */
    public suspend fun shareUrl(item: Actionable): String

    /** Resolves an external [url] into a [DeepLinkTarget][dev.brahmkshatriya.echo.models.DeepLinkTarget] via the target extension, or `null` if unhandled. */
    public suspend fun resolveLink(url: String): DeepLinkTarget?

    /** Resolves an [ImageSource.Custom][dev.brahmkshatriya.echo.models.ImageSource.Custom] identifier into a concrete [ImageSource][dev.brahmkshatriya.echo.models.ImageSource], or `null` if unavailable. */
    public suspend fun loadImage(id: String): ImageSource?

    /** Checks whether [item] is liked on the target extension. */
    public suspend fun isLiked(item: Actionable): Boolean

    /** Checks whether [item] is saved in the library on the target extension. */
    public suspend fun isSaved(item: Actionable): Boolean

    /** Checks whether [item] is followed on the target extension. */
    public suspend fun isFollowing(item: Actionable): Boolean

    /** Returns the follower count for [item] on the target extension, or `null` if unavailable. */
    public suspend fun followCount(item: Actionable): Long?

    /** Checks whether [item] is hidden on the target extension. */
    public suspend fun isHidden(item: Actionable): Boolean
}

/**
 * Host push-event channel exposed via [EchoServices.events].
 *
 * Emit [ExtensionEvent]s (`FeedInvalidated`, `Progress`, `LiveMetadata`, `UiInvalidated`) during
 * any handler invocation. For persistent background streams outside handler calls, see
 * [EchoScope.backgroundEvents] and [ExtensionEventReader][dev.brahmkshatriya.echo.models.ExtensionEventReader].
 *
 * ```kotlin
 * events.emit(
 *     ExtensionEvent.FeedInvalidated(
 *         scope = ExtensionEvent.FeedInvalidated.Scope.MediaItem,
 *         feedId = "pl-1",
 *     ),
 * )
 * events.emit(
 *     ExtensionEvent.Progress(
 *         operationId = "sync",
 *         label = "Syncing library",
 *         completed = 5,
 *         total = 10,
 *     ),
 * )
 * ```
 *
 * @see ExtensionEvent
 * @see EchoScope.backgroundEvents
 * @see EchoAccounts.requestReauth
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
 * Bridge to an optional platform-specific native driver bundled inside a universal `.ewasm`
 * package (`manifest.artifacts.drivers`, requires `permissions { nativeDriver() }`).
 *
 * Third-party extensions can bundle their own native drivers via Gradle `echoExtensionRepo { drivers { ... } }`:
 * - **Desktop (`desktopProcess`):** Executable binary speaking 4-byte big-endian length-prefixed
 *   CBOR over loopback TCP. Launched with `--port <port> --parent-pid <pid>` and the auth token in
 *   the `ECHO_DRIVER_TOKEN` environment variable, starting with `{"auth": token}` followed by
 *   `{"id", "method", "payload"}` / `{"id", "ok", "result"}` (10 s connect timeout, 120 s per-RPC
 *   timeout).
 * - **Android (`androidDex`):** R8-shrunk DEX `.jar` built with `registerEchoAndroidDriverDexTask`
 *   implementing `dev.brahmkshatriya.echo.host.EchoAndroidDriver`. Any `.so` files in `extraFiles`
 *   are staged onto `DexClassLoader`'s native library path.
 * - **Web (`webJs`):** ES module `.mjs` exporting `call(method, arg)` (and optional `close()`).
 *   May return a JS object, array, primitive string/boolean/number, or raw CBOR `Uint8Array`
 *   (return `Uint8Array` if your schema uses `Double`/`Float` fields that can hold whole numbers).
 *   `extraFiles` are ignored on Web because the module runs from a Blob URL.
 *
 * Note: Third-party native drivers are not supported on iOS; always guard calls with [isAvailable]
 * and provide a pure-Wasm fallback where possible. Users see a warning before installing packages
 * that request `permissions { nativeDriver() }`.
 *
 * Messages use compact CBOR payloads via [call] or typed helpers [callCbor] / [callCborUnit].
 *
 * ```kotlin
 * if (driver.isAvailable) {
 *     val version: String = driver.callCbor("version")
 *     log.info("Driver (${driver.platformKey}) v$version")
 * }
 * ```
 *
 * @see callCbor
 * @see callCborUnit
 * @see EchoPlayerEngineScope
 */
public interface EchoNativeDriver {
    /** Whether a matching native driver payload is available for the current host platform. */
    public val isAvailable: Boolean

    /** Canonical driver platform key (e.g. `"linux-x64"`, `"windows-x64"`, `"android"`, `"web"`), or `null`. */
    public val platformKey: String?

    /**
     * Invokes [method] on the bundled native driver with a binary CBOR [payload] and returns
     * its binary CBOR response.
     */
    public suspend fun call(method: String, payload: ByteArray = ByteArray(0)): ByteArray

    /** Releases or terminates the running native driver instance if active. */
    public suspend fun close() {}
}

/** Default [EchoNativeDriver] used when an extension has no bundled driver for the current platform. */
public object UnsupportedEchoNativeDriver : EchoNativeDriver {
    override val isAvailable: Boolean = false
    override val platformKey: String? = null

    override suspend fun call(method: String, payload: ByteArray): ByteArray =
        throw EchoError.NotSupported.asException(
            "No native driver is available on this platform for method '$method'",
        )
}

/** Invokes [method] with an empty payload and decodes the CBOR response as [Res]. */
@OptIn(ExperimentalSerializationApi::class)
public suspend inline fun <reified Res> EchoNativeDriver.callCbor(method: String): Res =
    EchoCbor.decodeFromByteArray(serializer<Res>(), call(method))

/** Encodes [request] as CBOR, invokes [method], and decodes the CBOR response as [Res]. */
@OptIn(ExperimentalSerializationApi::class)
public suspend inline fun <reified Req, reified Res> EchoNativeDriver.callCbor(
    method: String,
    request: Req,
): Res = EchoCbor.decodeFromByteArray(
    serializer<Res>(),
    call(method, EchoCbor.encodeToByteArray(serializer<Req>(), request)),
)

/** Encodes [request] as CBOR and invokes [method], ignoring any response payload. */
@OptIn(ExperimentalSerializationApi::class)
public suspend inline fun <reified Req> EchoNativeDriver.callCborUnit(
    method: String,
    request: Req,
) {
    call(method, EchoCbor.encodeToByteArray(serializer<Req>(), request))
}

/**
 * Permission-gated host local file and folder service exposed via [EchoServices.files]
 * (requires `permissions { files() }`).
 *
 * **Limits & platform caveats:**
 * - Host caps: 8 MiB per [readRange], 16 MiB per [extractToCache], 1 MiB per [readTextFile],
 *   directory scan depth 32, and up to 1,000 entries per [pollScanChunk].
 * - Android uses SAF (`supportsDirectPaths = false`, 5-minute picker timeout, up to 48 watched
 *   cursors). Browser Web requires Chromium's File System Access API (`available = false` on
 *   Firefox/Safari). Apple kqueue watching caps at 128 directories.
 *
 * ```kotlin
 * val caps = files.capabilities()
 * if (caps.available && caps.supportsFolderPicker) {
 *     val root = files.pickFolder("Select Music Folder")
 *     if (root != null) {
 *         val session = files.startScan(root, audioExtensions = setOf("mp3", "flac"))
 *         val chunk = files.pollScanChunk(session)
 *         log.info("Found ${chunk.files.size} audio file(s)")
 *         files.finishScan(session)
 *     }
 * }
 * ```
 *
 * @see EchoFilesCapabilities
 * @see EchoFileRoot
 * @see EchoFileScanChunk
 * @see EchoFileSliceResult
 */
public interface EchoFiles {
    public suspend fun capabilities(): EchoFilesCapabilities

    public suspend fun pickFolder(
        title: String? = null,
        initialPath: String? = null,
    ): EchoFileRoot?

    public suspend fun suggestedMusicFolders(): List<EchoFileRoot>

    public suspend fun addFolderPath(path: String): EchoFileRoot?

    public suspend fun hasReadAccess(root: EchoFileRoot): Boolean

    public suspend fun releaseRoot(root: EchoFileRoot)

    public suspend fun startScan(
        root: EchoFileRoot,
        audioExtensions: Set<String>,
        coverFileNames: Set<String> = emptySet(),
        lyricExtensions: Set<String> = emptySet(),
        ignoreNomedia: Boolean = true,
    ): String

    public suspend fun pollScanChunk(
        sessionId: String,
        maxEntries: Int = 200,
    ): EchoFileScanChunk

    public suspend fun finishScan(sessionId: String)

    public suspend fun readHeaderAndTail(
        rootId: String,
        relativePath: String,
        playUri: String,
        headBytes: Int = 65_536,
        tailBytes: Int = 16_384,
        parseOggGranule: Boolean = false,
    ): EchoFileSliceResult

    public suspend fun readRange(
        rootId: String,
        relativePath: String,
        playUri: String,
        offset: Long,
        length: Int,
    ): ByteArray

    public suspend fun readTextFile(
        rootId: String,
        relativePath: String,
        playUri: String,
        maxBytes: Int = 1024 * 1024,
    ): String?

    public suspend fun extractToCache(
        rootId: String,
        relativePath: String,
        playUri: String,
        offset: Long,
        length: Int,
        cacheSubdir: String = "covers",
        mimeTypeHint: String? = null,
    ): String?

    public suspend fun resolveCachedImage(
        cacheSubdir: String,
        key: String,
    ): ImageSource?

    public suspend fun resolveFolderCoverSource(
        rootId: String,
        playUri: String,
    ): ImageSource?

    public suspend fun setWatchedRoots(roots: List<EchoFileRoot>)

    public suspend fun pollWatchChanges(): Boolean
}

/** Default [EchoFiles] used when local file access is unavailable or not granted to an extension. */
public object UnsupportedEchoFiles : EchoFiles {
    private fun unsupported(operation: String): Nothing =
        throw EchoError.NotSupported.asException(
            "Local files service is not available on this host for '$operation'",
        )

    override suspend fun capabilities(): EchoFilesCapabilities = EchoFilesCapabilities(available = false)

    override suspend fun pickFolder(title: String?, initialPath: String?): EchoFileRoot? =
        unsupported("pickFolder")

    override suspend fun suggestedMusicFolders(): List<EchoFileRoot> =
        unsupported("suggestedMusicFolders")

    override suspend fun addFolderPath(path: String): EchoFileRoot? =
        unsupported("addFolderPath")

    override suspend fun hasReadAccess(root: EchoFileRoot): Boolean =
        unsupported("hasReadAccess")

    override suspend fun releaseRoot(root: EchoFileRoot): Unit =
        unsupported("releaseRoot")

    override suspend fun startScan(
        root: EchoFileRoot,
        audioExtensions: Set<String>,
        coverFileNames: Set<String>,
        lyricExtensions: Set<String>,
        ignoreNomedia: Boolean,
    ): String = unsupported("startScan")

    override suspend fun pollScanChunk(sessionId: String, maxEntries: Int): EchoFileScanChunk =
        unsupported("pollScanChunk")

    override suspend fun finishScan(sessionId: String): Unit =
        unsupported("finishScan")

    override suspend fun readHeaderAndTail(
        rootId: String,
        relativePath: String,
        playUri: String,
        headBytes: Int,
        tailBytes: Int,
        parseOggGranule: Boolean,
    ): EchoFileSliceResult = unsupported("readHeaderAndTail")

    override suspend fun readRange(
        rootId: String,
        relativePath: String,
        playUri: String,
        offset: Long,
        length: Int,
    ): ByteArray = unsupported("readRange")

    override suspend fun readTextFile(
        rootId: String,
        relativePath: String,
        playUri: String,
        maxBytes: Int,
    ): String? = unsupported("readTextFile")

    override suspend fun extractToCache(
        rootId: String,
        relativePath: String,
        playUri: String,
        offset: Long,
        length: Int,
        cacheSubdir: String,
        mimeTypeHint: String?,
    ): String? = unsupported("extractToCache")

    override suspend fun resolveCachedImage(cacheSubdir: String, key: String): ImageSource? =
        unsupported("resolveCachedImage")

    override suspend fun resolveFolderCoverSource(rootId: String, playUri: String): ImageSource? =
        unsupported("resolveFolderCoverSource")

    override suspend fun setWatchedRoots(roots: List<EchoFileRoot>): Unit =
        unsupported("setWatchedRoots")

    override suspend fun pollWatchChanges(): Boolean =
        unsupported("pollWatchChanges")
}

/**
 * Host-backed image resizing and re-encoding service exposed via
 * [EchoServices.imageProcessor][dev.brahmkshatriya.echo.dsl.EchoServices.imageProcessor].
 *
 * Always available to extensions without declaring Gradle permissions; transforms in-memory encoded
 * image bytes (JPEG, PNG, WebP, etc.) using platform codecs on the host so sandboxed Wasm
 * extensions do not have to bundle heavy decoders or encoders.
 *
 * ```kotlin
 * val thumb = imageProcessor.reencode(
 *     bytes = rawCoverBytes,
 *     format = ImageFormat.Jpeg,
 *     quality = 80,
 *     maxHeight = 256,
 * )
 * ```
 *
 * @see ImageEncodeOptions
 * @see ImageFormat
 * @see EncodedImage
 */
public interface EchoImageProcessor {
    /**
     * Decodes [bytes], optionally scales down proportionally to fit [options], and re-encodes into
     * the target format.
     *
     * Throws [EchoError.NotSupported] if the host does not support image re-encoding or the
     * requested target [ImageFormat], or [EchoError.Custom] if [bytes] cannot be decoded or exceeds
     * host safety limits.
     */
    public suspend fun reencode(
        bytes: ByteArray,
        options: ImageEncodeOptions = ImageEncodeOptions(),
    ): EncodedImage

    /** Convenience overload constructing [ImageEncodeOptions] inline. */
    public suspend fun reencode(
        bytes: ByteArray,
        format: ImageFormat = ImageFormat.Jpeg,
        quality: Int = 85,
        maxWidth: Int? = null,
        maxHeight: Int? = null,
    ): EncodedImage = reencode(
        bytes = bytes,
        options = ImageEncodeOptions(
            format = format,
            quality = quality,
            maxWidth = maxWidth,
            maxHeight = maxHeight,
        ),
    )
}

/** Default [EchoImageProcessor] used when host-side image re-encoding is unavailable. */
public object UnsupportedEchoImageProcessor : EchoImageProcessor {
    override suspend fun reencode(
        bytes: ByteArray,
        options: ImageEncodeOptions,
    ): EncodedImage = throw EchoError.NotSupported.asException(
        "Image re-encoding is not available in this host",
    )
}

/**
 * Host service bundle injected by the Echo runtime when instantiating an [ExtensionDefinition][dev.brahmkshatriya.echo.dsl.ExtensionDefinition].
 *
 * @property info Runtime metadata identifying this extension instance.
 * @property http Sandbox-filtered Ktor `HttpClient`.
 * @property storage Extension-scoped persistent/cache/temporary storage.
 * @property accounts Extension-scoped account manager and per-account encrypted secret store.
 * @property messages User notification/snackbar channel.
 * @property webView Interactive/headless WebView runner.
 * @property extensions Cross-extension lookup and invocation bridge.
 * @property initialNetworkState Initial [NetworkState][dev.brahmkshatriya.echo.models.NetworkState] snapshot before updates arrive (defaults to [NetworkState.Unmetered][dev.brahmkshatriya.echo.models.NetworkState.Unmetered]).
 * @property log Structured logger tagged with [ExtensionInfo.id][dev.brahmkshatriya.echo.models.ExtensionInfo.id].
 * @property events Real-time push channel for emitting [ExtensionEvent][dev.brahmkshatriya.echo.models.ExtensionEvent]s to the host (defaults to [NoOpEchoEventEmitter][dev.brahmkshatriya.echo.dsl.NoOpEchoEventEmitter]).
 * @property packageStorage Shared storage namespace automatically available to all extensions in the same package (defaults to [storage]).
 * @property initialSettings Hydrated raw setting snapshot persisted from previous sessions (defaults to `emptyMap()`). Encodings: `"true"`/`"false"` for `Boolean`, base-10 string for `Int`, raw string for `String`, and JSON string array (e.g. `["a","b"]`) for `Set<String>`.
 * @property writeSetting Callback persisting setting edits made via [SettingProperty.set][dev.brahmkshatriya.echo.dsl.SettingProperty.set] (defaults to a no-op).
 * @property driver Optional bundled native driver bridge.
 * @property cliSession Interactive CLI session used by `cli { ... }` commands.
 * @property files Permission-gated local file and folder service.
 * @property imageProcessor Host-backed image resizing and re-encoding service.
 */
public class EchoHostServices(
    public val info: ExtensionInfo,
    public val http: HttpClient,
    public val storage: EchoStorage,
    public val accounts: EchoAccounts = InMemoryEchoAccounts(),
    public val messages: EchoMessages,
    public val webView: EchoWebView,
    public val extensions: EchoExtensions,
    public val initialNetworkState: NetworkState = NetworkState.Unmetered,
    public val log: EchoLogger,
    public val events: EchoEventEmitter = NoOpEchoEventEmitter,
    public val packageStorage: EchoStorage = storage,
    public val initialSettings: Map<String, String> = emptyMap(),
    public val writeSetting: suspend (key: String, encodedValue: String) -> Unit = { _, _ -> },
    public val driver: EchoNativeDriver = UnsupportedEchoNativeDriver,
    public val cliSession: EchoCliSession = NonInteractiveEchoCliSession,
    public val files: EchoFiles = UnsupportedEchoFiles,
    public val imageProcessor: EchoImageProcessor = UnsupportedEchoImageProcessor,
)
