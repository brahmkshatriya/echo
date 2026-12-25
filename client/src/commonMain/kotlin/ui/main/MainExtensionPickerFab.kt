package dev.brahmkshatriya.echo.app.ui.main

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.FloatingActionButtonMenu
import androidx.compose.material3.FloatingActionButtonMenuItem
import androidx.compose.material3.FloatingActionButtonMenuScope
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes.Companion.Circle
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleFloatingActionButtonDefaults
import androidx.compose.material3.ToggleFloatingActionButtonDefaults.animateIcon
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
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.ui.appShellViewModel
import dev.brahmkshatriya.echo.app.ui.components.ExtensionIcon
import dev.brahmkshatriya.echo.app.ui.components.ScrubPreviewPill
import dev.brahmkshatriya.echo.app.ui.components.rememberVerticalScrubState
import dev.brahmkshatriya.echo.app.ui.components.snackbarFabAnchor
import dev.brahmkshatriya.echo.app.ui.components.verticalScrubGesture
import dev.brahmkshatriya.echo.app.ui.extensions.ExtensionMenuViewModel
import dev.brahmkshatriya.echo.manifest.EchoAdultContent
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_close
import echo.client.generated.resources.ic_extension
import echo.client.generated.resources.ic_more_vert
import echo.client.generated.resources.ic_settings
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

// FloatingActionButtonMenu adds this inset around its button at the start and bottom.
internal val FloatingMenuInset = 16.dp
internal const val SPATIAL_VISIBILITY_THRESHOLD = 0.0005f
internal const val EFFECTS_VISIBILITY_THRESHOLD = 0.001f
private const val FAB_SHADOW_FADE_CUTOFF = 0.25f

private data class ExtensionItemClip(val visibleFraction: Float, val keepStart: Boolean) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        @Suppress("unused", "RedundantSuppression") density: Density,
    ): Outline {
        if (visibleFraction <= 0f) return Outline.Rectangle(Rect.Zero)
        val width = size.width * visibleFraction
        val left =
            if ((layoutDirection == LayoutDirection.Ltr) == keepStart) 0f else size.width - width
        return Outline.Rounded(
            RoundRect(
                Rect(left, 0f, left + width, size.height),
                CornerRadius(minOf(width, size.height) / 2f),
            ),
        )
    }
}

private fun Modifier.extensionItemBackClip(
    index: Int,
    itemCount: Int,
    backProgress: State<Float>,
    keepStart: Boolean,
): Modifier = graphicsLayer {
    val stagger = 0.25f
    val progress = backProgress.value.coerceIn(0f, 1f)
    // Close the top items first, reversing the order in which the picker reveals them.
    val visibleFraction =
        1f - (progress * (1f + stagger * itemCount) - index * stagger)
            .coerceIn(0f, 1f)
    clip = visibleFraction < 1f
    alpha = if (visibleFraction > 0f) 1f else 0f
    if (clip) shape = ExtensionItemClip(visibleFraction, keepStart)
}

@Composable
internal fun ExtensionMenu(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    backProgress: State<Float>,
    onExtensionSelected: (ManagedExtension) -> Unit,
    onExtensionSettings: (ManagedExtension) -> Unit,
    onMoreExtensions: () -> Unit,
    modifier: Modifier = Modifier,
    inRail: Boolean = false,
    fabAnchorVisible: Boolean = false,
) {
    val extensionComponent = LocalExtensionComponent.current
    val viewModel = appShellViewModel { ExtensionMenuViewModel(extensionComponent) }
    val contentExtensions = extensionComponent.contentExtensions
    val showAdultExtensions = extensionComponent.showAdultExtensions
    val loadedExtensions = remember(contentExtensions, showAdultExtensions) {
        if (showAdultExtensions) {
            contentExtensions
        } else {
            contentExtensions.filter { it.adultContent != EchoAdultContent.Yes }
        }
    }
    val selectedExtension = extensionComponent.selectedContentExtension
    var searchExpanded by remember { mutableStateOf(false) }
    val searchState = rememberTextFieldState()
    LaunchedEffect(expanded) {
        if (!expanded) {
            searchExpanded = false
            searchState.clearText()
        }
    }
    if (LocalNavigationEventDispatcherOwner.current != null) {
        val searchBackNav = rememberNavigationEventState(NavigationEventInfo.None)
        NavigationBackHandler(
            state = searchBackNav,
            isBackEnabled = expanded && searchExpanded,
            onBackCompleted = {
                searchExpanded = false
                searchState.clearText()
            },
        )
    }
    val trimmedQueryState = remember(searchState) {
        derivedStateOf { searchState.text.toString().trim() }
    }
    val visibleExtensionsState = remember(loadedExtensions, trimmedQueryState) {
        derivedStateOf {
            val query = trimmedQueryState.value
            if (query.isEmpty()) {
                loadedExtensions
            } else {
                loadedExtensions.filter { extension ->
                    extension.name.contains(query, ignoreCase = true) ||
                        extension.description.contains(query, ignoreCase = true) ||
                        extension.id.contains(query, ignoreCase = true)
                }
            }
        }
    }
    val selectAndClose: (ManagedExtension) -> Unit = { extension ->
        onExpandedChange(false)
        if (extension.id != selectedExtension?.id) {
            viewModel.selectExtension(extension.id)
            onExtensionSelected(extension)
        } else {
            onExtensionSettings(extension)
        }
    }
    // Keep Material's item widths open while Back controls the clip, including its settle.
    val backClipping by remember(backProgress) {
        derivedStateOf { backProgress.value > 0f && backProgress.value < 1f }
    }
    val expandItems = expanded || backClipping
    // Keep items through their exit animation, then detach them. Invisible
    // Material menu items still read layout rulers whenever this page moves.
    val menuTransition = updateTransition(expandItems, label = "Extensions menu items")
    menuTransition.animateFloat(
        transitionSpec = { motionScheme.slowEffectsSpec() },
        label = "Retain exiting menu items",
    ) { isExpanded -> if (isExpanded) 1f else 0f }
    val itemsMounted = menuTransition.currentState || menuTransition.targetState
    val menuHorizontalAlignment = if (inRail) Alignment.Start else Alignment.End
    FloatingActionButtonMenu(
        expanded = expandItems,
        modifier = modifier,
        horizontalAlignment = menuHorizontalAlignment,
        button = {
            ExtensionMenuButtonBar(
                expanded = expanded,
                searchExpanded = searchExpanded,
                searchState = searchState,
                extensions = loadedExtensions,
                selectedExtension = selectedExtension,
                onExpandedChange = onExpandedChange,
                onSearchExpandedChange = { isOpen ->
                    searchExpanded = isOpen
                    if (!isOpen) searchState.clearText()
                },
                onSearchSubmit = {
                    visibleExtensionsState.value.firstOrNull()?.let(selectAndClose)
                },
                onScrubSelectExtension = { extension ->
                    if (extension.id != selectedExtension?.id) {
                        viewModel.selectExtension(extension.id)
                        onExtensionSelected(extension)
                    }
                },
                backProgress = backProgress,
                inRail = inRail,
                fabAnchorVisible = fabAnchorVisible,
            )
        },
    ) {
        if (!itemsMounted) return@FloatingActionButtonMenu
        ExtensionPickerMenuContent(
            visibleExtensionsState = visibleExtensionsState,
            selectedExtensionId = selectedExtension?.id,
            searchExpanded = searchExpanded,
            trimmedQueryState = trimmedQueryState,
            backProgress = backProgress,
            inRail = inRail,
            onSelectExtension = selectAndClose,
            onMoreExtensions = {
                onExpandedChange(false)
                onMoreExtensions()
            },
        )
    }
}

@Composable
private fun FloatingActionButtonMenuScope.ExtensionPickerMenuContent(
    visibleExtensionsState: State<List<ManagedExtension>>,
    selectedExtensionId: String?,
    searchExpanded: Boolean,
    trimmedQueryState: State<String>,
    backProgress: State<Float>,
    inRail: Boolean,
    onSelectExtension: (ManagedExtension) -> Unit,
    onMoreExtensions: () -> Unit,
) {
    val visibleExtensions = visibleExtensionsState.value
    val hasQuery by remember(trimmedQueryState) {
        derivedStateOf { trimmedQueryState.value.isNotEmpty() }
    }
    val showMoreItem = !hasQuery
    val emptySearchVisible = searchExpanded && hasQuery && visibleExtensions.isEmpty()
    val totalItems = when {
        emptySearchVisible -> 1
        showMoreItem -> visibleExtensions.size + 1
        else -> visibleExtensions.size
    }
    val lastItemIndex = (totalItems - 1).coerceAtLeast(0)
    visibleExtensions.forEachIndexed { index, extension ->
        key(extension.id) {
            ExtensionPickerMenuItem(
                extension = extension,
                isSelected = extension.id == selectedExtensionId,
                onClick = { onSelectExtension(extension) },
                modifier = Modifier.extensionItemBackClip(
                    index = index,
                    itemCount = lastItemIndex,
                    backProgress = backProgress,
                    keepStart = inRail,
                ),
            )
        }
    }
    if (emptySearchVisible) {
        ExtensionSearchEmptyPill(
            modifier = Modifier.extensionItemBackClip(
                index = 0,
                itemCount = lastItemIndex,
                backProgress = backProgress,
                keepStart = inRail,
            ),
        )
    }
    if (showMoreItem) {
        FloatingActionButtonMenuItem(
            modifier = Modifier.extensionItemBackClip(
                index = visibleExtensions.size,
                itemCount = lastItemIndex,
                backProgress = backProgress,
                keepStart = inRail,
            ),
            containerColor = colorScheme.surfaceContainerHighest,
            onClick = onMoreExtensions,
            icon = { },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        painterResource(Res.drawable.ic_more_vert),
                        contentDescription = null,
                        Modifier.offset((-8).dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("More")
                }
            },
        )
    }
}

@Composable
private fun FloatingActionButtonMenuScope.ExtensionPickerMenuItem(
    extension: ManagedExtension,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hoverInteraction = remember { MutableInteractionSource() }
    val isHovered by hoverInteraction.collectIsHoveredAsState()
    val showSettingsIcon = isSelected && isHovered

    FloatingActionButtonMenuItem(
        modifier = modifier.hoverable(hoverInteraction, enabled = isSelected),
        containerColor = if (isSelected) colorScheme.tertiary else colorScheme.surfaceContainerHighest,
        onClick = onClick,
        icon = { },
        text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ExtensionPickerItemIcon(
                    extension = extension,
                    showSettingsIcon = showSettingsIcon,
                    modifier = Modifier.offset((-12).dp).size(32.dp),
                )
                Text(text = extension.name)
            }
        },
    )
}

@Composable
private fun ExtensionPickerItemIcon(
    extension: ManagedExtension,
    showSettingsIcon: Boolean,
    modifier: Modifier = Modifier,
) {
    Crossfade(
        targetState = showSettingsIcon,
        animationSpec = motionScheme.fastEffectsSpec(),
        modifier = modifier,
        label = "SelectedExtensionIcon",
    ) { settingsIcon ->
        if (settingsIcon) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_settings),
                    contentDescription = "${extension.name} settings",
                    modifier = Modifier.size(22.dp),
                )
            }
        } else {
            ExtensionIcon(
                extension = extension,
                modifier = Modifier.fillMaxSize().clip(Circle.toShape()),
            )
        }
    }
}

@Composable
private fun ExtensionSearchEmptyPill(modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = colorScheme.surfaceContainerHighest,
        contentColor = colorScheme.onSurfaceVariant,
    ) {
        Box(
            modifier = Modifier
                .height(ExtensionActionButtonSize)
                .padding(horizontal = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "No matching extensions",
                style = typography.bodyMedium,
                maxLines = 1,
            )
        }
    }
}

@Composable
internal fun ExtensionMenuButton(
    expanded: Boolean,
    searchEffects: () -> Float,
    searchExpanded: Boolean,
    extensions: List<ManagedExtension>,
    selectedExtension: ManagedExtension?,
    onButtonClick: () -> Unit,
    onScrubSelectExtension: (ManagedExtension) -> Unit,
    inRail: Boolean = false,
    fabAnchorVisible: Boolean = false,
) {
    val tooltipState = rememberTooltipState()
    LaunchedEffect(expanded) {
        if (expanded) tooltipState.dismiss()
    }
    val scrubState = rememberVerticalScrubState()
    LaunchedEffect(expanded) {
        if (expanded) scrubState.cancel()
    }
    val activeExtensionIndex = remember(extensions, selectedExtension?.id) {
        extensions.indexOfFirst { it.id == selectedExtension?.id }.coerceAtLeast(0)
    }
    val scrubbedExtension = if (!expanded && scrubState.isScrubbing) {
        extensions.getOrNull(scrubState.scrubIndex)
    } else {
        null
    }
    val fabSpatialSpec = motionScheme.fastSpatialSpec<Float>()
    val progressAnim = remember {
        Animatable(if (expanded) 1f else 0f, visibilityThreshold = SPATIAL_VISIBILITY_THRESHOLD)
    }
    LaunchedEffect(expanded, fabSpatialSpec) {
        progressAnim.animateTo(if (expanded) 1f else 0f, fabSpatialSpec)
    }
    val showCloseIcon by remember(progressAnim) {
        derivedStateOf { progressAnim.value > 0.5f }
    }
    val containerSize = ToggleFloatingActionButtonDefaults.containerSize()
    val cornerRadius = ToggleFloatingActionButtonDefaults.containerCornerRadius()
    val baseContainerColor = ToggleFloatingActionButtonDefaults.containerColor(
        initialColor = colorScheme.tertiaryContainer,
        finalColor = colorScheme.tertiary,
    )
    val baseIconColor = iconColor(
        initialColor = colorScheme.onTertiaryContainer,
        finalColor = colorScheme.onTertiary,
    )
    val searchCrossTint = colorScheme.onSurfaceVariant
    val density = LocalDensity.current
    val outline = remember(progressAnim, density, cornerRadius) {
        GenericShape { size, _ ->
            val radius = with(density) { cornerRadius(progressAnim.value).toPx() }
            addRoundRect(
                RoundRect(
                    Rect(0f, 0f, size.width, size.height),
                    CornerRadius(radius),
                ),
            )
        }
    }
    val fabModifier = Modifier
        .semantics {
            traversalIndex = -1f
            stateDescription = if (expanded) "Expanded" else "Collapsed"
            contentDescription = when {
                searchExpanded -> "Close search"
                expanded -> "Close extensions menu"
                else -> "Extensions menu"
            }
        }
        .animateFloatingActionButton(
            visible = true,
            alignment = if (inRail) Alignment.TopCenter else Alignment.BottomEnd,
        )
        .then(
            if (!inRail) {
                Modifier.snackbarFabAnchor(
                    key = "main-extension-fab",
                    visible = fabAnchorVisible,
                )
            } else {
                Modifier
            },
        )
    val scrubModifier = Modifier.verticalScrubGesture(
        state = scrubState,
        enabled = !expanded && extensions.size > 1,
        itemCount = extensions.size,
        activeIndex = activeExtensionIndex,
        onStart = { tooltipState.dismiss() },
        onCommit = { index -> extensions.getOrNull(index)?.let(onScrubSelectExtension) },
    )

    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(
            if (inRail) TooltipAnchorPosition.End else TooltipAnchorPosition.Start,
        ),
        tooltip = { PlainTooltip { Text("Extensions menu") } },
        state = tooltipState,
        enableUserInput = !expanded,
    ) {
        Box(modifier = scrubModifier) {
            ExtensionMenuFabSurface(
                expanded = expanded,
                inRail = inRail,
                fabSize = containerSize(0f),
                progress = { progressAnim.value },
                searchEffects = searchEffects,
                containerSize = containerSize,
                cornerRadius = cornerRadius,
                outline = outline,
                baseContainerColor = baseContainerColor,
                baseIconColor = baseIconColor,
                searchCrossTint = searchCrossTint,
                iconRes = if (showCloseIcon) Res.drawable.ic_close else Res.drawable.ic_extension,
                scrubbedExtension = scrubbedExtension,
                scrubVisualOffsetPx = { scrubState.visualOffsetPx },
                modifier = fabModifier,
                onClick = {
                    if (scrubState.shouldSuppressClick()) return@ExtensionMenuFabSurface
                    tooltipState.dismiss()
                    onButtonClick()
                },
            )
            if (scrubbedExtension != null) {
                ExtensionFabScrubPreview(
                    extension = scrubbedExtension,
                    inRail = inRail,
                )
            }
        }
    }
}

@Composable
private fun ExtensionFabScrubPreview(
    extension: ManagedExtension,
    inRail: Boolean,
) {
    ScrubPreviewPill(
        label = extension.name,
        anchorPosition = if (inRail) TooltipAnchorPosition.End else TooltipAnchorPosition.Start,
        leadingContent = {
            ExtensionIcon(
                extension = extension,
                modifier = Modifier.size(20.dp).clip(Circle.toShape()),
                fallbackIconSize = 14.dp,
            )
        },
    )
}

@Composable
private fun ExtensionMenuFabSurface(
    expanded: Boolean,
    inRail: Boolean,
    fabSize: Dp,
    progress: () -> Float,
    searchEffects: () -> Float,
    containerSize: (Float) -> Dp,
    cornerRadius: (Float) -> Dp,
    outline: Shape,
    baseContainerColor: (Float) -> Color,
    baseIconColor: (Float) -> Color,
    searchCrossTint: Color,
    iconRes: DrawableResource,
    scrubbedExtension: ManagedExtension?,
    scrubVisualOffsetPx: () -> Float,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val surfaceModifier = modifier
        .graphicsLayer {
            val s = searchEffects().coerceIn(0f, 1f)
            val shadowFade = 1f - (s / FAB_SHADOW_FADE_CUTOFF).coerceIn(0f, 1f)
            shadowElevation = if (inRail || shadowFade <= 0.001f) 0f else (6.dp * shadowFade).toPx()
            shape = outline
            clip = true
        }
        .drawBehind {
            val p = progress()
            val s = searchEffects().coerceIn(0f, 1f)
            val bgFade = 1f - ((s - FAB_SHADOW_FADE_CUTOFF) / (1f - FAB_SHADOW_FADE_CUTOFF)).coerceIn(0f, 1f)
            val color = baseContainerColor(p)
            val effectiveAlpha = color.alpha * bgFade
            if (effectiveAlpha > 0.005f) {
                drawRoundRect(
                    color = color.copy(alpha = effectiveAlpha),
                    cornerRadius = CornerRadius(cornerRadius(p).toPx()),
                )
            }
        }
        .toggleable(
            value = expanded,
            onValueChange = { onClick() },
            interactionSource = null,
            indication = ripple(focusRingShape = outline),
        )
        .layout { measurable, constraints ->
            val placeable = measurable.measure(constraints)
            val sizePx = containerSize(progress()).roundToPx().coerceAtLeast(0)
            layout(sizePx, sizePx) {
                placeable.place(
                    (sizePx - placeable.width) / 2,
                    (sizePx - placeable.height) / 2,
                )
            }
        }
    Box(
        modifier = Modifier.size(fabSize),
        contentAlignment = if (inRail) Alignment.TopCenter else Alignment.Center,
    ) {
        Box(
            modifier = surfaceModifier,
            contentAlignment = Alignment.Center,
        ) {
            ExtensionMenuFabContent(
                scrubbedExtension = scrubbedExtension,
                scrubVisualOffsetPx = scrubVisualOffsetPx,
                iconRes = iconRes,
                progress = progress,
                searchEffects = searchEffects,
                baseIconColor = baseIconColor,
                searchCrossTint = searchCrossTint,
            )
        }
    }
}

@Composable
private fun ExtensionMenuFabContent(
    scrubbedExtension: ManagedExtension?,
    scrubVisualOffsetPx: () -> Float,
    iconRes: DrawableResource,
    progress: () -> Float,
    searchEffects: () -> Float,
    baseIconColor: (Float) -> Color,
    searchCrossTint: Color,
) {
    if (scrubbedExtension != null) {
        ExtensionIcon(
            extension = scrubbedExtension,
            modifier = Modifier
                .graphicsLayer { translationY = scrubVisualOffsetPx() }
                .size(28.dp)
                .clip(Circle.toShape()),
            fallbackIconSize = 18.dp,
        )
        return
    }
    Icon(
        painter = painterResource(iconRes),
        contentDescription = null,
        modifier = Modifier.animateIcon(
            checkedProgress = progress,
            color = { p ->
                lerp(baseIconColor(p), searchCrossTint, searchEffects().coerceIn(0f, 1f))
            },
        ),
    )
}
