package dev.brahmkshatriya.echo.app.ui.main

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialShapes.Companion.Circle
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleFloatingActionButtonDefaults
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.HorizontalAlignmentLine
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.VerticalAlignmentLine
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isUnspecified
import androidx.navigationevent.NavigationEventTransitionState
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.ui.components.CircleCutoutShape
import dev.brahmkshatriya.echo.app.ui.components.ExtensionIcon
import dev.brahmkshatriya.echo.app.ui.components.FabMenuScrim
import dev.brahmkshatriya.echo.app.ui.components.ScrubPreviewPill
import dev.brahmkshatriya.echo.app.ui.components.SwitchingIcon
import dev.brahmkshatriya.echo.app.ui.components.forDisplayPadding
import dev.brahmkshatriya.echo.app.ui.components.paddingMask
import dev.brahmkshatriya.echo.app.ui.components.rememberFabMenuBackProgress
import dev.brahmkshatriya.echo.app.ui.components.rememberVerticalScrubState
import dev.brahmkshatriya.echo.app.ui.components.verticalScrubGesture
import dev.brahmkshatriya.echo.app.ui.feed.EchoImageSource
import dev.brahmkshatriya.echo.app.ui.feed.FeedGroupEndSpacerHeight
import dev.brahmkshatriya.echo.app.ui.shortcuts.MainSearchExpandSignal
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_account_circle
import echo.client.generated.resources.ic_incognito
import echo.client.generated.resources.ic_settings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import kotlin.math.roundToInt

internal val LocalMainSearchExpandRequests = staticCompositionLocalOf<MainSearchExpandSignal?> { null }

private val MainFeedFabEndSpacerHeight: Dp = 80.dp
private const val EXTENSION_PICKER_SCRIM_DESC = "Close extension picker"

@Composable
internal fun mainFeedEndSpacerMinHeight(): Dp =
    if (useBottomNavigationBar()) MainFeedFabEndSpacerHeight else FeedGroupEndSpacerHeight

@Composable
internal fun useBottomNavigationBar(): Boolean {
    val windowInfo = LocalWindowInfo.current
    return remember(windowInfo) {
        derivedStateOf {
            val width = windowInfo.containerDpSize.width
            width.isUnspecified || width < 560.dp
        }
    }.value
}

@Composable
fun rememberMainNavigationHiddenProgress(
    isVisible: Boolean,
    wasVisible: Boolean,
    backPreviewEnabled: () -> Boolean = { true },
    navTransitionState: State<NavigationEventTransitionState>? = null,
): State<Float> {
    val animated = remember { Animatable(if (isVisible) 0f else 1f) }
    val currentBackPreviewEnabled by rememberUpdatedState(backPreviewEnabled)
    val dispatcherState = if (navTransitionState == null) {
        LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher?.transitionState
    } else {
        null
    }
    LaunchedEffect(navTransitionState, dispatcherState, isVisible, wasVisible) {
        val target = if (isVisible) 0f else 1f
        val flow = when {
            navTransitionState != null -> snapshotFlow { navTransitionState.value }
            dispatcherState != null -> dispatcherState
            else -> null
        }
        snapshotFlow { currentBackPreviewEnabled() }
            .distinctUntilChanged()
            .collectLatest { previewEnabled ->
                syncMainNavigationHiddenProgress(
                    animated = animated,
                    target = target,
                    wasVisible = wasVisible,
                    previewEnabled = previewEnabled,
                    transitionFlow = flow,
                )
            }
    }
    return animated.asState()
}

private suspend fun syncMainNavigationHiddenProgress(
    animated: Animatable<Float, *>,
    target: Float,
    wasVisible: Boolean,
    previewEnabled: Boolean,
    transitionFlow: Flow<NavigationEventTransitionState>?,
) {
    if (!previewEnabled) {
        animated.snapTo(target)
        return
    }
    if (transitionFlow == null) {
        animated.animateTo(target, tween())
        return
    }
    transitionFlow.collectLatest { state ->
        when (state) {
            is NavigationEventTransitionState.InProgress -> if (wasVisible)
                animated.snapTo(1f - state.latestEvent.progress.coerceIn(0f, 1f))
            NavigationEventTransitionState.Idle ->
                animated.animateTo(target, tween())
        }
    }
}

@Composable
fun MainSideNavigation(
    hiddenProgress: State<Float>,
    showNavigationBar: Boolean,
    sheetProgress: State<Float>,
    selected: MainRoute?,
    modifier: Modifier = Modifier,
    onExtensionSelected: (ManagedExtension) -> Unit = {},
    onExtensionSettings: (ManagedExtension) -> Unit = {},
    onMoreExtensions: () -> Unit = {},
    onAccountClick: () -> Unit = {},
    onReselected: (route: MainRoute, fromBottomBar: Boolean) -> Unit = { _, _ -> },
    onSelected: (MainRoute) -> Unit,
) {
    val transitionProgress = remember(sheetProgress, hiddenProgress) {
        { maxOf(sheetProgress.value.coerceAtLeast(0f), hiddenProgress.value).coerceIn(0f, 1f) }
    }
    val navigationMounted by remember(transitionProgress) {
        derivedStateOf { transitionProgress() < 1f / 1.15f }
    }
    // Discard fully transparent navigation, including its offscreen mask. A hidden resize
    // must not leave cached rail layers to be reused when the player collapses.
    if (!navigationMounted) return
    val extensionPickerExpanded =
        rememberSaveable(showNavigationBar, selected != null) { mutableStateOf(false) }
    var extensionsExpanded by extensionPickerExpanded
    val extensionBackProgress = rememberFabMenuBackProgress(extensionPickerExpanded)

    Box(Modifier.fillMaxSize()) {
        val displayPadding = WindowInsets.forDisplayPadding
        val barMaskPadding = remember(displayPadding) {
            object : PaddingValues by displayPadding {
                override fun calculateTopPadding() = 0.dp
            }
        }

        AnimatedVisibility(
            visible = showNavigationBar,
            modifier = Modifier.align(Alignment.BottomCenter).paddingMask(barMaskPadding),
            enter = fadeIn(tween()) + slideInVertically(tween()) { it },
            exit = fadeOut(tween()) + slideOutVertically(tween()) { it },
        ) {
            MainBottomNavigationBar(
                selected = selected,
                transitionProgress = transitionProgress,
                onReselected = { route -> onReselected(route, true) },
                onSelected = onSelected,
            )
        }
        AnimatedVisibility(
            visible = !showNavigationBar,
            enter = fadeIn(tween()) + slideInHorizontally(tween()) { -it },
            exit = fadeOut(tween()) + slideOutHorizontally(tween()) { -it },
        ) {
            RailWithExtensionMenu(
                transitionProgress = transitionProgress,
                showExtensionMenu = !showNavigationBar,
                expanded = extensionsExpanded,
                onExpandedChange = { extensionsExpanded = it },
                backProgress = extensionBackProgress,
                onExtensionSelected = onExtensionSelected,
                onExtensionSettings = onExtensionSettings,
                onMoreExtensions = onMoreExtensions,
            ) {
                MainNavigationRail(
                    selected = selected,
                    showFooterActions = !showNavigationBar,
                    transitionProgress = transitionProgress,
                    onAccountClick = onAccountClick,
                    onReselected = { route -> onReselected(route, false) },
                    onSelected = onSelected,
                )
            }
        }
        if (showNavigationBar) {
            MainPortraitExtensionOverlay(
                visible = selected != null,
                expanded = extensionsExpanded,
                onExpandedChange = { extensionsExpanded = it },
                backProgress = extensionBackProgress,
                hiddenProgress = hiddenProgress,
                onExtensionSelected = onExtensionSelected,
                onExtensionSettings = onExtensionSettings,
                onMoreExtensions = onMoreExtensions,
                modifier = modifier,
            )
        }
    }
}

@Composable
private fun MainPortraitExtensionOverlay(
    visible: Boolean,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    backProgress: State<Float>,
    hiddenProgress: State<Float>,
    onExtensionSelected: (ManagedExtension) -> Unit,
    onExtensionSettings: (ManagedExtension) -> Unit,
    onMoreExtensions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FabMenuScrim(
        visible = expanded,
        backProgress = backProgress,
        contentDescription = EXTENSION_PICKER_SCRIM_DESC,
        onDismiss = { onExpandedChange(false) },
    )
    AnimatedVisibility(visible, enter = fadeIn(), exit = fadeOut()) {
        val portraitFabVisible by remember(hiddenProgress) {
            derivedStateOf { hiddenProgress.value < 0.5f }
        }
        Box(Modifier.fillMaxSize().then(modifier).safeDrawingPadding()) {
            ExtensionMenu(
                expanded = expanded,
                onExpandedChange = onExpandedChange,
                backProgress = backProgress,
                onExtensionSelected = onExtensionSelected,
                onExtensionSettings = onExtensionSettings,
                onMoreExtensions = onMoreExtensions,
                fabAnchorVisible = portraitFabVisible,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .graphicsLayer {
                        val value = hiddenProgress.value.coerceIn(0f, 1f)
                        alpha = (1f - value * 1.15f).coerceIn(0f, 1f)
                    },
            )
        }
    }
}

@Composable
private fun MainBottomNavigationBar(
    selected: MainRoute?,
    transitionProgress: () -> Float,
    onReselected: (MainRoute) -> Unit,
    onSelected: (MainRoute) -> Unit,
) {
    val systemBars = WindowInsets.systemBars.asPaddingValues()
    NavigationBar(
        modifier = Modifier
            .height(64.dp + systemBars.calculateBottomPadding())
            .padding(horizontal = 8.dp)
            .graphicsLayer {
                compositingStrategy = CompositingStrategy.ModulateAlpha
                val value = transitionProgress()
                alpha = 1f - value * 1.15f
                translationY = size.height * value
            },
        containerColor = Color.Unspecified,
        contentColor = LocalContentColor.current,
    ) {
        MainRoute.entries.forEachIndexed { index, route ->
            NavigationBarItem(
                icon = {
                    SwitchingIcon(
                        icon = if (selected == route) route.selected else route.unselected,
                        contentDescription = route.name,
                    )
                },
                label = { Text(route.name, Modifier.offset(y = (-2).dp)) },
                selected = selected == route,
                onClick = { if (selected == route) onReselected(route) else onSelected(route) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = colorScheme.onPrimaryFixedVariant,
                    indicatorColor = colorScheme.primaryFixedDim,
                ),
                // Placement keeps the stagger without retaining a native drawing layer
                // per item, which can replay stale content after a window resize.
                modifier = Modifier.layout { measurable, constraints ->
                    val item = measurable.measure(constraints)
                    layout(item.width, item.height) {
                        item.place(0, (transitionProgress() * item.height * index / 2).roundToInt())
                    }
                },
            )
        }
    }
}

@Composable
private fun MainNavigationRail(
    selected: MainRoute?,
    showFooterActions: Boolean,
    transitionProgress: () -> Float,
    onAccountClick: () -> Unit,
    onReselected: (MainRoute) -> Unit,
    onSelected: (MainRoute) -> Unit,
) {
    val railMask = WindowInsets.systemBars.union(WindowInsets.displayCutout)
        .only(WindowInsetsSides.Start + WindowInsetsSides.Vertical)
        .asPaddingValues()
    NavigationRail(
        modifier = Modifier.paddingMask(railMask).padding(top = 8.dp),
        containerColor = Color.Unspecified,
        contentColor = LocalContentColor.current,
    ) {
        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            MainRoute.entries.forEachIndexed { index, route ->
                MainNavigationRailDestination(
                    route = route,
                    index = index,
                    isSelected = selected == route,
                    transitionProgress = transitionProgress,
                    onClick = { if (selected == route) onReselected(route) else onSelected(route) },
                )
            }
        }
        if (showFooterActions) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AccountSwitcher(onClick = onAccountClick, inRail = true)
                val buttonSize = ToggleFloatingActionButtonDefaults.containerSize()(0f)
                Spacer(
                    Modifier
                        .padding(bottom = 8.dp)
                        .size(buttonSize)
                        .extensionButtonAnchor(),
                )
            }
        }
    }
}

@Composable
private fun MainNavigationRailDestination(
    route: MainRoute,
    index: Int,
    isSelected: Boolean,
    transitionProgress: () -> Float,
    onClick: () -> Unit,
) {
    NavigationRailItem(
        icon = {
            SwitchingIcon(
                icon = if (isSelected) route.selected else route.unselected,
                contentDescription = route.name,
            )
        },
        label = { Text(route.name, Modifier.offset(y = (-2).dp)) },
        selected = isSelected,
        onClick = onClick,
        colors = NavigationRailItemDefaults.colors(
            selectedIconColor = colorScheme.onPrimaryFixedVariant,
            indicatorColor = colorScheme.primaryFixedDim,
        ),
        modifier = Modifier.layout { measurable, constraints ->
            val item = measurable.measure(constraints)
            layout(item.width, item.height) {
                item.place((transitionProgress() * -item.width * index / 2).roundToInt(), 0)
            }
        },
    )
}

private val ExtensionButtonCenter = VerticalAlignmentLine(::minOf)
private val ExtensionButtonBottom = HorizontalAlignmentLine(::maxOf)

private fun Modifier.extensionButtonAnchor() = layout { measurable, constraints ->
    val item = measurable.measure(constraints)
    layout(
        width = item.width,
        height = item.height,
        alignmentLines = mapOf(
            ExtensionButtonCenter to item.width / 2,
            ExtensionButtonBottom to item.height,
        ),
    ) { item.placeRelative(0, 0) }
}

@Composable
private fun RailWithExtensionMenu(
    transitionProgress: () -> Float,
    showExtensionMenu: Boolean,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    backProgress: State<Float>,
    onExtensionSelected: (ManagedExtension) -> Unit,
    onExtensionSettings: (ManagedExtension) -> Unit,
    onMoreExtensions: () -> Unit,
    content: @Composable () -> Unit,
) {
    val topInset = WindowInsets.forDisplayPadding.calculateTopPadding()
    val buttonSize = ToggleFloatingActionButtonDefaults.containerSize()(0f)
    Layout(
        modifier = Modifier.graphicsLayer {
            compositingStrategy = CompositingStrategy.ModulateAlpha
            alpha = 1f - transitionProgress() * 1.15f
        },
        contents = listOf(
            content,
            {
                if (showExtensionMenu) {
                    FabMenuScrim(
                        visible = expanded,
                        backProgress = backProgress,
                        contentDescription = EXTENSION_PICKER_SCRIM_DESC,
                        onDismiss = { onExpandedChange(false) },
                    )
                }
            },
            {
                // The picker is outside the rail's clip so it can extend over the page.
                if (showExtensionMenu) {
                    ExtensionMenu(
                        expanded = expanded,
                        onExpandedChange = onExpandedChange,
                        backProgress = backProgress,
                        onExtensionSelected = onExtensionSelected,
                        onExtensionSettings = onExtensionSettings,
                        onMoreExtensions = onMoreExtensions,
                        inRail = true,
                    )
                }
            },
        ),
    ) { [rails, scrims, menus], constraints ->
        val childConstraints = constraints.copy(minWidth = 0, minHeight = 0)
        val rail = rails.single().measure(childConstraints)
        val scrim = scrims.singleOrNull()?.measure(childConstraints)
        val anchorCenter = rail[ExtensionButtonCenter]
        val anchorBottom = rail[ExtensionButtonBottom]
        val menuInset = FloatingMenuInset.roundToPx()
        val menuBottom = anchorBottom + menuInset
        val hasAnchor = anchorCenter != AlignmentLine.Unspecified && anchorBottom > topInset.roundToPx()
        val menuStart = if (!hasAnchor) {
            0
        } else {
            val anchorStart =
                if (layoutDirection == LayoutDirection.Ltr) anchorCenter else rail.width - anchorCenter
            anchorStart - buttonSize.roundToPx() / 2 - menuInset
        }
        val availableMenuWidth = (constraints.maxWidth - menuStart.coerceAtLeast(0)).coerceAtLeast(0)
        val menu = menus.singleOrNull()?.takeIf { hasAnchor }?.measure(
            childConstraints.copy(
                maxWidth = availableMenuWidth,
                maxHeight = menuBottom - topInset.roundToPx(),
            ),
        )
        val width = constraints.constrainWidth(
            maxOf(rail.width, scrim?.width ?: 0, menuStart + (menu?.width ?: 0)),
        )
        layout(width, rail.height) {
            val slide = (-rail.width * transitionProgress()).roundToInt()
            rail.placeRelative(slide, 0)
            scrim?.placeRelative(0, 0)
            menu?.placeRelative(menuStart + slide, menuBottom - menu.height)
        }
    }
}

@Composable
internal fun AccountSwitcher(
    modifier: Modifier = Modifier,
    inRail: Boolean = false,
    onClick: () -> Unit = {},
) {
    val extensionComponent = LocalExtensionComponent.current
    val scope = rememberCoroutineScope()
    val extension = extensionComponent.selectedContentExtension
    val activeAccount = extension?.activeAccount
    val accountOptions = remember(extension?.accounts) {
        if (extension != null && extension.accounts.isNotEmpty()) {
            extension.accounts + null
        } else {
            emptyList()
        }
    }
    val activeIndex = remember(accountOptions, activeAccount?.id) {
        if (accountOptions.isEmpty()) 0
        else accountOptions.indexOfFirst { it?.id == activeAccount?.id }.coerceAtLeast(0)
    }
    val scrubState = rememberVerticalScrubState()
    val displayedAccount = if (scrubState.isScrubbing && accountOptions.isNotEmpty()) {
        accountOptions.getOrNull(scrubState.scrubIndex)
    } else {
        activeAccount
    }
    val supportsLogin = extension?.supportsLogin == true
    val isIncognito = displayedAccount == null && extension != null && extension.accounts.isNotEmpty()
    val scrubModifier = Modifier.verticalScrubGesture(
        state = scrubState,
        enabled = extension != null && accountOptions.size > 1,
        itemCount = accountOptions.size,
        activeIndex = activeIndex,
        onCommit = { index ->
            val extId = extension?.id ?: return@verticalScrubGesture
            val targetAccountId = accountOptions.getOrNull(index)?.id
            scope.launch { extensionComponent.selectAccount(extId, targetAccountId) }
        },
    )

    Box(modifier.then(scrubModifier), contentAlignment = Alignment.BottomEnd) {
        IconButton(
            onClick = {
                if (scrubState.shouldSuppressClick()) return@IconButton
                onClick()
            },
            shapes = IconButtonDefaults.shapes(),
            modifier = Modifier.semantics {
                contentDescription = displayedAccount?.name
                    ?: if (supportsLogin) extension.name else "Settings"
            },
        ) {
            val cutoutModifier = if (extension != null) {
                Modifier.clip(CircleCutoutShape(16.dp, 2.dp, 2.dp))
            } else {
                Modifier
            }
            val avatarModifier = cutoutModifier
                .padding(4.dp)
                .size(32.dp)
                .graphicsLayer { translationY = scrubState.visualOffsetPx }
                .clip(Circle.toShape())
            if (displayedAccount?.avatar != null) {
                EchoImageSource(
                    source = displayedAccount.avatar,
                    contentDescription = displayedAccount.name,
                    modifier = avatarModifier,
                    extensionPackageId = extension?.packageId,
                    fallbackIcon = Res.drawable.ic_account_circle,
                )
            } else {
                val fallbackIcon = when {
                    isIncognito -> Res.drawable.ic_incognito
                    supportsLogin -> Res.drawable.ic_account_circle
                    else -> Res.drawable.ic_settings
                }
                val fallbackDescription = when {
                    displayedAccount != null -> displayedAccount.name
                    isIncognito -> "Incognito"
                    supportsLogin -> "Account"
                    else -> "Settings"
                }
                val iconModifier = when {
                    isIncognito -> Modifier.fillMaxSize(0.72f)
                    supportsLogin -> Modifier.fillMaxSize()
                    else -> Modifier.size(24.dp)
                }
                Box(
                    modifier = avatarModifier,
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(fallbackIcon),
                        contentDescription = fallbackDescription,
                        modifier = iconModifier,
                    )
                }
            }
        }
        if (extension != null) {
            ExtensionIcon(
                extension = extension,
                modifier = Modifier
                    .padding(8.dp)
                    .size(12.dp)
                    .clip(Circle.toShape()),
                fallbackIconSize = 8.dp,
            )
        }
        if (scrubState.isScrubbing && accountOptions.isNotEmpty()) {
            ScrubPreviewPill(
                label = displayedAccount?.name ?: "Incognito",
                anchorPosition = if (inRail) TooltipAnchorPosition.End else TooltipAnchorPosition.Start,
            )
        }
    }
}
