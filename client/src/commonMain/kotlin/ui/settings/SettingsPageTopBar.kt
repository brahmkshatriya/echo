package dev.brahmkshatriya.echo.app.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.CardColors
import androidx.compose.material3.SearchBarColors
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.SearchBarScrollBehavior
import androidx.compose.material3.SearchBarScrollState
import androidx.compose.material3.SearchBarState
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.ui.components.CompactSearchBarSlot
import dev.brahmkshatriya.echo.app.ui.components.EchoTopBarBackButton
import dev.brahmkshatriya.echo.app.ui.components.EchoTopBarCollapsedHeightWithSubtitle
import dev.brahmkshatriya.echo.app.ui.components.EchoTopBarExpandedExtraBottom
import dev.brahmkshatriya.echo.app.ui.components.EchoTopBarExpandedHeightWithSubtitle
import dev.brahmkshatriya.echo.app.ui.components.EchoTopBarTitleBottomPadding
import dev.brahmkshatriya.echo.app.ui.components.ExtensionHeaderBackdropBox
import dev.brahmkshatriya.echo.app.ui.components.LargeScreenSearchBarSlot
import dev.brahmkshatriya.echo.app.ui.components.PaneInfo
import dev.brahmkshatriya.echo.app.ui.components.ResponsiveSearchBarOverlay
import dev.brahmkshatriya.echo.app.ui.components.ScaledTopAppBar
import dev.brahmkshatriya.echo.app.ui.extensions.EchoPaneSearchInputField
import dev.brahmkshatriya.echo.app.ui.extensions.PaneSearchBarPalette
import dev.brahmkshatriya.echo.app.ui.extensions.PaneSearchScaffoldState
import dev.brahmkshatriya.echo.app.ui.feed.rememberHeaderShapeColors
import org.jetbrains.compose.resources.DrawableResource

@Composable
internal fun SettingsSearchTopBar(
    isLargeScreen: Boolean,
    compactWindow: Boolean,
    showBack: Boolean,
    navIconRes: DrawableResource,
    navDescription: String,
    topAndHorizontalInsets: WindowInsets,
    horizontalInsets: WindowInsets,
    scrollBehavior: TopAppBarScrollBehavior,
    searchBarState: SearchBarState,
    searchBarScrollState: SearchBarScrollState,
    searchBarScrollBehavior: SearchBarScrollBehavior,
    collapsedSearchBarColors: SearchBarColors,
    searchOutlineColor: Color,
    paneRootCoordinates: () -> LayoutCoordinates?,
    onCollapsedRectChanged: (Rect) -> Unit,
    isContentScrolling: () -> Boolean,
    onNavigateBack: () -> Unit,
    onEasterEgg: (String) -> Unit,
    searchInputField: @Composable () -> Unit,
) {
    val extraBottom = if (isLargeScreen) EchoTopBarExpandedExtraBottom else 0.dp
    Column(modifier = Modifier.fillMaxWidth()) {
        Box(modifier = Modifier.fillMaxWidth()) {
            SettingsHeroTopBar(
                showBack = showBack,
                navIconRes = navIconRes,
                navDescription = navDescription,
                windowInsets = topAndHorizontalInsets,
                scrollBehavior = scrollBehavior,
                hideOnScroll = compactWindow,
                extraBottom = extraBottom,
                isContentScrolling = isContentScrolling,
                onNavigateBack = onNavigateBack,
                onEasterEgg = onEasterEgg,
            )

            if (isLargeScreen) {
                LargeScreenSearchBarSlot(
                    searchBarState = searchBarState,
                    collapsedSearchBarColors = collapsedSearchBarColors,
                    searchOutlineColor = searchOutlineColor,
                    topAndHorizontalInsets = topAndHorizontalInsets,
                    scrollBehavior = scrollBehavior,
                    hideOnScroll = compactWindow,
                    inputField = searchInputField,
                    modifier = Modifier.align(Alignment.TopCenter),
                )
            }
        }

        if (!isLargeScreen) {
            CompactSearchBarSlot(
                searchBarState = searchBarState,
                collapsedSearchBarColors = collapsedSearchBarColors,
                searchOutlineColor = searchOutlineColor,
                horizontalInsets = horizontalInsets,
                scrollBehavior = scrollBehavior,
                searchBarScrollState = searchBarScrollState,
                searchBarScrollBehavior = searchBarScrollBehavior,
                paneRootCoordinates = paneRootCoordinates,
                onCollapsedBoundsChanged = onCollapsedRectChanged,
                inputField = searchInputField,
            )
        }
    }
}

@Composable
internal fun SettingsSearchOverlayHost(
    searchScaffold: PaneSearchScaffoldState,
    searchPalette: PaneSearchBarPalette,
    allEntries: List<SettingsSearchEntry>,
    installedExtensions: List<ManagedExtension>,
    paneBounds: Rect?,
    paneInfo: PaneInfo,
    cardColors: CardColors,
    onSearchSubmit: (String) -> Unit,
    onSelectTarget: (SettingsSearchTarget) -> Unit,
) {
    val expandedInput: @Composable () -> Unit = {
        SettingsSearchInputField(
            expanded = true,
            searchScaffold = searchScaffold,
            colors = searchPalette.inputFieldColors,
            shape = RectangleShape,
            onSearch = onSearchSubmit,
        )
    }

    ResponsiveSearchBarOverlay(
        isLargeScreen = searchScaffold.isLargeScreen,
        searchBarState = searchScaffold.searchBarState,
        collapsedBounds = searchScaffold.collapsedSearchBarRect,
        paneBounds = paneBounds,
        paneInfo = paneInfo,
        collapsedSearchBarColors = searchPalette.collapsedColors,
        dockedExpandedSearchBarColors = searchPalette.dockedExpandedColors,
        searchOutlineColor = searchPalette.outlineColor,
        overlayKey = "settings-pane-search",
        inputField = expandedInput,
        onDismiss = searchScaffold::collapse,
    ) { fillHeight ->
        SettingsSearchResultsContent(
            query = searchScaffold.searchTextFieldState.text.toString(),
            allEntries = allEntries,
            installedExtensions = installedExtensions,
            cardColors = cardColors,
            fillHeight = fillHeight,
            onSelect = onSelectTarget,
        )
    }
}

@Composable
internal fun SettingsSearchInputField(
    expanded: Boolean,
    searchScaffold: PaneSearchScaffoldState,
    colors: TextFieldColors,
    shape: Shape = SearchBarDefaults.inputFieldShape,
    onSearch: (String) -> Unit,
) {
    EchoPaneSearchInputField(
        expanded = expanded,
        scaffoldState = searchScaffold,
        colors = colors,
        placeholderText = "Search settings",
        searchContentDescription = "Search settings",
        shape = shape,
        onSearch = onSearch,
    )
}

@Composable
private fun SettingsHeroTopBar(
    showBack: Boolean,
    navIconRes: DrawableResource,
    navDescription: String,
    windowInsets: WindowInsets,
    scrollBehavior: TopAppBarScrollBehavior,
    hideOnScroll: Boolean,
    extraBottom: Dp = 0.dp,
    isContentScrolling: () -> Boolean,
    onNavigateBack: () -> Unit,
    onEasterEgg: (String) -> Unit,
) {
    val shapeSeed = remember { "echo-settings-hero".hashCode() }
    val shapeColors = rememberHeaderShapeColors(mediaSeed = shapeSeed)
    ExtensionHeaderBackdropBox(
        seed = shapeSeed,
        colors = shapeColors,
        scrollBehavior = scrollBehavior,
    ) { textBounds ->
        ScaledTopAppBar(
            title = "Echo",
            subtitle = "Just a music player.",
            icon = {
                EchoAnimatedLogo(
                    size = 48.dp,
                    onEasterEggMessage = onEasterEgg,
                )
            },
            navigationIcon = {
                EchoTopBarBackButton(
                    visible = showBack,
                    iconRes = navIconRes,
                    contentDescription = navDescription,
                    onClick = onNavigateBack,
                )
            },
            collapsedHeight = EchoTopBarCollapsedHeightWithSubtitle,
            expandedHeight = EchoTopBarExpandedHeightWithSubtitle + extraBottom,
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
    }
}
