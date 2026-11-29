package dev.brahmkshatriya.echo.app.ui.main

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FloatingActionButtonMenu
import androidx.compose.material3.FloatingActionButtonMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialShapes.Companion.Circle
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleFloatingActionButton
import androidx.compose.material3.ToggleFloatingActionButtonDefaults
import androidx.compose.material3.ToggleFloatingActionButtonDefaults.iconColor
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.animateFloatingActionButton
import androidx.compose.material3.rememberTooltipState
import androidx.compose.material3.ripple
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.HorizontalAlignmentLine
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.VerticalAlignmentLine
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isUnspecified
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.NavigationEventTransitionState
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import dev.brahmkshatriya.echo.app.ui.components.BetterImage
import dev.brahmkshatriya.echo.app.ui.components.SwitchingIcon
import dev.brahmkshatriya.echo.app.ui.components.forDisplayPadding
import dev.brahmkshatriya.echo.app.ui.components.paddingMask
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_close
import echo.client.generated.resources.ic_extension
import echo.client.generated.resources.ic_more_vert
import org.jetbrains.compose.resources.painterResource
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.roundToInt

@Composable
internal fun useBottomNavigationBar(): Boolean {
    val width = LocalWindowInfo.current.containerDpSize.width
    return width.isUnspecified || width < 560.dp
}

@Composable
fun rememberMainNavigationHiddenProgress(
    isVisible: Boolean,
    wasVisible: Boolean,
    backPreviewEnabled: Boolean = true,
): State<Float> {
    val animated = remember { Animatable(if (isVisible) 0f else 1f) }
    val state =
        LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher?.transitionState
    LaunchedEffect(state, isVisible, wasVisible, backPreviewEnabled) {
        if (state == null) animated.animateTo(if (isVisible) 0f else 1f, tween())
        else state.collectLatest {
            when (it) {
                is NavigationEventTransitionState.InProgress -> if (wasVisible && backPreviewEnabled)
                    animated.snapTo(1f - it.latestEvent.progress.coerceIn(0f, 1f))

                NavigationEventTransitionState.Idle ->
                    animated.animateTo(if (isVisible) 0f else 1f, tween())
            }
        }
    }
    return animated.asState()
}

@Composable
fun MainSideNavigation(
    hiddenProgress: State<Float>,
    showNavigationBar: Boolean,
    sheetProgress: State<Float>,
    selected: MainRoute?,
    portraitExtensionModifier: Modifier = Modifier,
    onSelected: (MainRoute) -> Unit,
) {
    val transitionProgress = remember(sheetProgress, hiddenProgress) {
        { maxOf(sheetProgress.value.coerceAtLeast(0f), hiddenProgress.value).coerceIn(0f, 1f) }
    }
    val navigationMounted by remember(transitionProgress) {
        derivedStateOf {
            transitionProgress() < 1f / 1.15f
        }
    }
    // Discard fully transparent navigation, including its offscreen mask. A hidden resize
    // must not leave cached rail layers to be reused when the player collapses.
    if (!navigationMounted) return
    val extensionPickerExpanded =
        rememberSaveable(showNavigationBar, selected != null) { mutableStateOf(false) }
    var extensionsExpanded by extensionPickerExpanded
    val extensionBackProgress = rememberExtensionBackProgress(extensionPickerExpanded)

    Box(Modifier.fillMaxSize()) {
        val systemBars = WindowInsets.systemBars.asPaddingValues()
        val displayPadding = WindowInsets.forDisplayPadding
        val barMaskPadding = remember(displayPadding) {
            object : PaddingValues by displayPadding {
                override fun calculateTopPadding() = 0.dp
            }
        }

        AnimatedVisibility(
            showNavigationBar,
            Modifier.align(Alignment.BottomCenter).paddingMask(barMaskPadding),
            enter = fadeIn(tween()) + slideInVertically(tween()) { it },
            exit = fadeOut(tween()) + slideOutVertically(tween()) { it }
        ) {
            NavigationBar(
                Modifier
                    .height(64.dp + systemBars.calculateBottomPadding())
                    .padding(horizontal = 8.dp)
                    .graphicsLayer {
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                        val value = transitionProgress()
                        alpha = 1f - value * 1.15f
                        translationY = size.height * value
                    },
                containerColor = Color.Unspecified,
                contentColor = LocalContentColor.current
            ) {
                MainRoute.entries.forEachIndexed { i, it ->
                    NavigationBarItem(
                        icon = {
                            SwitchingIcon(
                                icon = if (selected == it) it.selected else it.unselected,
                                contentDescription = it.name,
                            )
                        },
                        label = {
                            Text(it.name, Modifier.offset(y = -(2).dp))
                        },
                        selected = selected == it,
                        onClick = { onSelected(it) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = colorScheme.onPrimaryFixedVariant,
                            indicatorColor = colorScheme.primaryFixedDim
                        ),
                        // Placement keeps the stagger without retaining a native drawing layer
                        // per item, which can replay stale content after a window resize.
                        modifier = Modifier.layout { measurable, constraints ->
                            val item = measurable.measure(constraints)
                            layout(item.width, item.height) {
                                item.place(
                                    0,
                                    (transitionProgress() * item.height * i / 2).roundToInt(),
                                )
                            }
                        },
                    )
                }
            }
        }
        AnimatedVisibility(
            !showNavigationBar,
            enter = fadeIn(tween()) + slideInHorizontally(tween()) { -it },
            exit = fadeOut(tween()) + slideOutHorizontally(tween()) { -it }
        ) {
            RailWithExtensionMenu(
                transitionProgress,
                showExtensionMenu = !showNavigationBar,
                expanded = extensionsExpanded,
                onExpandedChange = { extensionsExpanded = it },
                backProgress = extensionBackProgress,
            ) {
                val railMask = WindowInsets.systemBars.union(WindowInsets.displayCutout)
                    .only(WindowInsetsSides.Start + WindowInsetsSides.Vertical).asPaddingValues()
                NavigationRail(
                    Modifier.paddingMask(railMask).padding(top = 8.dp),
                    containerColor = Color.Unspecified,
                    contentColor = LocalContentColor.current,
                ) {
                    Column(
                        Modifier.weight(1f).verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        MainRoute.entries.forEachIndexed { i, it ->
                            NavigationRailItem(
                                icon = {
                                    SwitchingIcon(
                                        icon = if (selected == it) it.selected else it.unselected,
                                        contentDescription = it.name,
                                    )
                                },
                                label = {
                                    Text(it.name, Modifier.offset(y = -(2).dp))
                                },
                                selected = selected == it,
                                onClick = { onSelected(it) },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = colorScheme.onPrimaryFixedVariant,
                                    indicatorColor = colorScheme.primaryFixedDim
                                ),
                                modifier = Modifier.layout { measurable, constraints ->
                                    val item = measurable.measure(constraints)
                                    layout(item.width, item.height) {
                                        item.place(
                                            (transitionProgress() * -item.width * i / 2).roundToInt(),
                                            0,
                                        )
                                    }
                                },
                            )
                        }
                    }
                    if (!showNavigationBar) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            AccountSwitcher()
                            val buttonSize = ToggleFloatingActionButtonDefaults.containerSize()(0f)
                            Spacer(
                                Modifier.padding(bottom = 8.dp).size(buttonSize)
                                    .extensionButtonAnchor()
                            )
                        }
                    }
                }
            }
        }
        if (showNavigationBar) {
            ExtensionPickerScrim(extensionsExpanded, extensionBackProgress) {
                extensionsExpanded = false
            }
            AnimatedVisibility(selected != null, enter = fadeIn(), exit = fadeOut()) {
                Box(Modifier.fillMaxSize().then(portraitExtensionModifier).safeDrawingPadding()) {
                    ExtensionMenu(
                        expanded = extensionsExpanded,
                        onExpandedChange = { extensionsExpanded = it },
                        backProgress = extensionBackProgress,
                        modifier = Modifier.align(Alignment.BottomEnd),
                    )
                }
            }
        }
    }
}

private val ExtensionButtonCenter = VerticalAlignmentLine(::minOf)
private val ExtensionButtonBottom = HorizontalAlignmentLine(::maxOf)

// FloatingActionButtonMenu adds this inset around its button at the start and bottom.
private val FloatingMenuInset = 16.dp

private fun Modifier.extensionButtonAnchor() = layout { measurable, constraints ->
    val item = measurable.measure(constraints)
    layout(
        item.width, item.height,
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
    railContent: @Composable () -> Unit,
) {
    val topInset = WindowInsets.forDisplayPadding.calculateTopPadding()
    val buttonSize = ToggleFloatingActionButtonDefaults.containerSize()(0f)
    Layout(
        modifier = Modifier.graphicsLayer {
            compositingStrategy = CompositingStrategy.ModulateAlpha
            alpha = 1f - transitionProgress() * 1.15f
        },
        contents = listOf(
            railContent,
            {
                if (showExtensionMenu) ExtensionPickerScrim(
                    expanded,
                    backProgress
                ) { onExpandedChange(false) }
            },
            {
                // The picker is outside the rail's clip so it can extend over the page.
                if (showExtensionMenu) ExtensionMenu(
                    expanded,
                    onExpandedChange,
                    backProgress,
                    inRail = true
                )
            },
        ),
    ) { (rails, scrims, menus), constraints ->
        val childConstraints = constraints.copy(minWidth = 0, minHeight = 0)
        val rail = rails.single().measure(childConstraints)
        val scrim = scrims.singleOrNull()?.measure(childConstraints)
        val anchorCenter = rail[ExtensionButtonCenter]
        val anchorBottom = rail[ExtensionButtonBottom]
        val menuInset = FloatingMenuInset.roundToPx()
        val menuBottom = anchorBottom + menuInset
        val menu = menus.singleOrNull()?.takeIf {
            anchorCenter != AlignmentLine.Unspecified && anchorBottom > topInset.roundToPx()
        }?.measure(childConstraints.copy(maxHeight = menuBottom - topInset.roundToPx()))

        val menuStart = if (menu == null) 0 else {
            val anchorStart =
                if (layoutDirection == LayoutDirection.Ltr) anchorCenter else rail.width - anchorCenter
            anchorStart - buttonSize.roundToPx() / 2 - menuInset
        }
        val width = constraints.constrainWidth(
            maxOf(
                rail.width,
                scrim?.width ?: 0,
                menuStart + (menu?.width ?: 0)
            )
        )
        layout(width, rail.height) {
            val slide = (-rail.width * transitionProgress()).roundToInt()
            rail.placeRelative(slide, 0)
            scrim?.placeRelative(0, 0)
            menu?.placeRelative(menuStart + slide, menuBottom - menu.height)
        }
    }
}

private val ExtensionOptions = listOf(
    "https://play-lh.googleusercontent.com/6am0i3walYwNLc08QOOhRJttQENNGkhlKajXSERf3JnPVRQczIyxw2w3DxeMRTOSdsY" to "Youtube",
    "https://play-lh.googleusercontent.com/7ynvVIRdhJNAngCg_GI7i8TtH8BqkJYmffeUHsG-mJOdzt1XLvGmbsKuc5Q1SInBjDKN" to "Spotify",
    "https://play-lh.googleusercontent.com/zD8UA5CRdiPzbvTwGKtzR4KjQpxqEK6X0tGDpzEaOo0xPEvG6HUiC_0qkpTfzpuMTqU" to "Youtube Music",
)
private val SelectedExtension = ExtensionOptions[1]

private data class ExtensionItemClip(val visibleFraction: Float, val keepStart: Boolean) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        @Suppress("unused", "RedundantSuppression") density: Density
    ): Outline {
        if (visibleFraction <= 0f) return Outline.Rectangle(Rect.Zero)
        val width = size.width * visibleFraction
        val left =
            if ((layoutDirection == LayoutDirection.Ltr) == keepStart) 0f else size.width - width
        return Outline.Rounded(
            RoundRect(
                Rect(left, 0f, left + width, size.height),
                CornerRadius(minOf(width, size.height) / 2f)
            ),
        )
    }
}

private fun Modifier.extensionItemBackClip(
    index: Int,
    backProgress: State<Float>,
    keepStart: Boolean
): Modifier =
    graphicsLayer {
        val stagger = 0.25f
        val progress = backProgress.value.coerceIn(0f, 1f)
        // Close the top items first, reversing the order in which the picker reveals them.
        val visibleFraction =
            1f - (progress * (1f + stagger * ExtensionOptions.size) - index * stagger)
                .coerceIn(0f, 1f)
        clip = visibleFraction < 1f
        alpha = if (visibleFraction > 0f) 1f else 0f
        if (clip) shape = ExtensionItemClip(visibleFraction, keepStart)
    }

@Composable
private fun ExtensionMenuButton(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    inRail: Boolean = false,
) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(
            when {
                inRail -> TooltipAnchorPosition.End
                expanded -> TooltipAnchorPosition.Start
                else -> TooltipAnchorPosition.Above
            }
        ),
        tooltip = { PlainTooltip { Text("Extensions menu") } },
        state = rememberTooltipState(),
    ) {
        val buttonModifier = Modifier.semantics {
            traversalIndex = -1f
            stateDescription = if (expanded) "Expanded" else "Collapsed"
            contentDescription = "Extensions menu"
        }.animateFloatingActionButton(
            visible = true,
            alignment = if (inRail) Alignment.TopCenter else Alignment.BottomEnd,
        )
        val containerColor = ToggleFloatingActionButtonDefaults.containerColor(
            initialColor = colorScheme.tertiaryContainer,
            finalColor = colorScheme.tertiary,
        )
        val content: @Composable (Float) -> Unit = { progress ->
            val icon = if (progress > 0.5f) Res.drawable.ic_close else Res.drawable.ic_extension
            val tint = iconColor(
                initialColor = colorScheme.onTertiaryContainer,
                finalColor = colorScheme.onTertiary,
            )(progress)
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(ToggleFloatingActionButtonDefaults.iconSize()(progress)),
            )
        }
        if (inRail) {
            // The Material toggle FAB has a fixed shadow. Draw the rail container with its defaults.
            val progress = animateFloatAsState(
                if (expanded) 1f else 0f,
                motionScheme.fastSpatialSpec(),
                label = "Rail extension menu",
            )
            val containerSize = ToggleFloatingActionButtonDefaults.containerSize()
            val cornerRadius = ToggleFloatingActionButtonDefaults.containerCornerRadius()
            val density = LocalDensity.current
            val outline = remember(progress, density) {
                GenericShape { size, _ ->
                    val radius = with(density) { cornerRadius(progress.value).toPx() }
                    addRoundRect(
                        RoundRect(
                            Rect(0f, 0f, size.width, size.height),
                            CornerRadius(radius)
                        )
                    )
                }
            }
            Box(Modifier.size(containerSize(0f)), contentAlignment = Alignment.TopCenter) {
                Box(
                    buttonModifier
                        .size(containerSize(progress.value))
                        .graphicsLayer {
                            shape = outline
                            clip = true
                        }
                        .drawBehind {
                            drawRoundRect(
                                color = containerColor(progress.value),
                                cornerRadius = CornerRadius(cornerRadius(progress.value).toPx()),
                            )
                        }
                        .toggleable(
                            value = expanded,
                            onValueChange = onExpandedChange,
                            interactionSource = null,
                            indication = ripple(focusRingShape = outline),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    content(progress.value)
                }
            }
        } else {
            ToggleFloatingActionButton(
                checked = expanded,
                onCheckedChange = onExpandedChange,
                modifier = buttonModifier,
                containerColor = containerColor,
            ) { content(checkedProgress) }
        }
    }
}

private const val ExtensionBackGestureFraction = 0.66f

@Composable
private fun rememberExtensionBackProgress(expanded: MutableState<Boolean>): State<Float> {
    val progress = remember(expanded) { Animatable(0f) }
    if (LocalNavigationEventDispatcherOwner.current == null) return progress.asState()

    val navigation = rememberNavigationEventState(NavigationEventInfo.None)
    NavigationBackHandler(
        state = navigation,
        isBackEnabled = expanded.value,
        onBackCompleted = { expanded.value = false },
    )
    val fadeSpec = motionScheme.fastEffectsSpec<Float>()
    LaunchedEffect(navigation, expanded, fadeSpec) {
        snapshotFlow { expanded.value to navigation.transitionState }.collectLatest { (open, transition) ->
            when {
                open && transition is NavigationEventTransitionState.InProgress ->
                    progress.snapTo(
                        transition.latestEvent.progress.coerceIn(
                            0f,
                            1f
                        ) * ExtensionBackGestureFraction
                    )

                open -> progress.animateTo(0f, fadeSpec)
                progress.value > 0f -> progress.animateTo(1f, fadeSpec)
                else -> Unit
            }
        }
    }
    return progress.asState()
}

@Composable
private fun ExtensionPickerScrim(
    visible: Boolean,
    backProgress: State<Float>,
    onDismiss: () -> Unit
) {
    AnimatedVisibility(
        visible,
        modifier = Modifier.fillMaxSize(),
        enter = fadeIn(motionScheme.defaultEffectsSpec()),
        exit = fadeOut(motionScheme.defaultEffectsSpec()),
    ) {
        Spacer(
            Modifier.fillMaxSize()
                .drawBehind {
                    drawRect(
                        Color.Black,
                        alpha = 0.5f * (1f - backProgress.value.coerceIn(0f, 1f))
                    )
                }
                .semantics { contentDescription = "Close extension picker" }
                .clickable(interactionSource = null, indication = null, onClick = onDismiss)
        )
    }
}

@Composable
private fun ExtensionMenu(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    backProgress: State<Float>,
    modifier: Modifier = Modifier,
    inRail: Boolean = false,
) {
    // Keep Material's item widths open while Back controls the clip, including its settle.
    val backClipping by remember(backProgress) { derivedStateOf { backProgress.value > 0f && backProgress.value < 1f } }
    val expandItems = expanded || backClipping
    // Keep items through their exit animation, then detach them. Invisible
    // Material menu items still read layout rulers whenever this page moves.
    val menuTransition = updateTransition(expandItems, label = "Extensions menu items")
    menuTransition.animateFloat(
        transitionSpec = { motionScheme.slowEffectsSpec() },
        label = "Retain exiting menu items",
    ) { expanded -> if (expanded) 1f else 0f }
    val itemsMounted = menuTransition.currentState || menuTransition.targetState
    FloatingActionButtonMenu(
        expanded = expandItems,
        modifier = modifier,
        horizontalAlignment = if (inRail) Alignment.Start else Alignment.End,
        button = { ExtensionMenuButton(expanded, onExpandedChange, inRail) },
    ) {
        if (!itemsMounted) return@FloatingActionButtonMenu
        ExtensionOptions.forEachIndexed { index, item ->
            FloatingActionButtonMenuItem(
                modifier = Modifier.extensionItemBackClip(index, backProgress, keepStart = inRail),
                containerColor = if (item == SelectedExtension) colorScheme.tertiary
                else colorScheme.surfaceContainerHighest,
                onClick = { onExpandedChange(false) },
                icon = { },
                text = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BetterImage(
                            { item.first },
                            contentDescription = item.second,
                            Modifier.offset(-(12).dp).size(32.dp).clip(Circle.toShape())
                        )
                        Text(text = item.second)
                    }
                },
            )
        }
        FloatingActionButtonMenuItem(
            modifier = Modifier.extensionItemBackClip(
                ExtensionOptions.size,
                backProgress,
                keepStart = inRail
            ),
            containerColor = colorScheme.surfaceContainerHighest,
            onClick = { onExpandedChange(false) },
            icon = { },
            text = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        painterResource(Res.drawable.ic_more_vert),
                        contentDescription = null,
                        Modifier.offset(-(8).dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("More")
                }
            },
        )
    }
}
