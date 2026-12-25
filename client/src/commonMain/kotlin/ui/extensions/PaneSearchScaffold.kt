package dev.brahmkshatriya.echo.app.ui.extensions

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.SearchBarColors
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.SearchBarScrollBehavior
import androidx.compose.material3.SearchBarScrollState
import androidx.compose.material3.SearchBarState
import androidx.compose.material3.SearchBarValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.rememberSearchBarScrollState
import androidx.compose.material3.rememberSearchBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import dev.brahmkshatriya.echo.app.ui.components.ContentOverlayHost
import dev.brahmkshatriya.echo.app.ui.components.EchoTextFieldLineHeightStyle
import dev.brahmkshatriya.echo.app.ui.components.LargeScreenBreakpoint
import dev.brahmkshatriya.echo.app.ui.components.LocalContentOverlayHost
import dev.brahmkshatriya.echo.app.ui.shortcuts.RegisterPaneSearchShortcut
import dev.brahmkshatriya.echo.app.ui.components.SearchBarLeadingIcon
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_close
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource

@Stable
internal class PaneSearchScaffoldState(
    val searchBarState: SearchBarState,
    val searchBarScrollState: SearchBarScrollState,
    val searchTextFieldState: TextFieldState,
    val collapsedTextFieldState: TextFieldState,
    val searchBarScrollBehavior: SearchBarScrollBehavior,
    val collapsedInputTransformation: InputTransformation,
    val expandedFocusRequester: FocusRequester,
    density: Density,
    private val scope: CoroutineScope,
) {
    var paneRootCoords: LayoutCoordinates? = null
        private set
    var collapsedSearchBarRect by mutableStateOf<Rect?>(null)
        private set
    var paneBoundsInOverlay by mutableStateOf<Rect?>(null)
        private set
    var containerWidthPx by mutableIntStateOf(0)
        private set

    val isLargeScreen by derivedStateOf {
        with(density) { containerWidthPx.toDp() >= LargeScreenBreakpoint }
    }

    fun updateCollapsedBounds(rect: Rect) {
        if (collapsedSearchBarRect != rect) collapsedSearchBarRect = rect
    }

    fun updatePaneCoordinates(coords: LayoutCoordinates, overlayHost: ContentOverlayHost?) {
        val width = coords.size.width
        if (containerWidthPx != width) containerWidthPx = width
        paneRootCoords = coords
        syncOverlayBounds(overlayHost)
    }

    fun syncOverlayBounds(overlayHost: ContentOverlayHost?) {
        val overlayRoot = overlayHost?.rootCoords
        val root = paneRootCoords
        if (overlayRoot != null && overlayRoot.isAttached && root != null && root.isAttached) {
            val next = overlayRoot.localBoundingBoxOf(root, clipBounds = false)
            if (paneBoundsInOverlay != next) paneBoundsInOverlay = next
        }
    }

    fun collapse() {
        scope.launch { searchBarState.animateToCollapsed() }
    }

    fun expand() {
        scope.launch { searchBarState.animateToExpanded() }
    }

    fun focusSearch() {
        searchBarScrollState.scrollOffset = 0f
        scope.launch {
            if (searchBarState.targetValue == SearchBarValue.Collapsed) {
                searchBarState.animateToExpanded()
            }
            try {
                expandedFocusRequester.requestFocus()
            } catch (_: IllegalStateException) {
            }
        }
    }
}

@Stable
internal data class PaneSearchBarPalette(
    val outlineColor: Color,
    val inputFieldColors: TextFieldColors,
    val collapsedColors: SearchBarColors,
    val dockedExpandedColors: SearchBarColors,
)

@Composable
internal fun rememberPaneSearchBarPalette(cardColor: Color): PaneSearchBarPalette {
    val outlineColor = colorScheme.outlineVariant.copy(alpha = 0.55f)
    val inputFieldColors = SearchBarDefaults.inputFieldColors(
        focusedContainerColor = cardColor,
        unfocusedContainerColor = cardColor,
        disabledContainerColor = cardColor,
    )
    val collapsedColors = SearchBarDefaults.colors(
        containerColor = cardColor,
        dividerColor = outlineColor,
        inputFieldColors = inputFieldColors,
    )
    val dockedExpandedColors = SearchBarDefaults.colors(
        containerColor = colorScheme.surfaceContainer,
        dividerColor = outlineColor,
        inputFieldColors = inputFieldColors,
    )
    return PaneSearchBarPalette(
        outlineColor = outlineColor,
        inputFieldColors = inputFieldColors,
        collapsedColors = collapsedColors,
        dockedExpandedColors = dockedExpandedColors,
    )
}

@Composable
internal fun rememberPaneSearchScaffoldState(
    searchTextFieldState: TextFieldState,
    canScroll: () -> Boolean = { true },
): PaneSearchScaffoldState {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val overlayHost = LocalContentOverlayHost.current
    val searchBarState = rememberSearchBarState()
    val searchBarScrollState = rememberSearchBarScrollState()
    val collapsedTextFieldState = remember { TextFieldState() }
    val expandedFocusRequester = remember { FocusRequester() }
    val searchBarScrollBehavior = SearchBarDefaults.enterAlwaysSearchBarScrollBehavior(
        scrollState = searchBarScrollState,
        canScroll = canScroll,
    )
    val collapsedInputTransformation = remember(searchTextFieldState, searchBarState, scope) {
        InputTransformation {
            val typed = toString()
            if (typed.isNotEmpty()) {
                // Replace instead of appending to a hidden prior query when typing directly into
                // the collapsed search field.
                searchTextFieldState.setTextAndPlaceCursorAtEnd(typed)
                revertAllChanges()
                scope.launch { searchBarState.animateToExpanded() }
            }
        }
    }
    val state = remember(
        searchBarState,
        searchBarScrollState,
        searchTextFieldState,
        collapsedTextFieldState,
        searchBarScrollBehavior,
        collapsedInputTransformation,
        expandedFocusRequester,
        density,
        scope,
    ) {
        PaneSearchScaffoldState(
            searchBarState = searchBarState,
            searchBarScrollState = searchBarScrollState,
            searchTextFieldState = searchTextFieldState,
            collapsedTextFieldState = collapsedTextFieldState,
            searchBarScrollBehavior = searchBarScrollBehavior,
            collapsedInputTransformation = collapsedInputTransformation,
            expandedFocusRequester = expandedFocusRequester,
            density = density,
            scope = scope,
        )
    }

    RegisterPaneSearchShortcut(state::focusSearch)

    LaunchedEffect(state, overlayHost, overlayHost?.rootCoords) {
        state.syncOverlayBounds(overlayHost)
    }
    LaunchedEffect(state, state.isLargeScreen) {
        if (state.isLargeScreen) {
            state.searchBarScrollState.scrollOffset = 0f
            state.searchBarScrollState.contentOffset = 0f
        }
    }
    LaunchedEffect(state, searchBarState.targetValue) {
        if (searchBarState.targetValue == SearchBarValue.Expanded) {
            state.searchBarScrollState.scrollOffset = 0f
        }
    }
    return state
}

@Composable
internal fun EchoPaneSearchInputField(
    expanded: Boolean,
    scaffoldState: PaneSearchScaffoldState,
    colors: TextFieldColors,
    placeholderText: String,
    searchContentDescription: String,
    onSearch: (String) -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = SearchBarDefaults.inputFieldShape,
    extraTrailingActions: (@Composable RowScope.() -> Unit)? = null,
) {
    val activeQuery = scaffoldState.searchTextFieldState.text.toString()
    val hasActiveQuery = activeQuery.isNotEmpty()
    val showClearButton = hasActiveQuery

    SearchBarDefaults.InputField(
        textFieldState = if (expanded) {
            scaffoldState.searchTextFieldState
        } else {
            scaffoldState.collapsedTextFieldState
        },
        searchBarState = scaffoldState.searchBarState,
        onSearch = onSearch,
        inputTransformation = if (expanded) null else scaffoldState.collapsedInputTransformation,
        shape = shape,
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (expanded) Modifier.focusRequester(scaffoldState.expandedFocusRequester)
                else Modifier,
            )
            .onPreviewKeyEvent { event ->
                if (event.key == Key.Escape && event.type == KeyEventType.KeyDown) {
                    scaffoldState.collapse()
                    true
                } else {
                    false
                }
            },
        colors = colors,
        textStyle = typography.bodyLarge.copy(lineHeightStyle = EchoTextFieldLineHeightStyle),
        placeholder = {
            if (!expanded && hasActiveQuery) {
                Text(
                    text = activeQuery,
                    color = colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Text(
                    text = placeholderText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        leadingIcon = {
            SearchBarLeadingIcon(
                showBackWhenCollapsed = false,
                crossfadeToBack = !scaffoldState.isLargeScreen && expanded,
                searchBarState = scaffoldState.searchBarState,
                searchContentDescription = searchContentDescription,
                backContentDescription = "Close search",
                onBackClick = scaffoldState::collapse,
            )
        },
        trailingIcon = if (showClearButton || extraTrailingActions != null) {
            {
                PaneSearchTrailingIcons(
                    showClearButton = showClearButton,
                    onClear = { scaffoldState.searchTextFieldState.clearText() },
                    extraTrailingActions = extraTrailingActions,
                )
            }
        } else {
            null
        },
    )
}

@Composable
private fun PaneSearchTrailingIcons(
    showClearButton: Boolean,
    onClear: () -> Unit,
    extraTrailingActions: (@Composable RowScope.() -> Unit)?,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (showClearButton) {
            IconButton(
                onClick = onClear,
                shapes = IconButtonDefaults.shapes(),
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_close),
                    contentDescription = "Clear search",
                )
            }
        }
        extraTrailingActions?.invoke(this)
    }
}
