package dev.brahmkshatriya.echo.dsl

import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.ChoiceOption
import dev.brahmkshatriya.echo.models.EchoUiActionResponse
import dev.brahmkshatriya.echo.models.EchoUiSurfaceId
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.FeedPage
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.QuickSearchItem
import dev.brahmkshatriya.echo.models.SettingCondition
import dev.brahmkshatriya.echo.models.SettingSchemaItem
import dev.brahmkshatriya.echo.models.and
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
            current += (key to value)
        }
    }

    suspend fun remove(key: String) {
        writeLock.withLock {
            if (key in current) {
                current -= key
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

    val hasListeners: Boolean
        get() = listeners.isNotEmpty()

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
        listeners += listener
    }

    suspend fun notifyFromRaw(raw: String) {
        val decoded = decode(raw) ?: return
        notifyChanged(decoded)
    }

    suspend fun notifyResetToDefault() {
        notifyChanged(default)
    }

    private suspend fun notifyChanged(decoded: T) {
        for (listener in listeners) listener(decoded)
    }
}

private class CustomSettingRegistrar(
    private val settingsState: SettingStateScope,
) : CustomSettingScope, SettingStateScope by settingsState {
    var renderBlock: (suspend EchoUiRenderScope.() -> Unit)? = null
    var actionHandler: (suspend (String, String?, Map<String, String>) -> EchoUiActionResponse)? = null

    override fun render(block: suspend EchoUiRenderScope.() -> Unit) {
        renderBlock = block
    }

    override fun onAction(
        handler: suspend (actionId: String, payload: String?, values: Map<String, String>) -> EchoUiActionResponse,
    ) {
        actionHandler = handler
    }
}

internal class SettingsRegistrar(
    private val services: EchoServices,
    private val snapshot: SettingsSnapshotStore,
    private val entries: MutableMap<String, RegisteredSettingEntry<*>>,
    private val actions: MutableMap<String, suspend () -> Unit>,
    private val valueKeys: MutableSet<String>,
    private val containerKeys: MutableSet<String>,
    private val onAnyChange: MutableList<suspend (String, String?) -> Unit>,
    private val writeSetting: suspend (String, String) -> Unit,
    private val schemaTarget: MutableList<SettingSchemaItem>,
    private val uiRegistrar: DeclarativeUiRegistrar,
    private val dslErrors: MutableList<String>,
    private val inheritedVisibility: SettingCondition? = null,
) : SettingsScope, EchoServices by services {
    private val onAnyChangeSnapshot: () -> List<suspend (String, String?) -> Unit> = { onAnyChange.toList() }

    private fun effectiveVisibility(explicit: SettingCondition?): SettingCondition? = when {
        inheritedVisibility == null -> explicit
        explicit == null -> inheritedVisibility
        else -> inheritedVisibility and explicit
    }

    private fun validateUniqueKey(
        key: String,
        targetKeys: MutableSet<String>,
        blankMessage: String,
        duplicateMessage: String,
    ): Boolean {
        if (key.isBlank()) {
            dslErrors += blankMessage
            return false
        }
        if (!targetKeys.add(key)) {
            dslErrors += duplicateMessage
            return false
        }
        return true
    }

    private fun <T> register(
        key: String,
        schema: SettingSchemaItem?,
        default: T,
        encode: (T) -> String,
        decode: (String) -> T?,
    ): ReadOnlyProperty<Any?, SettingProperty<T>> {
        val validKey = validateUniqueKey(
            key = key,
            targetKeys = valueKeys,
            blankMessage = "settings: setting key must not be blank",
            duplicateMessage = "settings: duplicate setting/action key '$key'",
        )
        if (schema != null) {
            schemaTarget += schema
        }
        val prop = RegisteredSettingEntry(key, default, encode, decode, snapshot, writeSetting, onAnyChangeSnapshot)
        if (validKey) {
            entries[key] = prop
        }
        return ReadOnlyProperty { _, _ -> prop }
    }

    override fun state(
        key: String,
        default: String,
    ): ReadOnlyProperty<Any?, SettingProperty<String>> = register(
        key = key,
        schema = null,
        default = default,
        encode = EchoSettingCodec::encodeString,
        decode = EchoSettingCodec::decodeString,
    )

    override fun state(
        key: String,
        default: Boolean,
    ): ReadOnlyProperty<Any?, SettingProperty<Boolean>> = register(
        key = key,
        schema = null,
        default = default,
        encode = EchoSettingCodec::encodeBoolean,
        decode = EchoSettingCodec::decodeBoolean,
    )

    override fun state(
        key: String,
        default: Int,
    ): ReadOnlyProperty<Any?, SettingProperty<Int>> = register(
        key = key,
        schema = null,
        default = default,
        encode = EchoSettingCodec::encodeInt,
        decode = EchoSettingCodec::decodeInt,
    )

    override fun state(
        key: String,
        default: Long,
    ): ReadOnlyProperty<Any?, SettingProperty<Long>> = register(
        key = key,
        schema = null,
        default = default,
        encode = EchoSettingCodec::encodeLong,
        decode = EchoSettingCodec::decodeLong,
    )

    override fun state(
        key: String,
        default: Set<String>,
    ): ReadOnlyProperty<Any?, SettingProperty<Set<String>>> = register(
        key = key,
        schema = null,
        default = default,
        encode = EchoSettingCodec::encodeStringSet,
        decode = EchoSettingCodec::decodeStringSet,
    )

    override fun <T> state(
        key: String,
        default: T,
        encode: (T) -> String,
        decode: (String) -> T?,
    ): ReadOnlyProperty<Any?, SettingProperty<T>> = register(
        key = key,
        schema = null,
        default = default,
        encode = encode,
        decode = decode,
    )

    override fun switch(
        key: String,
        title: String,
        default: Boolean,
        summary: String?,
        visibleWhen: SettingCondition?,
    ): ReadOnlyProperty<Any?, SettingProperty<Boolean>> = register(
        key = key,
        schema = SettingSchemaItem.Switch(key, title, default, summary, effectiveVisibility(visibleWhen)),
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
        visibleWhen: SettingCondition?,
    ): ReadOnlyProperty<Any?, SettingProperty<String>> = register(
        key = key,
        schema = SettingSchemaItem.Text(key, title, default, hint, secret, summary, effectiveVisibility(visibleWhen)),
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
        visibleWhen: SettingCondition?,
    ): ReadOnlyProperty<Any?, SettingProperty<Int>> {
        if (range.first > range.last || range.isEmpty()) {
            dslErrors += "settings.slider('$key'): range must be non-empty with min <= max (got $range)"
        } else if (default !in range) {
            dslErrors += "settings.slider('$key'): default ($default) must be within range $range"
        }
        if (step <= 0) dslErrors += "settings.slider('$key'): step must be positive (got $step)"
        return register(
            key = key,
            schema = SettingSchemaItem.Slider(
                key = key,
                title = title,
                min = range.first,
                max = range.last,
                step = step,
                default = default,
                summary = summary,
                visibleWhen = effectiveVisibility(visibleWhen),
            ),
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
        searchBar: Boolean?,
        visibleWhen: SettingCondition?,
    ): ReadOnlyProperty<Any?, SettingProperty<String>> {
        if (options.isEmpty()) {
            dslErrors += "settings.choice('$key'): must declare at least one option"
        } else if (options.none { it.value == default }) {
            dslErrors += "settings.choice('$key'): default ('$default') must match one of the declared options"
        }
        return register(
            key = key,
            schema = SettingSchemaItem.Choice(
                key = key,
                title = title,
                options = options,
                default = default,
                summary = summary,
                searchBar = searchBar,
                visibleWhen = effectiveVisibility(visibleWhen),
            ),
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
        searchBar: Boolean?,
        visibleWhen: SettingCondition?,
    ): ReadOnlyProperty<Any?, SettingProperty<Set<String>>> = register(
        key = key,
        schema = SettingSchemaItem.MultiChoice(
            key = key,
            title = title,
            options = options,
            default = default,
            summary = summary,
            searchBar = searchBar,
            visibleWhen = effectiveVisibility(visibleWhen),
        ),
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
        visibleWhen: SettingCondition?,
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
            visibleWhen = effectiveVisibility(visibleWhen),
        ),
        default = default,
        encode = EchoSettingCodec::encodeStringSet,
        decode = EchoSettingCodec::decodeStringSet,
    )

    override fun action(
        key: String,
        title: String,
        summary: String?,
        visibleWhen: SettingCondition?,
        onClick: suspend () -> Unit,
    ) {
        val validKey = validateUniqueKey(
            key = key,
            targetKeys = valueKeys,
            blankMessage = "settings.action: key must not be blank",
            duplicateMessage = "settings: duplicate setting/action key '$key'",
        )
        schemaTarget += SettingSchemaItem.Action(key, title, summary, effectiveVisibility(visibleWhen))
        if (validKey) {
            actions[key] = onClick
        }
    }

    override fun <T> category(
        key: String,
        title: String,
        summary: String?,
        visibleWhen: SettingCondition?,
        block: SettingsScope.() -> T,
    ): T {
        validateUniqueKey(
            key = key,
            targetKeys = containerKeys,
            blankMessage = "settings.category: key must not be blank",
            duplicateMessage = "settings: duplicate category/page key '$key'",
        )
        val children = mutableListOf<SettingSchemaItem>()
        val childRegistrar = SettingsRegistrar(
            services = services,
            snapshot = snapshot,
            entries = entries,
            actions = actions,
            valueKeys = valueKeys,
            containerKeys = containerKeys,
            onAnyChange = onAnyChange,
            writeSetting = writeSetting,
            schemaTarget = children,
            uiRegistrar = uiRegistrar,
            dslErrors = dslErrors,
        )
        val result = childRegistrar.block()
        schemaTarget += SettingSchemaItem.Category(
            key = key,
            title = title,
            summary = summary,
            items = children.toList(),
            visibleWhen = effectiveVisibility(visibleWhen),
        )
        return result
    }

    override fun <T> custom(
        key: String,
        title: String,
        summary: String?,
        visibleWhen: SettingCondition?,
        block: CustomSettingScope.() -> T,
    ): T {
        val validKey = validateUniqueKey(
            key = key,
            targetKeys = valueKeys,
            blankMessage = "settings.custom: key must not be blank",
            duplicateMessage = "settings: duplicate setting/action key '$key'",
        )
        val reg = CustomSettingRegistrar(this)
        val result = reg.block()
        val renderBlock = requireDeclared(
            value = reg.renderBlock,
            dslErrors = dslErrors,
            errorMessage = "settings.custom('$key') { ... } requires `render { ... }`",
        )
        schemaTarget += SettingSchemaItem.Custom(key, title, summary, effectiveVisibility(visibleWhen))
        if (validKey && renderBlock != null) {
            uiRegistrar.registerSurface(
                surfaceId = EchoUiSurfaceId.setting(key),
                title = title.takeIf { it.isNotBlank() },
                render = renderBlock,
                onAction = reg.actionHandler,
            )
        }
        return result
    }

    override fun <T> page(
        key: String,
        title: String,
        summary: String?,
        searchBar: Boolean,
        visibleWhen: SettingCondition?,
        block: SettingsScope.() -> T,
    ): T {
        validateUniqueKey(
            key = key,
            targetKeys = containerKeys,
            blankMessage = "settings.page: key must not be blank",
            duplicateMessage = "settings: duplicate category/page key '$key'",
        )
        if (title.isBlank()) {
            dslErrors += "settings.page('$key'): title must not be blank"
        }
        val childItems = mutableListOf<SettingSchemaItem>()
        val childRegistrar = SettingsRegistrar(
            services = services,
            snapshot = snapshot,
            entries = entries,
            actions = actions,
            valueKeys = valueKeys,
            containerKeys = containerKeys,
            onAnyChange = onAnyChange,
            writeSetting = writeSetting,
            schemaTarget = childItems,
            uiRegistrar = uiRegistrar,
            dslErrors = dslErrors,
        )
        val result = childRegistrar.block()
        schemaTarget += SettingSchemaItem.Page(
            key = key,
            title = title,
            summary = summary,
            items = childItems.toList(),
            searchBar = searchBar,
            visibleWhen = effectiveVisibility(visibleWhen),
        )
        return result
    }

    override fun <T> visibleWhen(
        condition: SettingCondition,
        block: SettingsScope.() -> T,
    ): T {
        val childRegistrar = SettingsRegistrar(
            services = services,
            snapshot = snapshot,
            entries = entries,
            actions = actions,
            valueKeys = valueKeys,
            containerKeys = containerKeys,
            onAnyChange = onAnyChange,
            writeSetting = writeSetting,
            schemaTarget = schemaTarget,
            uiRegistrar = uiRegistrar,
            dslErrors = dslErrors,
            inheritedVisibility = effectiveVisibility(condition),
        )
        return childRegistrar.block()
    }

    override fun onChange(listener: suspend (key: String, encodedValue: String?) -> Unit) {
        onAnyChange += listener
    }
}

internal fun missingPageError(ownerLabel: String): String =
    "$ownerLabel { feed { ... } } requires `page { tab, cursor -> ... }`"

internal class FeedRegistrar(
    private val services: EchoServices,
) : FeedScope, EchoServices by services {
    var tabsLoader: (suspend () -> List<Tab>)? = null
    var pageLoader: (suspend (tab: Tab?, cursor: String?) -> FeedPage<FeedItem>)? = null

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

    override fun page(loader: suspend (tab: Tab?, cursor: String?) -> FeedPage<FeedItem>) {
        pageLoader = loader
    }
}

internal class EagerFeedBinding(
    private val tabsLoader: (suspend () -> List<Tab>)?,
    private val pageLoader: suspend (tab: Tab?, cursor: String?) -> FeedPage<FeedItem>,
) : BoundFeed<Unit> {
    override suspend fun tabs(arg: Unit): List<Tab> =
        tabsLoader?.invoke() ?: emptyList()

    override suspend fun page(arg: Unit, tab: Tab?, cursor: String?): FeedPage<FeedItem> =
        pageLoader(tab, cursor)
}

internal class FeedBinding<A>(
    private val services: EchoServices,
    private val extensionId: String,
    private val ownerLabel: String,
    private val configure: FeedScope.(A) -> Unit,
) : BoundFeed<A> {
    private val cacheLock = Mutex()
    private val cache = linkedMapOf<A, FeedRegistrar>()

    private suspend fun resolveRegistrar(arg: A): FeedRegistrar {
        cacheLock.withLock {
            val existing = cache.remove(arg)
            if (existing != null) {
                cache[arg] = existing
                return existing
            }
        }
        val created = FeedRegistrar(services).apply { configure(arg) }
        return cacheLock.withLock {
            val raced = cache.remove(arg)
            if (raced != null) {
                cache[arg] = raced
                raced
            } else {
                cache[arg] = created
                while (cache.size > MAX_CACHED_FEED_REGISTRARS) {
                    val eldest = cache.keys.firstOrNull() ?: break
                    cache.remove(eldest)
                }
                created
            }
        }
    }

    override suspend fun tabs(arg: A): List<Tab> =
        resolveRegistrar(arg).tabsLoader?.invoke() ?: emptyList()

    override suspend fun page(arg: A, tab: Tab?, cursor: String?): FeedPage<FeedItem> {
        val reg = resolveRegistrar(arg)
        val loader = reg.pageLoader
            ?: throw EchoDslException(extensionId, listOf(missingPageError(ownerLabel)))
        return loader(tab, cursor)
    }

    private companion object {
        const val MAX_CACHED_FEED_REGISTRARS: Int = 16
    }
}

internal class FeedFeatureRegistrar(
    private val services: EchoServices,
    private val ownerLabel: String,
) : FeedFeatureScope, EchoServices by services {
    private var feedDeclared: Boolean = false
    private var feedRegistrar: FeedRegistrar? = null

    override fun feed(block: FeedScope.() -> Unit) {
        feedDeclared = true
        feedRegistrar = FeedRegistrar(services).apply(block)
    }

    fun build(dslErrors: MutableList<String>): BoundFeed<Unit>? {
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

internal class DynamicFeedsRegistrar(
    private val services: EchoServices,
    private val extensionId: String,
) : DynamicFeedsScope, EchoServices by services {
    var feedBinding: FeedBinding<FeedRef>? = null

    override fun feed(block: FeedScope.(ref: FeedRef) -> Unit) {
        feedBinding = FeedBinding(services, extensionId, "feeds", block)
    }

    fun build(dslErrors: MutableList<String>): BoundFeed<FeedRef>? {
        val binding = feedBinding
        if (binding == null) {
            dslErrors += "feeds { ... } requires `feed { ref -> page { tab, cursor -> ... } }`"
            return null
        }
        return binding
    }
}

private class SearchSuggestionsRegistrar(
    private val services: EchoServices,
) : SearchSuggestionsScope, EchoServices by services {
    var loadHandler: (suspend (String) -> List<QuickSearchItem>)? = null
    var deleteHandler: (suspend (QuickSearchItem) -> Unit)? = null

    override fun load(loader: suspend (query: String) -> List<QuickSearchItem>) {
        loadHandler = loader
    }

    override fun delete(handler: suspend (item: QuickSearchItem) -> Unit) {
        deleteHandler = handler
    }
}

internal class SearchBinding(
    val suggestionsLoader: (suspend (String) -> List<QuickSearchItem>)?,
    val deleteSuggestionHandler: (suspend (QuickSearchItem) -> Unit)?,
    val feed: BoundFeed<String>,
)

internal class SearchRegistrar(
    private val services: EchoServices,
    private val extensionId: String,
    private val dslErrors: MutableList<String>,
    var suggestionsLoader: (suspend (String) -> List<QuickSearchItem>)? = null,
    var deleteSuggestionHandler: (suspend (QuickSearchItem) -> Unit)? = null,
) : SearchFeatureScope, EchoServices by services {
    var feedBinding: FeedBinding<String>? = null

    override fun suggestions(block: SearchSuggestionsScope.() -> Unit) {
        val reg = SearchSuggestionsRegistrar(services).apply(block)
        if (reg.loadHandler == null) {
            dslErrors += "search { suggestions { ... } } requires `load { query -> ... }`"
        }
        suggestionsLoader = reg.loadHandler
        deleteSuggestionHandler = reg.deleteHandler
    }

    override fun feed(block: FeedScope.(query: String) -> Unit) {
        feedBinding = FeedBinding(services, extensionId, "search", block)
    }

    fun build(): SearchBinding? {
        val binding = feedBinding
        if (binding == null) {
            dslErrors += "search { ... } requires `feed { query -> page { tab, cursor -> ... } }`"
            return null
        }
        return SearchBinding(suggestionsLoader, deleteSuggestionHandler, binding)
    }
}
