package dev.brahmkshatriya.echo.dsl

import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.ChoiceOption
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.FeedPage
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.QuickSearchItem
import dev.brahmkshatriya.echo.models.SettingSchemaItem
import dev.brahmkshatriya.echo.models.Tab
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile
import kotlin.properties.ReadOnlyProperty

internal class SettingsSnapshotStore(initial: Map<String, String>) {
    private val writeLock = Mutex()

    @Volatile
    private var current: Map<String, String> = initial.toMap()

    operator fun get(key: String): String? = current[key]

    suspend fun put(key: String, value: String) {
        writeLock.withLock {
            current = current + (key to value)
        }
    }

    suspend fun remove(key: String) {
        writeLock.withLock {
            if (key in current) {
                current = current - key
            }
        }
    }
}

internal class RegisteredSettingEntry<T>(
    override val key: String,
    val default: T,
    val encode: (T) -> String,
    val decode: (String) -> T?,
    val snapshot: SettingsSnapshotStore,
    val writeSetting: suspend (String, String) -> Unit,
    val onAnyChangeProvider: () -> List<suspend (String, String?) -> Unit>,
) : SettingProperty<T> {
    @Volatile
    private var listeners: List<suspend (T) -> Unit> = emptyList()

    override val value: T
        get() = snapshot[key]?.let(decode) ?: default

    override suspend fun set(value: T) {
        val encoded = encode(value)
        writeSetting(key, encoded)
        snapshot.put(key, encoded)
        notifyChanged(value)
        for (listener in onAnyChangeProvider()) listener(key, encoded)
    }

    override fun onChange(listener: suspend (T) -> Unit) {
        listeners = listeners + listener
    }

    suspend fun notifyFromRaw(raw: String) {
        val decoded = decode(raw) ?: return
        notifyChanged(decoded)
    }

    private suspend fun notifyChanged(decoded: T) {
        for (listener in listeners) listener(decoded)
    }
}

internal class SettingsRegistrar(
    private val snapshot: SettingsSnapshotStore,
    private val entries: MutableMap<String, RegisteredSettingEntry<*>>,
    private val actions: MutableMap<String, suspend () -> Unit>,
    private val allKeys: MutableSet<String>,
    private val onAnyChange: MutableList<suspend (String, String?) -> Unit>,
    private val writeSetting: suspend (String, String) -> Unit,
    private val schemaTarget: MutableList<SettingSchemaItem>,
    private val dslErrors: MutableList<String>,
) : SettingsScope {
    private val onAnyChangeSnapshot: () -> List<suspend (String, String?) -> Unit> = { onAnyChange.toList() }

    private fun validateUniqueKey(
        key: String,
        blankMessage: String,
        duplicateMessage: String,
    ): Boolean {
        if (key.isBlank()) {
            dslErrors += blankMessage
            return false
        }
        if (!allKeys.add(key)) {
            dslErrors += duplicateMessage
            return false
        }
        return true
    }

    private fun <T> register(
        key: String,
        schema: SettingSchemaItem,
        default: T,
        encode: (T) -> String,
        decode: (String) -> T?,
    ): ReadOnlyProperty<Any?, SettingProperty<T>> {
        val validKey = validateUniqueKey(
            key = key,
            blankMessage = "settings: setting key must not be blank",
            duplicateMessage = "settings: duplicate setting/action/category key '$key'",
        )
        schemaTarget += schema
        val prop = RegisteredSettingEntry(key, default, encode, decode, snapshot, writeSetting, onAnyChangeSnapshot)
        if (validKey) {
            entries[key] = prop
        }
        return ReadOnlyProperty { _, _ -> prop }
    }

    override fun switch(
        key: String,
        title: String,
        default: Boolean,
        summary: String?,
    ): ReadOnlyProperty<Any?, SettingProperty<Boolean>> = register(
        key = key,
        schema = SettingSchemaItem.Switch(key, title, default, summary),
        default = default,
        encode = EchoSettingCodec::encodeBoolean,
        decode = EchoSettingCodec::decodeBoolean,
    )

    override fun text(
        key: String,
        title: String,
        default: String,
        hint: String?,
        secret: Boolean,
        summary: String?,
    ): ReadOnlyProperty<Any?, SettingProperty<String>> = register(
        key = key,
        schema = SettingSchemaItem.Text(key, title, default, hint, secret, summary),
        default = default,
        encode = EchoSettingCodec::encodeString,
        decode = EchoSettingCodec::decodeString,
    )

    override fun slider(
        key: String,
        title: String,
        range: IntRange,
        step: Int,
        default: Int,
        summary: String?,
    ): ReadOnlyProperty<Any?, SettingProperty<Int>> {
        if (range.first > range.last || range.isEmpty()) {
            dslErrors += "settings.slider('$key'): range must be non-empty with min <= max (got $range)"
        } else if (default !in range) {
            dslErrors += "settings.slider('$key'): default ($default) must be within range $range"
        }
        if (step <= 0) dslErrors += "settings.slider('$key'): step must be positive (got $step)"
        return register(
            key = key,
            schema = SettingSchemaItem.Slider(key, title, range.first, range.last, step, default, summary),
            default = default,
            encode = EchoSettingCodec::encodeInt,
            decode = EchoSettingCodec::decodeInt,
        )
    }

    override fun choice(
        key: String,
        title: String,
        options: List<ChoiceOption>,
        default: String,
        summary: String?,
    ): ReadOnlyProperty<Any?, SettingProperty<String>> {
        if (options.isEmpty()) {
            dslErrors += "settings.choice('$key'): must declare at least one option"
        } else if (options.none { it.value == default }) {
            dslErrors += "settings.choice('$key'): default ('$default') must match one of the declared options"
        }
        return register(
            key = key,
            schema = SettingSchemaItem.Choice(key, title, options, default, summary),
            default = default,
            encode = EchoSettingCodec::encodeString,
            decode = EchoSettingCodec::decodeString,
        )
    }

    override fun multiChoice(
        key: String,
        title: String,
        options: List<ChoiceOption>,
        default: Set<String>,
        summary: String?,
    ): ReadOnlyProperty<Any?, SettingProperty<Set<String>>> = register(
        key = key,
        schema = SettingSchemaItem.MultiChoice(key, title, options, default, summary),
        default = default,
        encode = EchoSettingCodec::encodeStringSet,
        decode = EchoSettingCodec::decodeStringSet,
    )

    override fun extensionPicker(
        key: String,
        title: String,
        requiredCapabilities: Set<Capability>,
        contentOnly: Boolean,
        excludeSelf: Boolean,
        default: Set<String>,
        summary: String?,
    ): ReadOnlyProperty<Any?, SettingProperty<Set<String>>> = register(
        key = key,
        schema = SettingSchemaItem.ExtensionPicker(
            key = key,
            title = title,
            requiredCapabilities = requiredCapabilities,
            contentOnly = contentOnly,
            excludeSelf = excludeSelf,
            default = default,
            summary = summary,
        ),
        default = default,
        encode = EchoSettingCodec::encodeStringSet,
        decode = EchoSettingCodec::decodeStringSet,
    )

    override fun action(key: String, title: String, summary: String?, onClick: suspend () -> Unit) {
        val validKey = validateUniqueKey(
            key = key,
            blankMessage = "settings.action: key must not be blank",
            duplicateMessage = "settings: duplicate setting/action/category key '$key'",
        )
        schemaTarget += SettingSchemaItem.Action(key, title, summary)
        if (validKey) {
            actions[key] = onClick
        }
    }

    override fun <T> category(
        key: String,
        title: String,
        summary: String?,
        block: SettingsScope.() -> T,
    ): T {
        validateUniqueKey(
            key = key,
            blankMessage = "settings.category: key must not be blank",
            duplicateMessage = "settings: duplicate setting/action/category key '$key'",
        )
        val children = mutableListOf<SettingSchemaItem>()
        val result = SettingsRegistrar(snapshot, entries, actions, allKeys, onAnyChange, writeSetting, children, dslErrors).block()
        schemaTarget += SettingSchemaItem.Category(key, title, summary, children.toList())
        return result
    }

    override fun onChange(listener: suspend (key: String, encodedValue: String?) -> Unit) {
        onAnyChange += listener
    }
}

private fun missingPageError(ownerLabel: String): String =
    "$ownerLabel { feed { ... } } requires `page { tab, cursor -> ... }`"

internal class FeedRegistrar<F : FeedItem> : FeedScope<F> {
    var tabsLoader: (suspend () -> List<Tab>)? = null
    var pageLoader: (suspend (tab: Tab?, cursor: String?) -> FeedPage<F>)? = null

    override fun tabs(vararg pairs: Pair<String, String>) {
        val staticTabs = pairs.map { [id, title] -> Tab(id, title) }
        tabsLoader = { staticTabs }
    }

    override fun tabs(vararg tabs: Tab) {
        val staticTabs = tabs.toList()
        tabsLoader = { staticTabs }
    }

    override fun tabs(loader: suspend () -> List<Tab>) {
        tabsLoader = loader
    }

    override fun page(loader: suspend (tab: Tab?, cursor: String?) -> FeedPage<F>) {
        pageLoader = loader
    }
}

internal class EagerFeedBinding<F : FeedItem>(
    private val tabsLoader: (suspend () -> List<Tab>)?,
    private val pageLoader: suspend (tab: Tab?, cursor: String?) -> FeedPage<F>,
) : BoundFeed<Unit, F> {
    override suspend fun tabs(arg: Unit): List<Tab> =
        tabsLoader?.invoke() ?: emptyList()

    override suspend fun page(arg: Unit, tab: Tab?, cursor: String?): FeedPage<F> =
        pageLoader(tab, cursor)
}

internal class FeedBinding<A, F : FeedItem>(
    private val extensionId: String,
    private val ownerLabel: String,
    private val configure: FeedScope<F>.(A) -> Unit,
) : BoundFeed<A, F> {
    @Volatile
    private var lastConfigured: Pair<A, FeedRegistrar<F>>? = null

    private fun resolveRegistrar(arg: A): FeedRegistrar<F> {
        val cached = lastConfigured
        if (cached != null && cached.first == arg) {
            return cached.second
        }
        val created = FeedRegistrar<F>().apply { configure(arg) }
        lastConfigured = arg to created
        return created
    }

    override suspend fun tabs(arg: A): List<Tab> =
        resolveRegistrar(arg).tabsLoader?.invoke() ?: emptyList()

    override suspend fun page(arg: A, tab: Tab?, cursor: String?): FeedPage<F> {
        val reg = resolveRegistrar(arg)
        val loader = reg.pageLoader
            ?: throw EchoDslException(extensionId, listOf(missingPageError(ownerLabel)))
        return loader(tab, cursor)
    }
}

internal class FeedFeatureRegistrar<F : FeedItem>(
    private val ownerLabel: String,
) : FeedFeatureScope<F> {
    private var feedDeclared: Boolean = false
    private var feedRegistrar: FeedRegistrar<F>? = null

    override fun feed(block: FeedScope<F>.() -> Unit) {
        feedDeclared = true
        feedRegistrar = FeedRegistrar<F>().apply(block)
    }

    fun build(dslErrors: MutableList<String>): BoundFeed<Unit, F>? {
        val reg = feedRegistrar
        if (!feedDeclared || reg == null) {
            dslErrors += "$ownerLabel { ... } requires `feed { page { tab, cursor -> ... } }`"
            return null
        }
        val pageLoader = reg.pageLoader
        if (pageLoader == null) {
            dslErrors += missingPageError(ownerLabel)
            return null
        }
        return EagerFeedBinding(reg.tabsLoader, pageLoader)
    }
}

internal class DynamicFeedsRegistrar<F : FeedItem>(
    private val extensionId: String,
) : DynamicFeedsScope<F> {
    var feedBinding: FeedBinding<FeedRef, F>? = null

    override fun feed(block: FeedScope<F>.(ref: FeedRef) -> Unit) {
        feedBinding = FeedBinding(extensionId, "feeds", block)
    }

    fun build(dslErrors: MutableList<String>): BoundFeed<FeedRef, F>? {
        val binding = feedBinding
        if (binding == null) {
            dslErrors += "feeds { ... } requires `feed { ref -> page { tab, cursor -> ... } }`"
            return null
        }
        return binding
    }
}

private class SearchSuggestionsRegistrar : SearchSuggestionsScope {
    var loadHandler: (suspend (String) -> List<QuickSearchItem>)? = null
    var deleteHandler: (suspend (QuickSearchItem) -> Unit)? = null

    override fun load(loader: suspend (query: String) -> List<QuickSearchItem>) {
        loadHandler = loader
    }

    override fun delete(handler: suspend (item: QuickSearchItem) -> Unit) {
        deleteHandler = handler
    }
}

internal class SearchBinding<out F : FeedItem>(
    val suggestionsLoader: (suspend (String) -> List<QuickSearchItem>)?,
    val deleteSuggestionHandler: (suspend (QuickSearchItem) -> Unit)?,
    val feed: BoundFeed<String, F>,
)

internal class SearchRegistrar<F : FeedItem>(
    private val extensionId: String,
    private val dslErrors: MutableList<String>,
    var suggestionsLoader: (suspend (String) -> List<QuickSearchItem>)? = null,
    var deleteSuggestionHandler: (suspend (QuickSearchItem) -> Unit)? = null,
) : SearchFeatureScope<F> {
    var feedBinding: FeedBinding<String, F>? = null

    override fun suggestions(block: SearchSuggestionsScope.() -> Unit) {
        val reg = SearchSuggestionsRegistrar().apply(block)
        if (reg.loadHandler == null) {
            dslErrors += "search { suggestions { ... } } requires `load { query -> ... }`"
        }
        suggestionsLoader = reg.loadHandler
        deleteSuggestionHandler = reg.deleteHandler
    }

    override fun feed(block: FeedScope<F>.(query: String) -> Unit) {
        feedBinding = FeedBinding(extensionId, "search", block)
    }

    fun build(): SearchBinding<F>? {
        val binding = feedBinding
        if (binding == null) {
            dslErrors += "search { ... } requires `feed { query -> page { tab, cursor -> ... } }`"
            return null
        }
        return SearchBinding(suggestionsLoader, deleteSuggestionHandler, binding)
    }
}
