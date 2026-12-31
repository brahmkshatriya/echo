package dev.brahmkshatriya.echo.app.ui.extensions

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardColors
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CardElevation
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.extensions.EchoExtensionHandle
import dev.brahmkshatriya.echo.app.extensions.ExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.platform.EchoLogLevel
import dev.brahmkshatriya.echo.app.platform.echoPlatformLog
import dev.brahmkshatriya.echo.app.ui.BlockDesktopUnmountEffect
import dev.brahmkshatriya.echo.app.ui.components.BetterImage
import dev.brahmkshatriya.echo.app.ui.components.EchoTextFieldLineHeightStyle
import dev.brahmkshatriya.echo.app.ui.components.MaterialGroupDefaults
import dev.brahmkshatriya.echo.app.ui.components.materialGroup
import dev.brahmkshatriya.echo.app.ui.components.stickyHeaderEdgeMask
import dev.brahmkshatriya.echo.models.EchoUiNode
import dev.brahmkshatriya.echo.models.EchoUiSurface
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.UiAlignment
import dev.brahmkshatriya.echo.models.UiButtonStyle
import dev.brahmkshatriya.echo.models.UiColorRole
import dev.brahmkshatriya.echo.models.UiIcon
import dev.brahmkshatriya.echo.models.UiTextStyle
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_add
import echo.client.generated.resources.ic_check
import echo.client.generated.resources.ic_chevron_right
import echo.client.generated.resources.ic_close
import echo.client.generated.resources.ic_close_small
import echo.client.generated.resources.ic_delete
import echo.client.generated.resources.ic_download
import echo.client.generated.resources.ic_error
import echo.client.generated.resources.ic_info
import echo.client.generated.resources.ic_language
import echo.client.generated.resources.ic_library_music
import echo.client.generated.resources.ic_music
import echo.client.generated.resources.ic_open_in_new
import echo.client.generated.resources.ic_pause
import echo.client.generated.resources.ic_play_arrow
import echo.client.generated.resources.ic_refresh
import echo.client.generated.resources.ic_settings
import echo.client.generated.resources.ic_timer
import echo.client.generated.resources.ic_tune
import echo.client.generated.resources.ic_volume_up
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

internal val LocalOpenExtensionCustomScreen =
    staticCompositionLocalOf<((extensionId: String, screenId: String, payload: String?, title: String?) -> Unit)?> { null }

internal val LocalOpenExtensionSettingsPage =
    staticCompositionLocalOf<((extensionId: String, pageKeyPath: List<String>, title: String) -> Unit)?> { null }

internal fun normalizeCustomScreenId(target: String): String =
    target.trim().removePrefix("screen:").trim()

private class DeclarativeUiFieldStore(
    val fieldStates: SnapshotStateMap<String, TextFieldState>,
    val revealedSecrets: SnapshotStateMap<String, Boolean>,
    val seededInitialValues: MutableMap<String, String>,
) {
    fun snapshotValues(): Map<String, String> =
        fieldStates.mapValues { [_, st] -> st.text.toString() }

    fun hasDirtyFields(): Boolean =
        fieldStates.any { [key, fieldState] ->
            fieldState.text.toString() != (seededInitialValues[key] ?: "")
        }
}

@Composable
private fun rememberDeclarativeUiFieldStore(
    key1: Any?,
    key2: Any?,
    key3: Any?,
): DeclarativeUiFieldStore {
    val fieldStates = remember(key1, key2, key3) { mutableStateMapOf<String, TextFieldState>() }
    val revealedSecrets = remember(key1, key2, key3) { mutableStateMapOf<String, Boolean>() }
    val seededInitialValues = remember(key1, key2, key3) { mutableMapOf<String, String>() }
    return remember(fieldStates, revealedSecrets, seededInitialValues) {
        DeclarativeUiFieldStore(fieldStates, revealedSecrets, seededInitialValues)
    }
}

private const val BUSY_INDICATOR_DELAY_MS: Long = 200L

internal data class ActiveDeclarativeAction(
    val actionId: String,
    val payload: String?,
) {
    fun matches(actionId: String, payload: String?): Boolean =
        this.actionId == actionId && this.payload == payload
}

private class DeclarativeBusyState {
    var inFlightAction by mutableStateOf<ActiveDeclarativeAction?>(null)
    var visibleBusyAction by mutableStateOf<ActiveDeclarativeAction?>(null)
}

@Composable
private fun rememberDeclarativeBusyState(
    key1: Any?,
    key2: Any?,
    key3: Any?,
): DeclarativeBusyState = remember(key1, key2, key3) { DeclarativeBusyState() }

private val DeclarativeBareHorizontalPadding: Dp = 12.dp

internal data class DeclarativeUiContext(
    val visibleBusyAction: ActiveDeclarativeAction?,
    val fieldStates: SnapshotStateMap<String, TextFieldState>,
    val revealedSecrets: SnapshotStateMap<String, Boolean>,
    val seededInitialValues: MutableMap<String, String>,
    val onAction: (actionId: String, payload: String?) -> Unit,
    val useFeedCardSurface: Boolean = false,
    val isHorizontallyInset: Boolean = false,
)

@Stable
internal class ExtensionDeclarativeUiHostState(
    val surface: EchoUiSurface?,
    val isLoading: Boolean,
    val loadError: String?,
    val uiContext: DeclarativeUiContext,
    val onRetry: () -> Unit,
)

private suspend fun awaitCoalescedRefresh(
    refreshTriggers: Channel<Unit>,
    hasActiveProgress: () -> Boolean,
) {
    while (true) {
        if (hasActiveProgress()) {
            val triggered = withTimeoutOrNull(500.milliseconds) {
                refreshTriggers.receive()
                true
            }
            if (triggered == null && !hasActiveProgress()) continue
        } else {
            refreshTriggers.receive()
        }
        break
    }
    while (refreshTriggers.tryReceive().isSuccess) {
        // Drain coalesced refresh signals before fetching the latest surface snapshot.
    }
}

/**
 * Loads, observes (`ExtensionEvent.UiInvalidated`), and maintains action/field state for a
 * declarative [EchoUiSurface] belonging to [extension].
 */
@Composable
internal fun rememberExtensionDeclarativeUiHostState(
    extension: ManagedExtension?,
    surfaceId: String,
    extensionComponent: ExtensionComponent,
    onMessage: (String) -> Unit,
    payload: String? = null,
    onRefreshFeed: (() -> Unit)? = null,
    onNavigateTo: ((target: String, payload: String?) -> Unit)? = null,
    onPopBack: (() -> Unit)? = null,
    onClose: (() -> Unit)? = null,
    onCloseMessage: ((String) -> Unit)? = null,
    onSurfaceTitle: ((String?) -> Unit)? = null,
    onSurfaceSearchBar: ((Boolean) -> Unit)? = null,
    insetBareElements: Boolean = true,
    onBusyChange: ((Boolean) -> Unit)? = null,
): ExtensionDeclarativeUiHostState? {
    val activeExtension = extension ?: return null
    val handle = activeExtension.handle ?: return null
    val scope = rememberCoroutineScope()
    var surface by remember(activeExtension.id, surfaceId, payload) { mutableStateOf<EchoUiSurface?>(null) }
    var isLoading by remember(activeExtension.id, surfaceId, payload) { mutableStateOf(true) }
    var loadError by remember(activeExtension.id, surfaceId, payload) { mutableStateOf<String?>(null) }
    val busyState = rememberDeclarativeBusyState(activeExtension.id, surfaceId, payload)
    val refreshTriggers = remember(activeExtension.id, handle, surfaceId, payload) {
        Channel<Unit>(Channel.CONFLATED)
    }
    val requestRefresh: () -> Unit = remember(refreshTriggers) {
        { refreshTriggers.trySend(Unit).let {} }
    }
    val fieldStore = rememberDeclarativeUiFieldStore(activeExtension.id, surfaceId, payload)
    val hasDirtyFields by remember(fieldStore) {
        derivedStateOf { fieldStore.hasDirtyFields() }
    }
    BlockDesktopUnmountEffect(blocked = busyState.inFlightAction != null || hasDirtyFields)

    val latestOnBusyChange by rememberUpdatedState(onBusyChange)
    val latestOnSurfaceTitle by rememberUpdatedState(onSurfaceTitle)
    val latestOnSurfaceSearchBar by rememberUpdatedState(onSurfaceSearchBar)
    val setInFlightAction: (ActiveDeclarativeAction?) -> Unit = remember(busyState) {
        { next ->
            busyState.inFlightAction = next
            if (next == null) busyState.visibleBusyAction = null
            latestOnBusyChange?.invoke(next != null)
        }
    }
    val revealBusyAction: (ActiveDeclarativeAction) -> Unit = remember(busyState) {
        { action ->
            if (busyState.inFlightAction == action) {
                busyState.visibleBusyAction = action
            }
        }
    }

    LaunchedEffect(activeExtension.id, surfaceId, payload) {
        latestOnSurfaceTitle?.invoke(null)
        latestOnSurfaceSearchBar?.invoke(false)
    }

    DisposableEffect(activeExtension.id, surfaceId, payload) {
        onDispose { latestOnBusyChange?.invoke(false) }
    }

    val hasActiveProgress = !extensionComponent.activeExtensionProgress[activeExtension.id].isNullOrEmpty()
    val latestHasActiveProgress by rememberUpdatedState(hasActiveProgress)

    LaunchedEffect(activeExtension.id, surfaceId, payload, refreshTriggers, hasActiveProgress) {
        if (hasActiveProgress) requestRefresh()
    }

    LaunchedEffect(activeExtension.id, surfaceId, payload, refreshTriggers, activeExtension.settingsValues) {
        requestRefresh()
    }

    LaunchedEffect(activeExtension.id, surfaceId, payload, refreshTriggers, extensionComponent) {
        extensionComponent.events.collect { emitted ->
            if (emitted.extensionId != activeExtension.id) return@collect
            val invalidated = emitted.event as? ExtensionEvent.UiInvalidated ?: return@collect
            if (invalidated.surfaceId == null || invalidated.surfaceId == surfaceId) {
                requestRefresh()
            }
        }
    }

    // Never cancel an in-flight loadUiSurface on periodic progress ticks; wait for it to finish
    // before scheduling the next refresh so slow Wasm/driver calls cannot pile up in the worker.
    LaunchedEffect(activeExtension.id, handle, surfaceId, payload) {
        var firstLoad = true
        while (true) {
            if (!firstLoad) {
                awaitCoalescedRefresh(refreshTriggers) { latestHasActiveProgress }
            }
            firstLoad = false
            while (refreshTriggers.tryReceive().isSuccess) {
                // Drain coalesced refresh signals before fetching the latest surface snapshot.
            }
            isLoading = true
            loadError = null
            val result = runCatchingNonCancellation { handle.loadUiSurface(surfaceId, payload) }
            result.onSuccess { loaded ->
                surface = loaded
                loadError = null
                latestOnSurfaceTitle?.invoke(loaded?.title?.takeIf(String::isNotBlank))
                latestOnSurfaceSearchBar?.invoke(loaded?.searchBar == true)
            }.onFailure { err ->
                loadError = err.message?.takeIf(String::isNotBlank) ?: "Failed to load extension UI"
            }
            isLoading = false
        }
    }

    val openCustomScreen = LocalOpenExtensionCustomScreen.current
    val latestOnNavigateTo by rememberUpdatedState(onNavigateTo)
    val latestOpenCustomScreen by rememberUpdatedState(openCustomScreen)
    val effectiveNavigateTo: (String, String?) -> Unit = remember(activeExtension.id) {
        { target, navPayload ->
            val explicit = latestOnNavigateTo
            if (explicit != null) {
                explicit(target, navPayload)
            } else {
                val screenId = normalizeCustomScreenId(target)
                if (screenId.isNotEmpty()) {
                    latestOpenCustomScreen?.invoke(activeExtension.id, screenId, navPayload, null)
                }
            }
        }
    }
    val dispatchAction = rememberDeclarativeActionDispatcher(
        handle = handle,
        surfaceId = surfaceId,
        scope = scope,
        getInFlightAction = { busyState.inFlightAction },
        setInFlightAction = setInFlightAction,
        revealBusyAction = revealBusyAction,
        snapshotValues = fieldStore::snapshotValues,
        onMessage = onMessage,
        onRefresh = requestRefresh,
        onRefreshFeed = onRefreshFeed,
        onNavigateTo = effectiveNavigateTo,
        onPopBack = onPopBack,
        onClose = onClose,
        onCloseMessage = onCloseMessage,
    )
    val uiContext = DeclarativeUiContext(
        visibleBusyAction = busyState.visibleBusyAction,
        fieldStates = fieldStore.fieldStates,
        revealedSecrets = fieldStore.revealedSecrets,
        seededInitialValues = fieldStore.seededInitialValues,
        onAction = dispatchAction,
        isHorizontallyInset = !insetBareElements,
    )
    return ExtensionDeclarativeUiHostState(
        surface = surface,
        isLoading = isLoading,
        loadError = loadError,
        uiContext = uiContext,
        onRetry = requestRefresh,
    )
}

/**
 * Loads, observes (`ExtensionEvent.UiInvalidated`), and renders a declarative [EchoUiSurface]
 * for [extension] using native Material3 Compose components.
 */
@Composable
internal fun ExtensionDeclarativeUiSection(
    extension: ManagedExtension,
    surfaceId: String,
    extensionComponent: ExtensionComponent,
    onMessage: (String) -> Unit,
    payload: String? = null,
    onRefreshFeed: (() -> Unit)? = null,
    onNavigateTo: ((target: String, payload: String?) -> Unit)? = null,
    onPopBack: (() -> Unit)? = null,
    onClose: (() -> Unit)? = null,
    onSurfaceTitle: ((String?) -> Unit)? = null,
    onSurfaceSearchBar: ((Boolean) -> Unit)? = null,
    searchQuery: String = "",
    showLoadingPlaceholder: Boolean = false,
    showErrorState: Boolean = false,
    insetBareElements: Boolean = true,
    onBusyChange: ((Boolean) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val hostState = rememberExtensionDeclarativeUiHostState(
        extension = extension,
        surfaceId = surfaceId,
        extensionComponent = extensionComponent,
        onMessage = onMessage,
        payload = payload,
        onRefreshFeed = onRefreshFeed,
        onNavigateTo = onNavigateTo,
        onPopBack = onPopBack,
        onClose = onClose,
        onSurfaceTitle = onSurfaceTitle,
        onSurfaceSearchBar = onSurfaceSearchBar,
        insetBareElements = insetBareElements,
        onBusyChange = onBusyChange,
    ) ?: return

    val current = hostState.surface
    if (current == null) {
        DeclarativeUiEmptyPlaceholder(
            isLoading = hostState.isLoading,
            loadError = hostState.loadError,
            showLoadingPlaceholder = showLoadingPlaceholder,
            showErrorState = showErrorState,
            onRetry = hostState.onRetry,
            modifier = modifier,
        )
        return
    }

    val filteredRoot = remember(current.root, searchQuery) {
        val needle = searchQuery.trim()
        if (needle.isEmpty()) current.root else filterEchoUiNode(current.root, needle)
    }

    Box(modifier = modifier.fillMaxWidth()) {
        if (filteredRoot == null) {
            Text(
                text = "No matching items",
                style = typography.bodyMedium,
                color = colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 16.dp),
            )
        } else {
            EchoUiNodeView(
                node = filteredRoot,
                ctx = hostState.uiContext,
            )
        }
    }
}

internal fun LazyListScope.declarativeUiScreenItems(
    listState: LazyListState,
    hostState: ExtensionDeclarativeUiHostState,
    searchQuery: String,
    standardCardColors: CardColors,
    highlightedCardColors: CardColors,
    cardElevation: CardElevation,
    showLoadingPlaceholder: Boolean = true,
    showErrorState: Boolean = true,
) {
    val current = hostState.surface
    if (current == null) {
        item(key = "ext-screen-placeholder", contentType = "declarative-placeholder") {
            DeclarativeUiEmptyPlaceholder(
                isLoading = hostState.isLoading,
                loadError = hostState.loadError,
                showLoadingPlaceholder = showLoadingPlaceholder,
                showErrorState = showErrorState,
                onRetry = hostState.onRetry,
                modifier = Modifier.padding(horizontal = MaterialGroupDefaults.HorizontalPadding),
            )
        }
        return
    }
    val needle = searchQuery.trim()
    val filteredRoot = if (needle.isEmpty()) current.root else filterEchoUiNode(current.root, needle)
    if (filteredRoot == null) {
        item(key = "ext-screen-no-matches", contentType = "declarative-empty") {
            Text(
                text = "No matching items",
                style = typography.bodyMedium,
                color = colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(
                    horizontal = MaterialGroupDefaults.HorizontalPadding + 8.dp,
                    vertical = 16.dp,
                ),
            )
        }
        return
    }
    emitDeclarativeScreenRoot(
        listState = listState,
        root = filteredRoot,
        uiContext = hostState.uiContext,
        standardCardColors = standardCardColors,
        highlightedCardColors = highlightedCardColors,
        cardElevation = cardElevation,
    )
}

private fun LazyListScope.emitDeclarativeScreenRoot(
    listState: LazyListState,
    root: EchoUiNode,
    uiContext: DeclarativeUiContext,
    standardCardColors: CardColors,
    highlightedCardColors: CardColors,
    cardElevation: CardElevation,
) {
    when (root) {
        is EchoUiNode.Card -> emitDeclarativeScreenCardGroup(
            listState = listState,
            cards = listOf(IndexedValue(0, root)),
            uiContext = uiContext,
            standardCardColors = standardCardColors,
            highlightedCardColors = highlightedCardColors,
            cardElevation = cardElevation,
            ignoredStickyHeaderKeys = emptySet(),
        )
        is EchoUiNode.Column -> if (canFlattenScreenColumn(root)) {
            emitDeclarativeScreenColumn(
                listState = listState,
                column = root,
                uiContext = uiContext,
                standardCardColors = standardCardColors,
                highlightedCardColors = highlightedCardColors,
                cardElevation = cardElevation,
            )
        } else {
            emitDeclarativeScreenNodeItem(
                listState = listState,
                key = "ext-screen-body",
                contentType = "declarative-screen",
                node = root,
                uiContext = uiContext,
            )
        }
        else -> emitDeclarativeScreenNodeItem(
            listState = listState,
            key = "ext-screen-body",
            contentType = "declarative-screen",
            node = root,
            uiContext = uiContext,
        )
    }
}

private fun canFlattenScreenColumn(column: EchoUiNode.Column): Boolean {
    val defaultAlignment = column.alignment == UiAlignment.Start || column.alignment == UiAlignment.SpaceBetween
    val hasExplicitHorizontalPadding = column.horizontalPaddingDp != null || column.paddingDp > 0
    return defaultAlignment && !hasExplicitHorizontalPadding
}

private sealed interface ScreenColumnSegment {
    data class CardRun(val startIndex: Int, val cards: List<IndexedValue<EchoUiNode.Card>>) : ScreenColumnSegment
    data class SingleNode(val index: Int, val node: EchoUiNode) : ScreenColumnSegment
}

private fun partitionScreenColumnSegments(children: List<EchoUiNode>): List<ScreenColumnSegment> {
    val segments = mutableListOf<ScreenColumnSegment>()
    var i = 0
    while (i < children.size) {
        val child = children[i]
        if (child is EchoUiNode.Card) {
            val start = i
            val run = mutableListOf<IndexedValue<EchoUiNode.Card>>()
            while (i < children.size) {
                val card = children[i] as? EchoUiNode.Card ?: break
                run += IndexedValue(i, card)
                i++
            }
            segments += ScreenColumnSegment.CardRun(start, run)
        } else {
            segments += ScreenColumnSegment.SingleNode(i, child)
            i++
        }
    }
    return segments
}

private fun LazyListScope.emitDeclarativeScreenColumn(
    listState: LazyListState,
    column: EchoUiNode.Column,
    uiContext: DeclarativeUiContext,
    standardCardColors: CardColors,
    highlightedCardColors: CardColors,
    cardElevation: CardElevation,
) {
    val verticalPadding = (column.verticalPaddingDp ?: column.paddingDp).coerceIn(0, 32).dp
    val spacing = column.spacingDp.coerceIn(0, 32).dp
    val segments = partitionScreenColumnSegments(column.children)
    val allScreenKeys = buildSet<Any> {
        if (verticalPadding > 0.dp) {
            add("ext-screen-pad-top")
            add("ext-screen-pad-bottom")
        }
        segments.forEachIndexed { segIdx, segment ->
            if (segIdx > 0 && spacing > 0.dp) add("ext-screen-gap-$segIdx")
            when (segment) {
                is ScreenColumnSegment.CardRun -> segment.cards.forEach { [idx, _] -> add("ext-screen-card-$idx") }
                is ScreenColumnSegment.SingleNode -> add("ext-screen-node-${segment.index}")
            }
        }
    }
    if (verticalPadding > 0.dp) {
        item(key = "ext-screen-pad-top", contentType = "spacer") {
            Spacer(Modifier.height(verticalPadding))
        }
    }
    segments.forEachIndexed { segIdx, segment ->
        if (segIdx > 0 && spacing > 0.dp) {
            item(key = "ext-screen-gap-$segIdx", contentType = "spacer") {
                Spacer(Modifier.height(spacing))
            }
        }
        when (segment) {
            is ScreenColumnSegment.CardRun -> emitDeclarativeScreenCardGroup(
                listState = listState,
                cards = segment.cards,
                uiContext = uiContext,
                standardCardColors = standardCardColors,
                highlightedCardColors = highlightedCardColors,
                cardElevation = cardElevation,
                ignoredStickyHeaderKeys = allScreenKeys,
            )
            is ScreenColumnSegment.SingleNode -> emitDeclarativeScreenNodeItem(
                listState = listState,
                key = "ext-screen-node-${segment.index}",
                contentType = "declarative-node",
                node = segment.node,
                uiContext = uiContext,
            )
        }
    }
    if (verticalPadding > 0.dp) {
        item(key = "ext-screen-pad-bottom", contentType = "spacer") {
            Spacer(Modifier.height(verticalPadding))
        }
    }
}

private fun LazyListScope.emitDeclarativeScreenCardGroup(
    listState: LazyListState,
    cards: List<IndexedValue<EchoUiNode.Card>>,
    uiContext: DeclarativeUiContext,
    standardCardColors: CardColors,
    highlightedCardColors: CardColors,
    cardElevation: CardElevation,
    ignoredStickyHeaderKeys: Set<Any>,
) {
    val cardModifier = Modifier.padding(horizontal = MaterialGroupDefaults.HorizontalPadding)
    materialGroup(
        lazyListState = listState,
        roundedCornerRadius = MaterialGroupDefaults.OuterRadius,
        gap = MaterialGroupDefaults.CardGap,
        ignoredStickyHeaderKeys = ignoredStickyHeaderKeys,
    ) {
        cards.forEach { [idx, cardNode] ->
            card(
                key = "ext-screen-card-$idx",
                contentType = "declarative-card",
                colors = if (cardNode.highlighted) highlightedCardColors else standardCardColors,
                elevation = cardElevation,
                modifier = cardModifier,
            ) {
                EchoUiCardBody(node = cardNode, ctx = uiContext)
            }
        }
    }
}

private fun LazyListScope.emitDeclarativeScreenNodeItem(
    listState: LazyListState,
    key: String,
    contentType: String,
    node: EchoUiNode,
    uiContext: DeclarativeUiContext,
) {
    item(key = key, contentType = contentType) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MaterialGroupDefaults.HorizontalPadding)
                .stickyHeaderEdgeMask(
                    state = listState,
                    key = key,
                    clipAfterContentPadding = true,
                ),
        ) {
            EchoUiNodeView(node = node, ctx = uiContext)
        }
    }
}

private fun filterEchoUiNode(node: EchoUiNode, query: String): EchoUiNode? = when (node) {
    is EchoUiNode.Column -> {
        val kept = filterUiChildren(node.children, query)
        if (kept.isEmpty()) null else node.copy(children = kept)
    }
    is EchoUiNode.Row -> {
        val kept = filterUiChildren(node.children, query)
        if (kept.isEmpty()) null else node.copy(children = kept)
    }
    is EchoUiNode.FlowRow -> {
        val kept = filterUiChildren(node.children, query)
        if (kept.isEmpty()) null else node.copy(children = kept)
    }
    is EchoUiNode.Card -> {
        val headerMatches = node.title?.contains(query, ignoreCase = true) == true ||
            node.subtitle?.contains(query, ignoreCase = true) == true
        if (headerMatches) {
            node
        } else {
            val kept = filterUiChildren(node.children, query)
            if (kept.isEmpty()) null else node.copy(children = kept)
        }
    }
    is EchoUiNode.ListItem -> {
        val matches = node.title.contains(query, ignoreCase = true) ||
            node.subtitle?.contains(query, ignoreCase = true) == true ||
            node.trailingText?.contains(query, ignoreCase = true) == true
        if (matches) node else null
    }
    is EchoUiNode.SwitchRow -> {
        val matches = node.title.contains(query, ignoreCase = true) ||
            node.subtitle?.contains(query, ignoreCase = true) == true
        if (matches) node else null
    }
    is EchoUiNode.Chip -> if (node.label.contains(query, ignoreCase = true)) node else null
    is EchoUiNode.Button -> if (node.label.contains(query, ignoreCase = true)) node else null
    is EchoUiNode.Text -> if (node.text.contains(query, ignoreCase = true)) node else null
    is EchoUiNode.TextField -> {
        val matches = node.label.contains(query, ignoreCase = true) ||
            node.hint?.contains(query, ignoreCase = true) == true ||
            node.value.contains(query, ignoreCase = true)
        if (matches) node else null
    }
    is EchoUiNode.ProgressBar -> {
        if (node.label?.contains(query, ignoreCase = true) == true) node else null
    }
    is EchoUiNode.Icon,
    is EchoUiNode.IconButton,
    is EchoUiNode.Image,
    EchoUiNode.Divider,
    is EchoUiNode.Spacer,
    -> null
}

private fun filterUiChildren(children: List<EchoUiNode>, query: String): List<EchoUiNode> =
    children.mapNotNull { child -> filterEchoUiNode(child, query) }

internal sealed interface LiveBlockOverride {
    data object None : LiveBlockOverride
    data object Empty : LiveBlockOverride
    data class Loaded(val root: EchoUiNode) : LiveBlockOverride
}

internal data class LiveBlockState(
    val baseFeedRoot: EchoUiNode,
    val override: LiveBlockOverride = LiveBlockOverride.None,
)

internal fun resolveEffectiveFeedBlockRoot(
    liveState: LiveBlockState,
    feedRoot: EchoUiNode,
): EchoUiNode? {
    if (liveState.baseFeedRoot != feedRoot) return feedRoot
    return when (val override = liveState.override) {
        LiveBlockOverride.None -> feedRoot
        LiveBlockOverride.Empty -> null
        is LiveBlockOverride.Loaded -> override.root
    }
}

/**
 * Renders an inline [FeedItem.Custom] immediately from [FeedItem.Custom.root] with zero initial RPC,
 * while optionally observing invalidations and dispatching interactive actions against [FeedItem.Custom.surfaceId].
 */
@Composable
internal fun ExtensionFeedCustomBlock(
    extension: ManagedExtension,
    item: FeedItem.Custom,
    extensionComponent: ExtensionComponent,
    onMessage: (String) -> Unit,
    onRefreshFeed: (() -> Unit)? = null,
    onNavigateToScreen: ((screenId: String, payload: String?) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val handle = extension.handle
    val scope = rememberCoroutineScope()
    val resolvedSurfaceId = item.surfaceId ?: item.id
    val observeInvalidation = item.surfaceId != null
    // Key liveState on stable block identity (NOT item.root) so the long-lived refresh
    // LaunchedEffect never keeps writing updates into a discarded MutableState after a feed reload.
    var liveState by remember(extension.id, item.id, resolvedSurfaceId) {
        mutableStateOf(LiveBlockState(baseFeedRoot = item.root))
    }
    var hadActiveProgress by remember(extension.id, item.id, resolvedSurfaceId) {
        mutableStateOf(false)
    }
    val latestFeedRoot by rememberUpdatedState(item.root)
    val busyState = rememberDeclarativeBusyState(extension.id, item.id, item.surfaceId)
    val fieldStore = rememberDeclarativeUiFieldStore(extension.id, item.id, item.surfaceId)
    val hasDirtyFields by remember(fieldStore) {
        derivedStateOf { fieldStore.hasDirtyFields() }
    }
    BlockDesktopUnmountEffect(blocked = busyState.inFlightAction != null || hasDirtyFields)

    val refreshTriggers = remember(extension.id, handle, resolvedSurfaceId) {
        Channel<Unit>(Channel.CONFLATED)
    }
    val requestRefresh: () -> Unit = remember(refreshTriggers) {
        { refreshTriggers.trySend(Unit).let {} }
    }
    val hasActiveProgress = observeInvalidation &&
        !extensionComponent.activeExtensionProgress[extension.id].isNullOrEmpty()
    val latestHasActiveProgress by rememberUpdatedState(hasActiveProgress)

    LaunchedEffect(extension.id, resolvedSurfaceId, observeInvalidation, refreshTriggers, hasActiveProgress) {
        if (!observeInvalidation) return@LaunchedEffect
        if (hasActiveProgress) {
            hadActiveProgress = true
            requestRefresh()
        } else if (hadActiveProgress) {
            hadActiveProgress = false
            requestRefresh()
        }
    }

    LaunchedEffect(extension.id, resolvedSurfaceId, observeInvalidation, refreshTriggers, extensionComponent) {
        if (!observeInvalidation) return@LaunchedEffect
        extensionComponent.events.collect { emitted ->
            if (emitted.extensionId != extension.id) return@collect
            val invalidated = emitted.event as? ExtensionEvent.UiInvalidated ?: return@collect
            if (invalidated.surfaceId == null || invalidated.surfaceId == resolvedSurfaceId) {
                requestRefresh()
            }
        }
    }

    LaunchedEffect(extension.id, item.id, handle, resolvedSurfaceId, observeInvalidation) {
        if (handle == null) return@LaunchedEffect
        while (true) {
            awaitCoalescedRefresh(refreshTriggers) { observeInvalidation && latestHasActiveProgress }
            runCatchingNonCancellation { handle.loadUiSurface(resolvedSurfaceId) }
                .onSuccess { loaded ->
                    val nextOverride = if (loaded != null) {
                        LiveBlockOverride.Loaded(loaded.root)
                    } else {
                        LiveBlockOverride.Empty
                    }
                    liveState = LiveBlockState(
                        baseFeedRoot = latestFeedRoot,
                        override = nextOverride,
                    )
                }
                .onFailure { err ->
                    echoPlatformLog(
                        EchoLogLevel.Warn,
                        "EchoUi",
                        "Failed to refresh feed block '$resolvedSurfaceId' for '${extension.id}': " +
                            (err.message ?: err::class.simpleName),
                        err,
                    )
                }
        }
    }

    val openCustomScreen = LocalOpenExtensionCustomScreen.current
    val latestOnNavigateToScreen by rememberUpdatedState(onNavigateToScreen)
    val latestOpenCustomScreen by rememberUpdatedState(openCustomScreen)
    val effectiveNavigateTo: (String, String?) -> Unit = remember(extension.id) {
        { target, navPayload ->
            val screenId = normalizeCustomScreenId(target)
            if (screenId.isNotEmpty()) {
                val explicit = latestOnNavigateToScreen
                if (explicit != null) {
                    explicit(screenId, navPayload)
                } else {
                    latestOpenCustomScreen?.invoke(extension.id, screenId, navPayload, null)
                }
            }
        }
    }
    val dispatchAction = rememberDeclarativeActionDispatcher(
        handle = handle,
        surfaceId = resolvedSurfaceId,
        scope = scope,
        getInFlightAction = { busyState.inFlightAction },
        setInFlightAction = { next ->
            busyState.inFlightAction = next
            if (next == null) busyState.visibleBusyAction = null
        },
        revealBusyAction = { action ->
            if (busyState.inFlightAction == action) {
                busyState.visibleBusyAction = action
            }
        },
        snapshotValues = fieldStore::snapshotValues,
        onMessage = onMessage,
        onRefresh = requestRefresh,
        onRefreshFeed = onRefreshFeed,
        onNavigateTo = effectiveNavigateTo,
        onPopBack = null,
        onClose = null,
    )
    val uiContext = DeclarativeUiContext(
        visibleBusyAction = busyState.visibleBusyAction,
        fieldStates = fieldStore.fieldStates,
        revealedSecrets = fieldStore.revealedSecrets,
        seededInitialValues = fieldStore.seededInitialValues,
        onAction = dispatchAction,
        useFeedCardSurface = true,
    )

    val effectiveNode = resolveEffectiveFeedBlockRoot(liveState, item.root) ?: return

    Box(modifier = modifier.fillMaxWidth()) {
        EchoUiNodeView(
            node = effectiveNode,
            ctx = uiContext,
        )
    }
}

@Composable
private fun DeclarativeUiEmptyPlaceholder(
    isLoading: Boolean,
    loadError: String?,
    showLoadingPlaceholder: Boolean,
    showErrorState: Boolean,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (isLoading && showLoadingPlaceholder) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .padding(vertical = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            LoadingIndicator(modifier = Modifier.size(32.dp))
        }
        return
    }
    if (loadError != null && showErrorState) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = loadError,
                style = typography.bodySmall,
                color = colorScheme.error,
            )
            OutlinedButton(onClick = onRetry, shapes = ButtonDefaults.shapes()) {
                Text("Retry")
            }
        }
    }
}

@Composable
private fun rememberDeclarativeActionDispatcher(
    handle: EchoExtensionHandle?,
    surfaceId: String,
    scope: CoroutineScope,
    getInFlightAction: () -> ActiveDeclarativeAction?,
    setInFlightAction: (ActiveDeclarativeAction?) -> Unit,
    revealBusyAction: (ActiveDeclarativeAction) -> Unit,
    snapshotValues: () -> Map<String, String>,
    onMessage: (String) -> Unit,
    onRefresh: () -> Unit,
    onRefreshFeed: (() -> Unit)?,
    onNavigateTo: ((target: String, payload: String?) -> Unit)?,
    onPopBack: (() -> Unit)?,
    onClose: (() -> Unit)?,
    onCloseMessage: ((String) -> Unit)? = null,
): (String, String?) -> Unit {
    val latestOnMessage by rememberUpdatedState(onMessage)
    val latestOnCloseMessage by rememberUpdatedState(onCloseMessage)
    val latestOnRefresh by rememberUpdatedState(onRefresh)
    val latestOnRefreshFeed by rememberUpdatedState(onRefreshFeed)
    val latestOnNavigateTo by rememberUpdatedState(onNavigateTo)
    val latestOnPopBack by rememberUpdatedState(onPopBack)
    val latestOnClose by rememberUpdatedState(onClose)
    val latestGetInFlight by rememberUpdatedState(getInFlightAction)
    val latestSetInFlight by rememberUpdatedState(setInFlightAction)
    val latestRevealBusy by rememberUpdatedState(revealBusyAction)
    val latestSnapshot by rememberUpdatedState(snapshotValues)
    return remember(handle, surfaceId, scope) {
        { actionId, payload ->
            if (handle != null && latestGetInFlight() == null) {
                val action = ActiveDeclarativeAction(actionId, payload)
                latestSetInFlight(action)
                val values = latestSnapshot()
                scope.launch {
                    runDeclarativeAction(
                        handle = handle,
                        surfaceId = surfaceId,
                        action = action,
                        values = values,
                        onMessage = latestOnMessage,
                        onCloseMessage = latestOnCloseMessage,
                        onRefresh = latestOnRefresh,
                        onRefreshFeed = latestOnRefreshFeed,
                        onNavigateTo = latestOnNavigateTo,
                        onPopBack = latestOnPopBack,
                        onClose = latestOnClose,
                        setInFlightAction = latestSetInFlight,
                        revealBusyAction = latestRevealBusy,
                    )
                }
            }
        }
    }
}

private suspend fun runDeclarativeAction(
    handle: EchoExtensionHandle,
    surfaceId: String,
    action: ActiveDeclarativeAction,
    values: Map<String, String>,
    onMessage: (String) -> Unit,
    onCloseMessage: ((String) -> Unit)?,
    onRefresh: () -> Unit,
    onRefreshFeed: (() -> Unit)?,
    onNavigateTo: ((target: String, payload: String?) -> Unit)?,
    onPopBack: (() -> Unit)?,
    onClose: (() -> Unit)?,
    setInFlightAction: (ActiveDeclarativeAction?) -> Unit,
    revealBusyAction: (ActiveDeclarativeAction) -> Unit,
) {
    val result = coroutineScope {
        val revealJob = launch {
            delay(BUSY_INDICATOR_DELAY_MS.milliseconds)
            revealBusyAction(action)
        }
        try {
            runCatchingNonCancellation {
                handle.invokeUiAction(surfaceId, action.actionId, action.payload, values)
            }
        } finally {
            revealJob.cancel()
            setInFlightAction(null)
        }
    }
    result.onSuccess { response ->
        val message = response.message?.takeIf(String::isNotBlank)
        if (response.refreshFeed) onRefreshFeed?.invoke()
        val navTarget = response.navigateTo?.takeIf(String::isNotBlank)
        when {
            response.close -> {
                if (message != null) (onCloseMessage ?: onMessage)(message)
                onClose?.invoke()
            }
            response.popBack -> {
                if (message != null) onMessage(message)
                onPopBack?.invoke()
            }
            navTarget != null -> {
                if (message != null) onMessage(message)
                onNavigateTo?.invoke(navTarget, response.navigatePayload)
            }
            else -> {
                if (message != null) onMessage(message)
                if (response.refresh) onRefresh()
            }
        }
    }.onFailure { err ->
        onMessage(err.message ?: "Action failed")
    }
}

private fun resolveContainerPadding(
    paddingDp: Int,
    horizontalPaddingDp: Int?,
    verticalPaddingDp: Int?,
    applyBareHorizontalDefault: Boolean,
): Pair<Dp, Dp> {
    val explicitHorizontal = horizontalPaddingDp ?: paddingDp.takeIf { it > 0 }
    val horizontal = when {
        explicitHorizontal != null -> explicitHorizontal.coerceIn(0, 32).dp
        applyBareHorizontalDefault -> DeclarativeBareHorizontalPadding
        else -> 0.dp
    }
    val vertical = (verticalPaddingDp ?: paddingDp).coerceIn(0, 32).dp
    return horizontal to vertical
}

@Composable
private fun EchoUiNodeView(
    node: EchoUiNode,
    ctx: DeclarativeUiContext,
) {
    val bareMod = if (ctx.isHorizontallyInset) {
        Modifier
    } else {
        Modifier.padding(horizontal = DeclarativeBareHorizontalPadding)
    }
    when (node) {
        is EchoUiNode.Column -> EchoUiColumnView(node, ctx)
        is EchoUiNode.Row -> EchoUiRowView(node, ctx)
        is EchoUiNode.FlowRow -> EchoUiFlowRowView(node, ctx)
        is EchoUiNode.Card -> EchoUiCardView(node, ctx)
        is EchoUiNode.Text -> EchoUiTextView(node, bareMod)
        is EchoUiNode.TextField -> EchoUiTextFieldView(node, ctx, bareMod)
        is EchoUiNode.Icon -> EchoUiIconView(node, bareMod)
        is EchoUiNode.Image -> EchoUiImageView(node, bareMod)
        is EchoUiNode.ProgressBar -> EchoUiProgressBarView(node, bareMod)
        is EchoUiNode.Button -> EchoUiButtonView(node, ctx.visibleBusyAction, ctx.onAction, bareMod)
        is EchoUiNode.IconButton -> EchoUiIconButtonView(node, ctx.visibleBusyAction, ctx.onAction, bareMod)
        is EchoUiNode.ListItem -> EchoUiListItemView(node, ctx.visibleBusyAction, ctx.onAction, bareMod)
        is EchoUiNode.SwitchRow -> EchoUiSwitchRowView(node, ctx.visibleBusyAction, ctx.onAction, bareMod)
        is EchoUiNode.Chip -> EchoUiChipView(node, ctx.visibleBusyAction, ctx.onAction, bareMod)
        EchoUiNode.Divider -> HorizontalDivider(
            modifier = bareMod,
            color = colorScheme.outlineVariant.copy(alpha = 0.5f),
        )
        is EchoUiNode.Spacer -> Spacer(Modifier.size(node.sizeDp.coerceIn(0, 64).dp))
    }
}

@Composable
private fun EchoUiColumnView(
    node: EchoUiNode.Column,
    ctx: DeclarativeUiContext,
) {
    val horizontal = when (node.alignment) {
        UiAlignment.Center -> Alignment.CenterHorizontally
        UiAlignment.End -> Alignment.End
        UiAlignment.Start, UiAlignment.SpaceBetween -> Alignment.Start
    }
    val explicitHorizontal = node.horizontalPaddingDp ?: node.paddingDp.takeIf { it > 0 }
    val horizontalPadding = (explicitHorizontal ?: 0).coerceIn(0, 32).dp
    val verticalPadding = (node.verticalPaddingDp ?: node.paddingDp).coerceIn(0, 32).dp
    val childCtx = if (explicitHorizontal != null && !ctx.isHorizontallyInset) {
        ctx.copy(isHorizontallyInset = true)
    } else {
        ctx
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding, vertical = verticalPadding),
        verticalArrangement = Arrangement.spacedBy(node.spacingDp.coerceIn(0, 32).dp),
        horizontalAlignment = horizontal,
    ) {
        for (child in node.children) {
            EchoUiNodeView(child, childCtx)
        }
    }
}

@Composable
private fun EchoUiRowView(
    node: EchoUiNode.Row,
    ctx: DeclarativeUiContext,
) {
    val spacing = node.spacingDp.coerceIn(0, 32).dp
    val arrangement = when (node.alignment) {
        UiAlignment.Center -> Arrangement.spacedBy(spacing, Alignment.CenterHorizontally)
        UiAlignment.End -> Arrangement.spacedBy(spacing, Alignment.End)
        UiAlignment.SpaceBetween -> Arrangement.SpaceBetween
        UiAlignment.Start -> Arrangement.spacedBy(spacing, Alignment.Start)
    }
    val [horizontalPadding, verticalPadding] = resolveContainerPadding(
        paddingDp = node.paddingDp,
        horizontalPaddingDp = node.horizontalPaddingDp,
        verticalPaddingDp = node.verticalPaddingDp,
        applyBareHorizontalDefault = !ctx.isHorizontallyInset,
    )
    val childCtx = if (ctx.isHorizontallyInset) ctx else ctx.copy(isHorizontallyInset = true)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding, vertical = verticalPadding),
        horizontalArrangement = arrangement,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (child in node.children) {
            EchoUiNodeView(child, childCtx)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EchoUiFlowRowView(
    node: EchoUiNode.FlowRow,
    ctx: DeclarativeUiContext,
) {
    val spacing = node.spacingDp.coerceIn(0, 24).dp
    val [horizontalPadding, verticalPadding] = resolveContainerPadding(
        paddingDp = node.paddingDp,
        horizontalPaddingDp = node.horizontalPaddingDp,
        verticalPaddingDp = node.verticalPaddingDp,
        applyBareHorizontalDefault = !ctx.isHorizontallyInset,
    )
    val childCtx = if (ctx.isHorizontallyInset) ctx else ctx.copy(isHorizontallyInset = true)
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding, vertical = verticalPadding),
        horizontalArrangement = Arrangement.spacedBy(spacing),
        verticalArrangement = Arrangement.spacedBy(spacing),
    ) {
        for (child in node.children) {
            EchoUiNodeView(child, childCtx)
        }
    }
}

@Composable
private fun EchoUiCardView(
    node: EchoUiNode.Card,
    ctx: DeclarativeUiContext,
) {
    val colors = when {
        node.highlighted -> CardDefaults.cardColors(
            containerColor = colorScheme.secondaryContainer.copy(alpha = 0.45f),
            contentColor = colorScheme.onSurface,
        )
        ctx.useFeedCardSurface -> CardDefaults.cardColors(
            containerColor = colorScheme.surfaceContainerHigh,
            contentColor = colorScheme.onSurface,
        )
        else -> MaterialGroupDefaults.surfaceCardColors()
    }
    val cornerRadius = if (ctx.useFeedCardSurface) {
        16.dp
    } else {
        MaterialGroupDefaults.OuterRadius
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(cornerRadius),
        colors = colors,
    ) {
        EchoUiCardBody(node = node, ctx = ctx)
    }
}

@Composable
private fun EchoUiCardBody(
    node: EchoUiNode.Card,
    ctx: DeclarativeUiContext,
) {
    val childCtx = if (ctx.isHorizontallyInset) ctx else ctx.copy(isHorizontallyInset = true)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (!node.title.isNullOrBlank() || !node.subtitle.isNullOrBlank()) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                node.title?.takeIf(String::isNotBlank)?.let { title ->
                    Text(
                        text = title,
                        style = typography.titleSmall,
                        color = colorScheme.onSurface,
                    )
                }
                node.subtitle?.takeIf(String::isNotBlank)?.let { subtitle ->
                    Text(
                        text = subtitle,
                        style = typography.bodySmall,
                        color = colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        for (child in node.children) {
            EchoUiNodeView(child, childCtx)
        }
    }
}

@Composable
private fun EchoUiTextFieldView(
    node: EchoUiNode.TextField,
    ctx: DeclarativeUiContext,
    modifier: Modifier = Modifier,
) {
    val state = ctx.fieldStates.getOrPut(node.key) {
        ctx.seededInitialValues[node.key] = node.value
        TextFieldState(initialText = node.value)
    }
    LaunchedEffect(node.key, node.value) {
        val previous = ctx.seededInitialValues[node.key]
        if (previous != node.value) {
            ctx.seededInitialValues[node.key] = node.value
            state.setTextAndPlaceCursorAtEnd(node.value)
        }
    }
    val enabled = node.enabled && ctx.visibleBusyAction == null
    if (node.secret) {
        val revealed = ctx.revealedSecrets[node.key] == true
        EchoSecretTextField(
            state = state,
            revealed = revealed,
            onToggleReveal = { ctx.revealedSecrets[node.key] = !revealed },
            modifier = modifier,
            enabled = enabled,
            label = node.label,
            placeholder = node.hint,
        )
        return
    }
    OutlinedTextField(
        state = state,
        enabled = enabled,
        label = { Text(node.label) },
        placeholder = node.hint?.let { hint -> { Text(hint) } },
        lineLimits = if (node.multiline) {
            TextFieldLineLimits.MultiLine(minHeightInLines = 3, maxHeightInLines = 6)
        } else {
            TextFieldLineLimits.SingleLine
        },
        textStyle = typography.bodyLarge.copy(lineHeightStyle = EchoTextFieldLineHeightStyle),
        shape = RoundedCornerShape(16.dp),
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
private fun EchoUiTextView(
    node: EchoUiNode.Text,
    modifier: Modifier = Modifier,
) {
    val baseStyle = resolveUiTextStyle(node.style)
    val style = if (node.monospace) baseStyle.copy(fontFamily = FontFamily.Monospace) else baseStyle
    val color = resolveUiColor(node.color)
    Text(
        text = node.text,
        style = style,
        color = color,
        maxLines = node.maxLines?.coerceAtLeast(1) ?: Int.MAX_VALUE,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

@Composable
private fun EchoUiIconView(
    node: EchoUiNode.Icon,
    modifier: Modifier = Modifier,
) {
    Icon(
        painter = painterResource(resolveUiIcon(node.icon)),
        contentDescription = null,
        tint = resolveUiColor(node.tint),
        modifier = modifier.size(node.sizeDp.coerceIn(12, 48).dp),
    )
}

@Composable
private fun EchoUiImageView(
    node: EchoUiNode.Image,
    modifier: Modifier = Modifier,
) {
    val heightModifier = node.heightDp?.let { Modifier.height(it.coerceIn(24, 360).dp) } ?: Modifier.height(140.dp)
    BetterImage(
        model = { node.url },
        contentDescription = node.contentDescription,
        modifier = modifier
            .fillMaxWidth()
            .then(heightModifier)
            .clip(RoundedCornerShape(node.roundedDp.coerceIn(0, 32).dp)),
    )
}

@Composable
private fun EchoUiProgressBarView(
    node: EchoUiNode.ProgressBar,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        node.label?.takeIf(String::isNotBlank)?.let { label ->
            Text(
                text = label,
                style = typography.bodySmall,
                color = colorScheme.onSurfaceVariant,
            )
        }
        val fraction = node.progress
        if (fraction == null) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        } else {
            LinearProgressIndicator(
                progress = { fraction.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun EchoUiButtonView(
    node: EchoUiNode.Button,
    visibleBusyAction: ActiveDeclarativeAction?,
    onAction: (String, String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val enabled = node.enabled && visibleBusyAction == null
    val isThisButtonBusy = visibleBusyAction?.matches(node.actionId, node.payload) == true
    val mod = if (node.fillWidth) modifier.fillMaxWidth() else modifier
    val onClick = { onAction(node.actionId, node.payload) }
    val content: @Composable () -> Unit = {
        if (isThisButtonBusy) {
            LoadingIndicator(
                modifier = Modifier.size(18.dp),
                color = LocalContentColor.current,
            )
            Spacer(Modifier.width(8.dp))
        } else {
            node.icon?.let { icon ->
                Icon(
                    painter = painterResource(resolveUiIcon(icon)),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
            }
        }
        Text(text = node.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    when (node.style) {
        UiButtonStyle.Filled -> Button(
            onClick = onClick,
            enabled = enabled,
            shapes = ButtonDefaults.shapes(),
            modifier = mod,
        ) { content() }

        UiButtonStyle.Tonal -> FilledTonalButton(
            onClick = onClick,
            enabled = enabled,
            shapes = ButtonDefaults.shapes(),
            modifier = mod,
        ) { content() }

        UiButtonStyle.Outlined -> OutlinedButton(
            onClick = onClick,
            enabled = enabled,
            shapes = ButtonDefaults.shapes(),
            modifier = mod,
        ) { content() }

        UiButtonStyle.Text -> TextButton(
            onClick = onClick,
            enabled = enabled,
            shapes = ButtonDefaults.shapes(),
            modifier = mod,
        ) { content() }

        UiButtonStyle.Destructive -> Button(
            onClick = onClick,
            enabled = enabled,
            shapes = ButtonDefaults.shapes(),
            colors = ButtonDefaults.buttonColors(
                containerColor = colorScheme.errorContainer,
                contentColor = colorScheme.onErrorContainer,
            ),
            modifier = mod,
        ) { content() }
    }
}

@Composable
private fun EchoUiIconButtonView(
    node: EchoUiNode.IconButton,
    visibleBusyAction: ActiveDeclarativeAction?,
    onAction: (String, String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    IconButton(
        onClick = { onAction(node.actionId, node.payload) },
        enabled = node.enabled && visibleBusyAction == null,
        modifier = modifier,
    ) {
        if (visibleBusyAction?.matches(node.actionId, node.payload) == true) {
            LoadingIndicator(
                modifier = Modifier.size(20.dp),
                color = resolveUiColor(node.tint),
            )
        } else {
            Icon(
                painter = painterResource(resolveUiIcon(node.icon)),
                contentDescription = node.contentDescription,
                tint = resolveUiColor(node.tint),
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun EchoUiListItemView(
    node: EchoUiNode.ListItem,
    visibleBusyAction: ActiveDeclarativeAction?,
    onAction: (String, String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val rowActionId = node.actionId
    val clickableMod = if (rowActionId != null) {
        Modifier.clickable(enabled = visibleBusyAction == null) {
            onAction(rowActionId, node.payload)
        }
    } else {
        Modifier
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .then(clickableMod)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        node.leadingIcon?.let { icon ->
            Icon(
                painter = painterResource(resolveUiIcon(icon)),
                contentDescription = null,
                tint = colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = node.title,
                style = typography.bodyMedium,
                color = colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            node.subtitle?.takeIf(String::isNotBlank)?.let { subtitle ->
                Text(
                    text = subtitle,
                    style = typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        node.trailingText?.takeIf(String::isNotBlank)?.let { trailing ->
            Text(
                text = trailing,
                style = typography.labelMedium,
                color = colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        val trailingId = node.trailingActionId
        val trailingIcon = node.trailingActionIcon
        if (trailingId != null && trailingIcon != null) {
            IconButton(
                onClick = { onAction(trailingId, node.trailingActionPayload) },
                enabled = visibleBusyAction == null,
            ) {
                Icon(
                    painter = painterResource(resolveUiIcon(trailingIcon)),
                    contentDescription = null,
                    tint = colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun EchoUiSwitchRowView(
    node: EchoUiNode.SwitchRow,
    visibleBusyAction: ActiveDeclarativeAction?,
    onAction: (String, String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val enabled = node.enabled && visibleBusyAction == null
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled) {
                onAction(node.actionId, (!node.checked).toString())
            }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(text = node.title, style = typography.bodyMedium, color = colorScheme.onSurface)
            node.subtitle?.takeIf(String::isNotBlank)?.let { subtitle ->
                Text(text = subtitle, style = typography.bodySmall, color = colorScheme.onSurfaceVariant)
            }
        }
        Switch(
            checked = node.checked,
            enabled = enabled,
            onCheckedChange = { next -> onAction(node.actionId, next.toString()) },
        )
    }
}

@Composable
private fun EchoUiChipView(
    node: EchoUiNode.Chip,
    visibleBusyAction: ActiveDeclarativeAction?,
    onAction: (String, String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    FilterChip(
        selected = node.selected,
        enabled = node.actionId != null && visibleBusyAction == null,
        onClick = { node.actionId?.let { id -> onAction(id, node.payload) } },
        label = { Text(node.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        modifier = modifier,
        leadingIcon = node.icon?.let { icon ->
            {
                Icon(
                    painter = painterResource(resolveUiIcon(icon)),
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
            }
        },
    )
}

@Composable
private fun resolveUiTextStyle(style: UiTextStyle): TextStyle = when (style) {
    UiTextStyle.HeadlineSmall -> typography.headlineSmall
    UiTextStyle.TitleMedium -> typography.titleMedium
    UiTextStyle.TitleSmall -> typography.titleSmall
    UiTextStyle.BodyLarge -> typography.bodyLarge
    UiTextStyle.BodyMedium -> typography.bodyMedium
    UiTextStyle.BodySmall -> typography.bodySmall
    UiTextStyle.LabelLarge -> typography.labelLarge
    UiTextStyle.LabelMedium -> typography.labelMedium
    UiTextStyle.LabelSmall -> typography.labelSmall
}

@Composable
private fun resolveUiColor(role: UiColorRole): Color = when (role) {
    UiColorRole.Default, UiColorRole.OnSurface -> colorScheme.onSurface
    UiColorRole.Primary -> colorScheme.primary
    UiColorRole.Secondary -> colorScheme.secondary
    UiColorRole.Tertiary -> colorScheme.tertiary
    UiColorRole.Error -> colorScheme.error
    UiColorRole.OnSurfaceVariant -> colorScheme.onSurfaceVariant
}

private fun resolveUiIcon(icon: UiIcon): DrawableResource = when (icon) {
    UiIcon.Info -> Res.drawable.ic_info
    UiIcon.Warning, UiIcon.Error -> Res.drawable.ic_error
    UiIcon.Check -> Res.drawable.ic_check
    UiIcon.Refresh -> Res.drawable.ic_refresh
    UiIcon.Delete -> Res.drawable.ic_delete
    UiIcon.Folder -> Res.drawable.ic_library_music
    UiIcon.MusicNote -> Res.drawable.ic_music
    UiIcon.Play -> Res.drawable.ic_play_arrow
    UiIcon.Pause -> Res.drawable.ic_pause
    UiIcon.Stop -> Res.drawable.ic_close
    UiIcon.Settings -> Res.drawable.ic_settings
    UiIcon.Storage -> Res.drawable.ic_download
    UiIcon.Speed -> Res.drawable.ic_timer
    UiIcon.Volume -> Res.drawable.ic_volume_up
    UiIcon.Tune -> Res.drawable.ic_tune
    UiIcon.Cloud -> Res.drawable.ic_language
    UiIcon.Download -> Res.drawable.ic_download
    UiIcon.Add -> Res.drawable.ic_add
    UiIcon.Remove -> Res.drawable.ic_close_small
    UiIcon.ChevronRight -> Res.drawable.ic_chevron_right
    UiIcon.OpenInNew -> Res.drawable.ic_open_in_new
}
