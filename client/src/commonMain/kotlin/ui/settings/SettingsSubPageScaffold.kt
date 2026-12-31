package dev.brahmkshatriya.echo.app.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.SearchBarScrollBehavior
import androidx.compose.material3.SearchBarScrollState
import androidx.compose.material3.Surface
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.rememberSearchBarScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.ui.components.EchoSectionHeader
import dev.brahmkshatriya.echo.app.ui.components.EchoTopBarBackButton
import dev.brahmkshatriya.echo.app.ui.components.EchoTopBarCollapsedHeight
import dev.brahmkshatriya.echo.app.ui.components.EchoTopBarCollapsedHeightWithSubtitle
import dev.brahmkshatriya.echo.app.ui.components.EchoTopBarExpandedExtraBottom
import dev.brahmkshatriya.echo.app.ui.components.EchoTopBarExpandedHeight
import dev.brahmkshatriya.echo.app.ui.components.EchoTopBarExpandedHeightWithSubtitle
import dev.brahmkshatriya.echo.app.ui.components.EchoTopBarTitleBottomPadding
import dev.brahmkshatriya.echo.app.ui.components.ExtensionHeaderBackdropBox
import dev.brahmkshatriya.echo.app.ui.components.KeyTrackedLazyColumn
import dev.brahmkshatriya.echo.app.ui.components.LargeScreenBreakpoint
import dev.brahmkshatriya.echo.app.ui.components.LargeScreenSearchMaxWidth
import dev.brahmkshatriya.echo.app.ui.components.LargeScreenSearchMinWidth
import dev.brahmkshatriya.echo.app.ui.components.LargeScreenSearchSideClearance
import dev.brahmkshatriya.echo.app.ui.components.LazyListFastScrollbar
import dev.brahmkshatriya.echo.app.ui.components.LocalCurrentNavKey
import dev.brahmkshatriya.echo.app.ui.rememberRestorableLazyListState
import dev.brahmkshatriya.echo.app.ui.components.LocalMainBackStack
import dev.brahmkshatriya.echo.app.ui.components.LocalPaneInfo
import dev.brahmkshatriya.echo.app.ui.components.MaterialGroupDefaults
import dev.brahmkshatriya.echo.app.ui.components.ScaledTopAppBar
import dev.brahmkshatriya.echo.app.ui.components.compactSearchTopGapModifier
import dev.brahmkshatriya.echo.app.ui.components.echoLazyItemAnimation
import dev.brahmkshatriya.echo.app.ui.components.hiddenFraction
import dev.brahmkshatriya.echo.app.ui.components.hideWithTopBar
import dev.brahmkshatriya.echo.app.ui.components.isCompactListWindow
import dev.brahmkshatriya.echo.app.ui.components.paneOnly
import dev.brahmkshatriya.echo.app.ui.components.popFrom
import dev.brahmkshatriya.echo.app.ui.components.rememberKeyIndices
import dev.brahmkshatriya.echo.app.ui.components.rememberResponsiveTopAppBarScrollBehavior
import dev.brahmkshatriya.echo.app.ui.components.rememberTopBarAndSearchBarNestedScrollConnection
import dev.brahmkshatriya.echo.app.ui.components.stickyHeaderEdgeMask
import dev.brahmkshatriya.echo.app.ui.components.topBarWheelScroll
import dev.brahmkshatriya.echo.app.ui.extensions.EchoChoiceOption
import dev.brahmkshatriya.echo.app.ui.extensions.EchoInlineSearchField
import dev.brahmkshatriya.echo.app.ui.extensions.EchoSingleChoiceSheet
import dev.brahmkshatriya.echo.app.ui.extensions.ExtensionsSearchScrollEffects
import dev.brahmkshatriya.echo.app.ui.extensions.KeyTrackedLazyColumnJumpEffect
import dev.brahmkshatriya.echo.app.ui.feed.feedScaffoldBodyPadding
import dev.brahmkshatriya.echo.app.ui.feed.rememberHeaderShapeColors
import dev.brahmkshatriya.echo.app.ui.shortcuts.RegisterPaneSearchShortcut
import dev.brahmkshatriya.echo.app.ui.theme.LocalSurfaceColor
import dev.brahmkshatriya.echo.app.ui.theme.SongItemTheme
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_back
import echo.client.generated.resources.ic_close
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

@Composable
internal fun SettingsSectionPage(
    section: AppSettingsSection,
    targetKey: String? = null,
    modifier: Modifier = Modifier,
) {
    when (section) {
        AppSettingsSection.Player -> SettingsPlayerPage(targetKey = targetKey, modifier = modifier)
        AppSettingsSection.LookAndFeel -> SettingsLookPage(targetKey = targetKey, modifier = modifier)
        AppSettingsSection.Other -> SettingsOtherPage(targetKey = targetKey, modifier = modifier)
    }
}

@Composable
internal fun SettingsSubPageScaffold(
    section: AppSettingsSection,
    icon: DrawableResource,
    targetKey: String? = null,
    modifier: Modifier = Modifier,
    content: LazyListScope.(LazyListState) -> Unit,
) {
    val shapeSeed = remember(section) { "echo-settings-${section.name}".hashCode() }
    val shapeColors = rememberHeaderShapeColors(mediaSeed = shapeSeed)
    SettingsSubPageScaffold(
        title = section.title,
        stateKey = "settings:${section.name}",
        destinationId = section,
        shapeSeed = shapeSeed,
        shapeColors = shapeColors,
        icon = {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = colorScheme.primary,
                modifier = Modifier.size(48.dp),
            )
        },
        collapsedIconSize = 24.dp,
        targetKey = targetKey,
        modifier = modifier,
        content = content,
    )
}

@Immutable
internal data class SettingsSubPageSearchBar(
    val query: String,
    val onQueryChange: (String) -> Unit,
    val placeholder: String = "Search",
)

@Composable
internal fun SettingsSubPageScaffold(
    title: String,
    subtitle: String? = null,
    stateKey: String,
    destinationId: Any = stateKey,
    shapeSeed: Int = stateKey.hashCode(),
    shapeColors: List<Color> = rememberHeaderShapeColors(mediaSeed = shapeSeed),
    icon: (@Composable () -> Unit)? = null,
    collapsedIconSize: Dp = 24.dp,
    targetKey: String? = null,
    searchBar: SettingsSubPageSearchBar? = null,
    onNavigateBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    content: LazyListScope.(LazyListState) -> Unit,
) {
    val backStack = LocalMainBackStack.current
    val currentNavKey = LocalCurrentNavKey.current
    val paneInfo = LocalPaneInfo.current
    val density = LocalDensity.current
    val listState = rememberRestorableLazyListState(key = stateKey)
    val keyIndices = rememberKeyIndices(destinationId)
    val compactWindow = isCompactListWindow()
    var containerWidthPx by remember { mutableIntStateOf(0) }
    val isLargeScreen by remember(density) {
        derivedStateOf { with(density) { containerWidthPx.toDp() >= LargeScreenBreakpoint } }
    }
    val searchFocusRequester = remember { FocusRequester() }
    val searchBarScrollState = rememberSearchBarScrollState()
    val searchBarScrollBehavior = SearchBarDefaults.enterAlwaysSearchBarScrollBehavior(
        scrollState = searchBarScrollState,
        canScroll = {
            searchBarScrollState.scrollOffset < 0f ||
                listState.canScrollForward ||
                listState.canScrollBackward
        },
    )
    if (searchBar != null) {
        RegisterPaneSearchShortcut {
            searchBarScrollState.scrollOffset = 0f
            try {
                searchFocusRequester.requestFocus()
            } catch (_: IllegalStateException) {
            }
        }
    }
    val hasCompactSearch = searchBar != null && !isLargeScreen
    LaunchedEffect(hasCompactSearch) {
        if (!hasCompactSearch) {
            searchBarScrollState.scrollOffset = 0f
            searchBarScrollState.contentOffset = 0f
        }
    }
    ExtensionsSearchScrollEffects(
        isLargeScreen = !hasCompactSearch,
        searchBarScrollState = searchBarScrollState,
        listState = listState,
    )
    val searchCardColor = LocalSurfaceColor.current.takeIf { it != Color.Unspecified } ?: colorScheme.surface
    val scrollBehavior = rememberResponsiveTopAppBarScrollBehavior(
        listState = listState,
        hideWhenCompact = compactWindow,
        persistKey = stateKey,
    )
    KeyTrackedLazyColumnJumpEffect(
        destinationId = destinationId,
        listState = listState,
        keyIndices = keyIndices,
        targetKey = targetKey,
    )
    val showBack = onNavigateBack != null || (backStack != null && backStack.size > 1)
    val isSecondaryPane = paneInfo.isMultiPane && !paneInfo.isFirst
    val navIconRes = if (isSecondaryPane) Res.drawable.ic_close else Res.drawable.ic_back
    val navDescription = if (isSecondaryPane) "Close" else "Back"
    val defaultNavigateBack: () -> Unit = remember(backStack, currentNavKey) {
        { backStack?.popFrom(currentNavKey) }
    }
    val navigateBack = onNavigateBack ?: defaultNavigateBack
    val topAndHorizontalInsets = WindowInsets.safeDrawing.paneOnly(
        paneInfo = paneInfo,
        top = true,
        start = true,
        end = true,
    )
    val horizontalInsets = WindowInsets.safeDrawing.paneOnly(
        paneInfo = paneInfo,
        start = true,
        end = true,
    )
    val headerNestedScrollConnection = rememberTopBarAndSearchBarNestedScrollConnection(
        topBarBehavior = scrollBehavior,
        searchBarBehavior = if (hasCompactSearch) searchBarScrollBehavior else null,
    )
    val bodyExtraTop: () -> Dp = {
        val topHidden = if (hasCompactSearch) {
            scrollBehavior.hiddenFraction * searchBarScrollState.hiddenFraction
        } else {
            scrollBehavior.hiddenFraction
        }
        8.dp * topHidden
    }

    SettingsPageSurface(
        modifier = modifier.onSizeChanged { size ->
            if (containerWidthPx != size.width) containerWidthPx = size.width
        },
    ) {
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(headerNestedScrollConnection)
                .topBarWheelScroll(scrollBehavior, expandOnly = true),
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0.dp),
            topBar = {
                SettingsSectionTopBar(
                    title = title,
                    subtitle = subtitle,
                    shapeSeed = shapeSeed,
                    shapeColors = shapeColors,
                    icon = icon,
                    collapsedIconSize = collapsedIconSize,
                    showBack = showBack,
                    navIconRes = navIconRes,
                    navDescription = navDescription,
                    windowInsets = topAndHorizontalInsets,
                    horizontalInsets = horizontalInsets,
                    scrollBehavior = scrollBehavior,
                    searchBarScrollState = searchBarScrollState,
                    searchBarScrollBehavior = searchBarScrollBehavior,
                    hideOnScroll = compactWindow,
                    isLargeScreen = isLargeScreen,
                    searchBar = searchBar,
                    searchCardColor = searchCardColor,
                    searchFocusRequester = searchFocusRequester,
                    isContentScrolling = { listState.isScrollInProgress },
                    onNavigateBack = navigateBack,
                )
            },
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .feedScaffoldBodyPadding(
                        innerPadding = innerPadding,
                        bottomInsets = WindowInsets.safeDrawing.paneOnly(paneInfo, bottom = true),
                        extraTop = bodyExtraTop,
                        extraBottom = MaterialGroupDefaults.HorizontalPadding,
                    )
                    .windowInsetsPadding(horizontalInsets),
            ) {
                KeyTrackedLazyColumn(
                    state = listState,
                    keyIndices = keyIndices,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    content(listState)
                }

                LazyListFastScrollbar(
                    listState = listState,
                    resetKey = stateKey,
                    gutterWidth = MaterialGroupDefaults.HorizontalPadding,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .fillMaxHeight()
                        .padding(vertical = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun SettingsPageSurface(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxSize(),
        color = colorScheme.surfaceContainer,
        content = content,
    )
}

@Composable
private fun SettingsSectionTopBar(
    title: String,
    subtitle: String?,
    shapeSeed: Int,
    shapeColors: List<Color>,
    icon: (@Composable () -> Unit)?,
    collapsedIconSize: Dp,
    showBack: Boolean,
    navIconRes: DrawableResource,
    navDescription: String,
    windowInsets: WindowInsets,
    horizontalInsets: WindowInsets,
    scrollBehavior: TopAppBarScrollBehavior,
    searchBarScrollState: SearchBarScrollState,
    searchBarScrollBehavior: SearchBarScrollBehavior,
    hideOnScroll: Boolean,
    isLargeScreen: Boolean,
    searchBar: SettingsSubPageSearchBar?,
    searchCardColor: Color,
    searchFocusRequester: FocusRequester,
    isContentScrolling: () -> Boolean,
    onNavigateBack: () -> Unit,
) {
    val cleanSubtitle = subtitle?.takeIf { it.isNotBlank() }
    val hasSubtitle = cleanSubtitle != null
    val hasCompactSearch = searchBar != null && !isLargeScreen
    val hasLargeSearch = searchBar != null && isLargeScreen
    val extraBottom = if (hasCompactSearch) 0.dp else EchoTopBarExpandedExtraBottom
    val collapsedHeight = if (hasLargeSearch || hasSubtitle) {
        EchoTopBarCollapsedHeightWithSubtitle
    } else {
        EchoTopBarCollapsedHeight
    }
    val expandedHeight = (if (hasSubtitle) EchoTopBarExpandedHeightWithSubtitle else EchoTopBarExpandedHeight) +
        extraBottom

    Column(modifier = Modifier.fillMaxWidth()) {
        ExtensionHeaderBackdropBox(
            seed = shapeSeed,
            colors = shapeColors,
            scrollBehavior = scrollBehavior,
        ) { textBounds ->
            ScaledTopAppBar(
                title = title,
                subtitle = cleanSubtitle,
                icon = icon,
                collapsedIconSize = collapsedIconSize,
                navigationIcon = {
                    EchoTopBarBackButton(
                        visible = showBack,
                        iconRes = navIconRes,
                        contentDescription = navDescription,
                        onClick = onNavigateBack,
                    )
                },
                collapsedHeight = collapsedHeight,
                expandedHeight = expandedHeight,
                titleBottomPadding = EchoTopBarTitleBottomPadding + extraBottom,
                hideOnScroll = hideOnScroll,
                windowInsets = windowInsets,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent,
                    scrolledContainerColor = Color.Transparent,
                ),
                scrollBehavior = scrollBehavior,
                isContentScrolling = isContentScrolling,
                onExpandedTextBoundsMeasured = textBounds::update,
            )

            if (hasLargeSearch) {
                SubPageLargeScreenSearchSlot(
                    searchBar = searchBar,
                    windowInsets = windowInsets,
                    scrollBehavior = scrollBehavior,
                    hideOnScroll = hideOnScroll,
                    searchCardColor = searchCardColor,
                    focusRequester = searchFocusRequester,
                    modifier = Modifier.align(Alignment.TopCenter),
                )
            }
        }

        if (hasCompactSearch) {
            SubPageCompactSearchSlot(
                searchBar = searchBar,
                horizontalInsets = horizontalInsets,
                scrollBehavior = scrollBehavior,
                searchBarScrollState = searchBarScrollState,
                searchBarScrollBehavior = searchBarScrollBehavior,
                searchCardColor = searchCardColor,
                focusRequester = searchFocusRequester,
            )
        }
    }
}

@Composable
private fun SubPageLargeScreenSearchSlot(
    searchBar: SettingsSubPageSearchBar,
    windowInsets: WindowInsets,
    scrollBehavior: TopAppBarScrollBehavior,
    hideOnScroll: Boolean,
    searchCardColor: Color,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .windowInsetsPadding(windowInsets)
            .hideWithTopBar(scrollBehavior, enabled = hideOnScroll)
            .padding(bottom = 8.dp)
            .height(EchoTopBarCollapsedHeightWithSubtitle),
        contentAlignment = Alignment.Center,
    ) {
        EchoInlineSearchField(
            query = searchBar.query,
            onQueryChange = searchBar.onQueryChange,
            placeholder = searchBar.placeholder,
            containerColor = searchCardColor,
            focusRequester = focusRequester,
            modifier = Modifier
                .padding(horizontal = LargeScreenSearchSideClearance)
                .widthIn(min = LargeScreenSearchMinWidth, max = LargeScreenSearchMaxWidth),
        )
    }
}

@Composable
private fun SubPageCompactSearchSlot(
    searchBar: SettingsSubPageSearchBar,
    horizontalInsets: WindowInsets,
    scrollBehavior: TopAppBarScrollBehavior,
    searchBarScrollState: SearchBarScrollState,
    searchBarScrollBehavior: SearchBarScrollBehavior,
    searchCardColor: Color,
    focusRequester: FocusRequester,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(horizontalInsets)
            .then(compactSearchTopGapModifier(scrollBehavior, searchBarScrollState))
            .then(searchBarScrollBehavior.searchBarScrollBehaviorModifier),
    ) {
        EchoInlineSearchField(
            query = searchBar.query,
            onQueryChange = searchBar.onQueryChange,
            placeholder = searchBar.placeholder,
            containerColor = searchCardColor,
            focusRequester = focusRequester,
            modifier = Modifier
                .padding(horizontal = MaterialGroupDefaults.HorizontalPadding)
                .padding(bottom = 8.dp),
        )
    }
}

internal fun LazyListScope.settingsSectionHeading(
    listState: LazyListState,
    key: String,
    title: String,
    topSpace: Boolean,
    animateItems: Boolean = false,
) {
    if (topSpace) {
        item(key = "$key-spacer", contentType = "spacer") {
            val animModifier = if (animateItems) Modifier.echoLazyItemAnimation(this) else Modifier
            Spacer(animModifier.height(12.dp))
        }
    }
    item(key = key, contentType = "section-header") {
        val animModifier = if (animateItems) Modifier.echoLazyItemAnimation(this) else Modifier
        EchoSectionHeader(
            title = title,
            contentPadding = if (topSpace) {
                PaddingValues(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 6.dp)
            } else {
                PaddingValues(start = 16.dp, end = 8.dp, top = 0.dp, bottom = 6.dp)
            },
            modifier = animModifier.stickyHeaderEdgeMask(
                state = listState,
                key = key,
                clipAfterContentPadding = true,
            ),
        )
    }
}

@Immutable
internal data class SettingsChoiceOption<T>(
    val value: T,
    val title: String,
    val subtitle: String? = null,
    val leadingContent: (@Composable () -> Unit)? = null,
    val enabled: Boolean = true,
)

@Composable
internal fun <T> SettingsChoiceSheet(
    title: String,
    options: List<SettingsChoiceOption<T>>,
    selected: T?,
    onDismiss: () -> Unit,
    onSelect: (T) -> Unit,
    emptyMessage: String? = null,
    emptyActionLabel: String? = null,
    onEmptyAction: (() -> Unit)? = null,
    rowMinHeight: Dp = 58.dp,
) {
    val mapped = remember(options) {
        options.map { option ->
            EchoChoiceOption(
                value = option.value,
                title = option.title,
                subtitle = option.subtitle,
                leadingContent = option.leadingContent,
                enabled = option.enabled,
            )
        }
    }
    EchoSingleChoiceSheet(
        title = title,
        options = mapped,
        selected = selected,
        onDismiss = onDismiss,
        onSelect = onSelect,
        emptyMessage = emptyMessage,
        emptyActionLabel = emptyActionLabel,
        onEmptyAction = onEmptyAction,
        rowMinHeight = rowMinHeight,
    )
}

internal fun SongItemTheme.displayLabel(): String = when (this) {
    SongItemTheme.Colorful -> "Colorful"
    SongItemTheme.Surface -> "Surface"
    SongItemTheme.Shader -> "Shader"
}
