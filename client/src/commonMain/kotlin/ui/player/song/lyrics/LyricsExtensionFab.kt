package dev.brahmkshatriya.echo.app.ui.player.song.lyrics

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.material3.FloatingActionButtonMenu
import androidx.compose.material3.FloatingActionButtonMenuItem
import androidx.compose.material3.FloatingActionButtonMenuScope
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes.Companion.Circle
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleFloatingActionButtonDefaults
import androidx.compose.material3.ToggleFloatingActionButtonDefaults.animateIcon
import androidx.compose.material3.ToggleFloatingActionButtonDefaults.iconColor
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.ripple
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.ui.components.ExtensionIcon
import dev.brahmkshatriya.echo.app.ui.components.FabMenuScrim
import dev.brahmkshatriya.echo.app.ui.components.ScrubPreviewPill
import dev.brahmkshatriya.echo.app.ui.components.rememberFabMenuBackProgress
import dev.brahmkshatriya.echo.app.ui.components.rememberVerticalScrubState
import dev.brahmkshatriya.echo.app.ui.components.verticalScrubGesture
import dev.brahmkshatriya.echo.app.ui.player.playerBottomBarControlSize
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_close
import echo.client.generated.resources.ic_extension
import org.jetbrains.compose.resources.painterResource

internal val LyricsExtensionFabSize = playerBottomBarControlSize
private val LyricsFabMenuInsetCompensation = 8.dp
private const val LYRICS_FAB_SPATIAL_THRESHOLD = 0.001f
private val LyricsScrubInitialThreshold = 8.dp
private val LyricsScrubStepDistance = 32.dp
private val LyricsScrubMaxVisualOffset = 6.dp
private val LyricsFabContainerSize: (Float) -> Dp = { LyricsExtensionFabSize }
private val LyricsFabCornerRadius: (Float) -> Dp = { progress ->
    lerp(14.dp, LyricsExtensionFabSize / 2f, progress)
}

@Composable
internal fun rememberLyricsExtensionMenuBackProgress(expanded: MutableState<Boolean>): State<Float> =
    rememberFabMenuBackProgress(expanded)

@Composable
internal fun LyricsExtensionPickerScrim(
    visible: Boolean,
    backProgress: State<Float>,
    onDismiss: () -> Unit,
) {
    FabMenuScrim(
        visible = visible,
        backProgress = backProgress,
        contentDescription = "Close lyrics extension picker",
        onDismiss = onDismiss,
    )
}

@Composable
internal fun LyricsExtensionFabMenu(
    visible: Boolean,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    backProgress: State<Float>,
    extensions: List<ManagedExtension>,
    selectedExtensionId: String?,
    interactive: Boolean,
    onSelectExtension: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val selectedExtension = remember(extensions, selectedExtensionId) {
        selectedExtensionId?.let { id -> extensions.firstOrNull { it.id == id } }
    }
    val backClipping by remember(backProgress) {
        derivedStateOf { backProgress.value > 0f && backProgress.value < 1f }
    }
    val expandItems = expanded || backClipping
    val menuTransition = updateTransition(expandItems, label = "Lyrics extension menu items")
    menuTransition.animateFloat(
        transitionSpec = { motionScheme.slowEffectsSpec() },
        label = "Retain exiting lyrics menu items",
    ) { isExpanded -> if (isExpanded) 1f else 0f }
    val itemsMounted = menuTransition.currentState || menuTransition.targetState

    AnimatedVisibility(
        visible = visible,
        modifier = modifier.offset(
            x = LyricsFabMenuInsetCompensation,
            y = LyricsFabMenuInsetCompensation,
        ),
        enter = fadeIn(motionScheme.fastEffectsSpec()) +
            scaleIn(
                animationSpec = motionScheme.fastSpatialSpec(),
                initialScale = 0.85f,
                transformOrigin = TransformOrigin(1f, 1f),
            ),
        exit = fadeOut(motionScheme.fastEffectsSpec()) +
            scaleOut(
                animationSpec = motionScheme.fastSpatialSpec(),
                targetScale = 0.85f,
                transformOrigin = TransformOrigin(1f, 1f),
            ),
    ) {
        FloatingActionButtonMenu(
            expanded = expandItems,
            horizontalAlignment = Alignment.End,
            button = {
                LyricsExtensionFabButton(
                    expanded = expanded,
                    extensions = extensions,
                    selectedExtension = selectedExtension,
                    interactive = interactive,
                    onClick = { onExpandedChange(!expanded) },
                    onScrubSelectExtension = onSelectExtension,
                )
            },
        ) {
            if (!itemsMounted) return@FloatingActionButtonMenu
            LyricsExtensionMenuItems(
                extensions = extensions,
                selectedExtensionId = selectedExtensionId,
                backProgress = backProgress,
                onSelect = { nextId ->
                    onExpandedChange(false)
                    onSelectExtension(nextId)
                },
            )
        }
    }
}

@Composable
private fun FloatingActionButtonMenuScope.LyricsExtensionMenuItems(
    extensions: List<ManagedExtension>,
    selectedExtensionId: String?,
    backProgress: State<Float>,
    onSelect: (String?) -> Unit,
) {
    val lastItemIndex = extensions.size.coerceAtLeast(0)
    extensions.forEachIndexed { index, extension ->
        key(extension.id) {
            val isSelected = extension.id == selectedExtensionId
            LyricsExtensionMenuItem(
                extension = extension,
                isSelected = isSelected,
                onClick = { onSelect(if (isSelected) null else extension.id) },
                modifier = Modifier.lyricsMenuItemBackClip(
                    index = index,
                    itemCount = lastItemIndex,
                    backProgress = backProgress,
                ),
            )
        }
    }
    AllLyricsExtensionsMenuItem(
        isSelected = selectedExtensionId == null,
        onClick = { onSelect(null) },
        modifier = Modifier.lyricsMenuItemBackClip(
            index = extensions.size,
            itemCount = lastItemIndex,
            backProgress = backProgress,
        ),
    )
}

@Composable
private fun LyricsExtensionFabButton(
    expanded: Boolean,
    extensions: List<ManagedExtension>,
    selectedExtension: ManagedExtension?,
    interactive: Boolean,
    onClick: () -> Unit,
    onScrubSelectExtension: (String?) -> Unit,
) {
    val scrubOptions = remember(extensions) { listOf<ManagedExtension?>(null) + extensions }
    val activeIndex = remember(scrubOptions, selectedExtension?.id) {
        scrubOptions.indexOfFirst { it?.id == selectedExtension?.id }.coerceAtLeast(0)
    }
    val scrubState = rememberVerticalScrubState()
    LaunchedEffect(expanded) {
        if (expanded) scrubState.cancel()
    }
    val isScrubbing = !expanded && scrubState.isScrubbing
    val scrubbedOption = if (isScrubbing) scrubOptions.getOrNull(scrubState.scrubIndex) else null

    val spatialSpec = motionScheme.fastSpatialSpec<Float>()
    val progressAnim = remember {
        Animatable(if (expanded) 1f else 0f, visibilityThreshold = LYRICS_FAB_SPATIAL_THRESHOLD)
    }
    LaunchedEffect(expanded, spatialSpec) {
        progressAnim.animateTo(if (expanded) 1f else 0f, spatialSpec)
    }
    val showCloseIcon by remember(progressAnim) {
        derivedStateOf { progressAnim.value > 0.5f }
    }

    val baseContainerColor = ToggleFloatingActionButtonDefaults.containerColor(
        initialColor = colorScheme.tertiaryContainer,
        finalColor = colorScheme.tertiary,
    )
    val baseIconColor = iconColor(
        initialColor = colorScheme.onTertiaryContainer,
        finalColor = colorScheme.onTertiary,
    )
    val density = LocalDensity.current
    val outline = remember(progressAnim, density) {
        GenericShape { size, _ ->
            val radius = with(density) { LyricsFabCornerRadius(progressAnim.value).toPx() }
            addRoundRect(
                RoundRect(
                    Rect(0f, 0f, size.width, size.height),
                    CornerRadius(radius),
                ),
            )
        }
    }

    val scrubModifier = Modifier.verticalScrubGesture(
        state = scrubState,
        enabled = interactive && !expanded && scrubOptions.size > 1,
        itemCount = scrubOptions.size,
        activeIndex = activeIndex,
        initialThreshold = LyricsScrubInitialThreshold,
        stepDistance = LyricsScrubStepDistance,
        maxVisualOffset = LyricsScrubMaxVisualOffset,
        onCommit = { index ->
            val targetId = scrubOptions.getOrNull(index)?.id
            onScrubSelectExtension(targetId)
        },
    )

    Box(modifier = scrubModifier) {
        LyricsExtensionFabSurface(
            expanded = expanded,
            interactive = interactive,
            fabSize = LyricsFabContainerSize(0f),
            progress = { progressAnim.value },
            containerSize = LyricsFabContainerSize,
            cornerRadius = LyricsFabCornerRadius,
            outline = outline,
            baseContainerColor = baseContainerColor,
            baseIconColor = baseIconColor,
            showCloseIcon = showCloseIcon,
            isScrubbing = isScrubbing,
            displayedExtension = if (isScrubbing) scrubbedOption else selectedExtension,
            scrubVisualOffsetPx = { scrubState.visualOffsetPx },
            selectedExtensionName = selectedExtension?.name,
            onClick = {
                if (!scrubState.shouldSuppressClick()) onClick()
            },
        )

        if (isScrubbing) {
            ScrubPreviewPill(
                label = scrubbedOption?.name ?: "All",
                anchorPosition = TooltipAnchorPosition.Start,
                leadingContent = {
                    if (scrubbedOption != null) {
                        ExtensionIcon(
                            extension = scrubbedOption,
                            modifier = Modifier.size(20.dp).clip(Circle.toShape()),
                            fallbackIconSize = 14.dp,
                        )
                    } else {
                        Icon(
                            painter = painterResource(Res.drawable.ic_extension),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                },
            )
        }
    }
}

@Composable
private fun LyricsExtensionFabSurface(
    expanded: Boolean,
    interactive: Boolean,
    fabSize: Dp,
    progress: () -> Float,
    containerSize: (Float) -> Dp,
    cornerRadius: (Float) -> Dp,
    outline: GenericShape,
    baseContainerColor: (Float) -> Color,
    baseIconColor: (Float) -> Color,
    showCloseIcon: Boolean,
    isScrubbing: Boolean,
    displayedExtension: ManagedExtension?,
    scrubVisualOffsetPx: () -> Float,
    selectedExtensionName: String?,
    onClick: () -> Unit,
) {
    val label = when {
        expanded -> "Close lyrics extensions menu"
        selectedExtensionName != null -> "Lyrics extension: $selectedExtensionName"
        else -> "Lyrics extensions: All"
    }
    Box(
        modifier = Modifier.size(fabSize),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .semantics {
                    traversalIndex = -1f
                    stateDescription = if (expanded) "Expanded" else "Collapsed"
                    contentDescription = label
                }
                .graphicsLayer {
                    shadowElevation = 6.dp.toPx()
                    shape = outline
                    clip = true
                }
                .drawBehind {
                    val p = progress()
                    drawRoundRect(
                        color = baseContainerColor(p),
                        cornerRadius = CornerRadius(cornerRadius(p).toPx()),
                    )
                }
                .toggleable(
                    value = expanded,
                    enabled = interactive,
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
                },
            contentAlignment = Alignment.Center,
        ) {
            LyricsExtensionFabGlyph(
                showCloseIcon = showCloseIcon,
                isScrubbing = isScrubbing,
                displayedExtension = displayedExtension,
                scrubVisualOffsetPx = scrubVisualOffsetPx,
                progress = progress,
                baseIconColor = baseIconColor,
            )
        }
    }
}

@Composable
private fun LyricsExtensionFabGlyph(
    showCloseIcon: Boolean,
    isScrubbing: Boolean,
    displayedExtension: ManagedExtension?,
    scrubVisualOffsetPx: () -> Float,
    progress: () -> Float,
    baseIconColor: (Float) -> Color,
) {
    if (showCloseIcon) {
        Icon(
            painter = painterResource(Res.drawable.ic_close),
            contentDescription = null,
            modifier = Modifier.animateIcon(
                checkedProgress = progress,
                color = baseIconColor,
            ),
        )
        return
    }
    if (displayedExtension != null) {
        ExtensionIcon(
            extension = displayedExtension,
            modifier = Modifier
                .graphicsLayer {
                    if (isScrubbing) translationY = scrubVisualOffsetPx()
                }
                .size(26.dp)
                .clip(Circle.toShape()),
            fallbackIconSize = 16.dp,
        )
        return
    }
    Icon(
        painter = painterResource(Res.drawable.ic_extension),
        contentDescription = null,
        modifier = Modifier
            .graphicsLayer {
                if (isScrubbing) translationY = scrubVisualOffsetPx()
            }
            .animateIcon(
                checkedProgress = progress,
                color = baseIconColor,
            ),
    )
}

@Composable
private fun FloatingActionButtonMenuScope.LyricsExtensionMenuItem(
    extension: ManagedExtension,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FloatingActionButtonMenuItem(
        modifier = modifier,
        containerColor = if (isSelected) colorScheme.tertiary else colorScheme.surfaceContainerHighest,
        onClick = onClick,
        icon = {},
        text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ExtensionIcon(
                    extension = extension,
                    modifier = Modifier.offset((-12).dp).size(32.dp).clip(Circle.toShape()),
                    fallbackIconSize = 18.dp,
                )
                Text(
                    text = extension.name,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
    )
}

@Composable
private fun FloatingActionButtonMenuScope.AllLyricsExtensionsMenuItem(
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FloatingActionButtonMenuItem(
        modifier = modifier,
        containerColor = if (isSelected) colorScheme.tertiary else colorScheme.surfaceContainerHighest,
        onClick = onClick,
        icon = {},
        text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier.offset((-12).dp).size(32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_extension),
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Text("All")
            }
        },
    )
}

private fun Modifier.lyricsMenuItemBackClip(
    index: Int,
    itemCount: Int,
    backProgress: State<Float>,
): Modifier = graphicsLayer {
    val raw = backProgress.value.coerceIn(0f, 1f)
    if (raw <= 0f) return@graphicsLayer
    val stagger = if (itemCount > 0) (itemCount - index).toFloat() / itemCount.toFloat() * 0.25f else 0f
    val local = ((raw - stagger) / (1f - stagger)).coerceIn(0f, 1f)
    alpha = 1f - local
    val scale = 1f - 0.12f * local
    scaleX = scale
    scaleY = scale
    transformOrigin = TransformOrigin(1f, 0.5f)
}
