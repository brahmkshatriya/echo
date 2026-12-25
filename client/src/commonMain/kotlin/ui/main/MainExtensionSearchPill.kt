package dev.brahmkshatriya.echo.app.ui.main

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleFloatingActionButtonDefaults.animateIcon
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.contentColorFor
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_search_outline
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import kotlin.math.roundToInt

private val ExtensionSearchMaxWidth = 480.dp
internal val ExtensionActionButtonSize = 56.dp
private val ExtensionActionButtonGap = 8.dp
private val ExtensionSearchIconPadding = 16.dp

private data class CircularRevealShape(val fraction: Float) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        @Suppress("unused", "RedundantSuppression") density: Density,
    ): Outline {
        val clamped = fraction.coerceIn(0f, 1f)
        if (clamped <= 0f) return Outline.Rectangle(Rect.Zero)
        val radius = (maxOf(size.width, size.height) / 2f) * clamped
        val cx = size.width / 2f
        val cy = size.height / 2f
        return Outline.Rounded(
            RoundRect(
                left = cx - radius,
                top = cy - radius,
                right = cx + radius,
                bottom = cy + radius,
                cornerRadius = CornerRadius(radius),
            ),
        )
    }
}

@Composable
internal fun ExtensionMenuButtonBar(
    expanded: Boolean,
    searchExpanded: Boolean,
    searchState: TextFieldState,
    extensions: List<ManagedExtension>,
    selectedExtension: ManagedExtension?,
    onExpandedChange: (Boolean) -> Unit,
    onSearchExpandedChange: (Boolean) -> Unit,
    onSearchSubmit: () -> Unit,
    onScrubSelectExtension: (ManagedExtension) -> Unit,
    backProgress: State<Float>,
    inRail: Boolean,
    fabAnchorVisible: Boolean,
) {
    val spatialSpec = motionScheme.fastSpatialSpec<Float>()
    val effectsSpec = motionScheme.defaultEffectsSpec<Float>()
    val fastEffectsSpec = motionScheme.fastEffectsSpec<Float>()

    var showSearch by remember { mutableStateOf(expanded) }
    val revealRadius = remember {
        Animatable(if (expanded) 1f else 0f, visibilityThreshold = EFFECTS_VISIBILITY_THRESHOLD)
    }
    val revealAlpha = remember {
        Animatable(if (expanded) 1f else 0f, visibilityThreshold = EFFECTS_VISIBILITY_THRESHOLD)
    }
    LaunchedEffect(expanded, effectsSpec, fastEffectsSpec) {
        if (expanded) {
            showSearch = true
            coroutineScope {
                launch { revealRadius.animateTo(1f, effectsSpec) }
                launch { revealAlpha.animateTo(1f, fastEffectsSpec) }
            }
        } else if (showSearch) {
            coroutineScope {
                launch { revealRadius.animateTo(0f, effectsSpec) }
                launch { revealAlpha.animateTo(0f, fastEffectsSpec) }
            }
            showSearch = false
        }
    }

    val searchOpen = expanded && searchExpanded
    var keepInputMounted by remember { mutableStateOf(searchOpen) }
    val mountSearchInput = searchOpen || keepInputMounted
    val searchSpatial = remember {
        Animatable(if (searchOpen) 1f else 0f, visibilityThreshold = SPATIAL_VISIBILITY_THRESHOLD)
    }
    val searchEffects = remember {
        Animatable(if (searchOpen) 1f else 0f, visibilityThreshold = EFFECTS_VISIBILITY_THRESHOLD)
    }
    LaunchedEffect(searchOpen, spatialSpec, fastEffectsSpec) {
        if (searchOpen) {
            keepInputMounted = true
            coroutineScope {
                launch { searchSpatial.animateTo(1f, spatialSpec) }
                launch { searchEffects.animateTo(1f, fastEffectsSpec) }
            }
        } else {
            coroutineScope {
                launch { searchSpatial.animateTo(0f, spatialSpec) }
                launch { searchEffects.animateTo(0f, fastEffectsSpec) }
            }
            keepInputMounted = false
        }
    }

    val handleFabClick = {
        when {
            !expanded -> onExpandedChange(true)
            searchExpanded && searchState.text.isNotEmpty() -> searchState.clearText()
            searchExpanded -> onSearchExpandedChange(false)
            else -> onExpandedChange(false)
        }
    }

    Layout(
        content = {
            if (showSearch) {
                ExtensionMorphingSearchPill(
                    searchExpanded = searchExpanded,
                    mountInput = mountSearchInput,
                    searchEffects = { searchEffects.value },
                    searchState = searchState,
                    inRail = inRail,
                    onExpandSearch = { onSearchExpandedChange(true) },
                    onSubmit = onSearchSubmit,
                )
            }
            ExtensionMenuButton(
                expanded = expanded,
                searchEffects = { searchEffects.value },
                searchExpanded = searchExpanded,
                extensions = extensions,
                selectedExtension = selectedExtension,
                onButtonClick = handleFabClick,
                onScrubSelectExtension = onScrubSelectExtension,
                inRail = inRail,
                fabAnchorVisible = fabAnchorVisible,
            )
        },
    ) { measurables, constraints ->
        val fabSizePx = ExtensionActionButtonSize.roundToPx()
        val gapPx = ExtensionActionButtonGap.roundToPx()
        val hasSearch = measurables.size == 2
        val fabPlaceable = measurables.last().measure(Constraints.fixed(fabSizePx, fabSizePx))

        if (!hasSearch) {
            layout(fabSizePx, fabSizePx) {
                fabPlaceable.placeRelative(0, 0)
            }
        } else {
            val collapsedRowWidth = fabSizePx + gapPx + fabSizePx
            val maxExpandedWidth = minOf(
                constraints.maxWidth,
                ExtensionSearchMaxWidth.roundToPx(),
            ).coerceAtLeast(collapsedRowWidth)
            val maxExpandOvershootPx = (FloatingMenuInset - 4.dp).roundToPx().coerceAtLeast(0)
            val geometry = computeSearchPillGeometry(
                inRail = inRail,
                spatial = searchSpatial.value,
                collapsedRowWidth = collapsedRowWidth,
                maxExpandedWidth = maxExpandedWidth,
                maxExpandOvershootPx = maxExpandOvershootPx,
                fabSizePx = fabSizePx,
                gapPx = gapPx,
            )
            val searchPlaceable = measurables[0].measure(Constraints.fixed(geometry.pillWidth, fabSizePx))
            val fabX = if (inRail) 0 else geometry.layoutWidth - fabSizePx

            layout(geometry.layoutWidth, fabSizePx) {
                searchPlaceable.placeRelativeWithLayer(geometry.pillX, 0) {
                    val backFactor = 1f - backProgress.value.coerceIn(0f, 1f)
                    val radius = (revealRadius.value * backFactor).coerceIn(0f, 1f)
                    alpha = (revealAlpha.value * backFactor).coerceIn(0f, 1f)
                    if (radius < 0.999f) {
                        clip = true
                        shape = CircularRevealShape(radius)
                    }
                }
                fabPlaceable.placeRelative(fabX, 0)
            }
        }
    }
}

private data class SearchPillGeometry(
    val layoutWidth: Int,
    val pillX: Int,
    val pillWidth: Int,
)

private fun softBoundOvershoot(amount: Float, limit: Float): Float {
    if (amount <= 0f || limit <= 0f) return 0f
    return (limit * amount) / (limit + amount)
}

private fun computeSearchPillGeometry(
    inRail: Boolean,
    spatial: Float,
    collapsedRowWidth: Int,
    maxExpandedWidth: Int,
    maxExpandOvershootPx: Int,
    fabSizePx: Int,
    gapPx: Int,
): SearchPillGeometry {
    val underFabSpan = fabSizePx + gapPx
    val freeSpan = (maxExpandedWidth - collapsedRowWidth).toFloat()
    val underFabGap = (underFabSpan * (1f - spatial.coerceAtLeast(0f))).roundToInt().coerceAtLeast(0)

    if (spatial >= 0f) {
        val rawExtent = collapsedRowWidth + freeSpan * spatial
        val boundedExtent = if (rawExtent > maxExpandedWidth) {
            maxExpandedWidth + softBoundOvershoot(rawExtent - maxExpandedWidth, maxExpandOvershootPx.toFloat())
        } else {
            rawExtent
        }
        val freeExtent = boundedExtent.roundToInt()
        val layoutWidth = freeExtent.coerceIn(collapsedRowWidth, maxExpandedWidth)
        val pillWidth = (freeExtent - underFabGap).coerceAtLeast(fabSizePx)
        val pillX = if (inRail) underFabGap else layoutWidth - freeExtent
        return SearchPillGeometry(layoutWidth = layoutWidth, pillX = pillX, pillWidth = pillWidth)
    }

    // Carry smooth C1-continuous center momentum on the negative collapse undershoot
    // without squishing the 56.dp circle or touching the adjacent close FAB.
    val centerRate = (freeSpan - underFabSpan).coerceAtLeast(0f) / 2f
    val rawShift = -centerRate * spatial
    val maxSafeShift = (gapPx * 0.65f).coerceAtLeast(1f)
    val smoothShift = softBoundOvershoot(rawShift, maxSafeShift).roundToInt()
    val pillX = if (inRail) underFabSpan - smoothShift else smoothShift
    return SearchPillGeometry(layoutWidth = collapsedRowWidth, pillX = pillX, pillWidth = fabSizePx)
}

@Composable
private fun ExtensionMorphingSearchPill(
    searchExpanded: Boolean,
    mountInput: Boolean,
    searchEffects: () -> Float,
    searchState: TextFieldState,
    inRail: Boolean,
    onExpandSearch: () -> Unit,
    onSubmit: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val tooltipState = rememberTooltipState()
    LaunchedEffect(searchExpanded) {
        if (searchExpanded) tooltipState.dismiss()
    }
    val containerColor = colorScheme.surfaceContainerHighest
    val contentColor = contentColorFor(containerColor)

    val pillClickModifier = if (!searchExpanded) {
        Modifier.clickable {
            tooltipState.dismiss()
            onExpandSearch()
        }
    } else {
        Modifier.clickable(interactionSource = null, indication = null) {
            focusRequester.requestFocus()
            keyboardController?.show()
        }
    }

    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(
            if (inRail) TooltipAnchorPosition.End else TooltipAnchorPosition.Start,
        ),
        tooltip = { PlainTooltip { Text("Search extensions") } },
        state = tooltipState,
        enableUserInput = !searchExpanded,
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            shape = CircleShape,
            color = containerColor,
            contentColor = contentColor,
        ) {
            ExtensionMorphingSearchContent(
                searchExpanded = searchExpanded,
                mountInput = mountInput,
                searchEffects = searchEffects,
                searchState = searchState,
                contentColor = contentColor,
                inRail = inRail,
                focusRequester = focusRequester,
                onSubmit = onSubmit,
                modifier = Modifier
                    .fillMaxSize()
                    .then(pillClickModifier),
            )
        }
    }
}

@Composable
private fun ExtensionMorphingSearchContent(
    searchExpanded: Boolean,
    mountInput: Boolean,
    searchEffects: () -> Float,
    searchState: TextFieldState,
    contentColor: Color,
    inRail: Boolean,
    focusRequester: FocusRequester,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val variantColor = colorScheme.onSurfaceVariant
    Box(modifier = modifier) {
        Icon(
            painter = painterResource(Res.drawable.ic_search_outline),
            contentDescription = if (searchExpanded) null else "Search extensions",
            modifier = Modifier
                .align(if (inRail) Alignment.CenterEnd else Alignment.CenterStart)
                .padding(horizontal = ExtensionSearchIconPadding)
                .animateIcon(
                    checkedProgress = searchEffects,
                    color = { p -> lerp(contentColor, variantColor, p.coerceIn(0f, 1f)) },
                    size = { 24.dp },
                ),
        )
        if (mountInput) {
            val startPad = if (inRail) ExtensionActionButtonSize else 52.dp
            val endPad = if (inRail) 52.dp else ExtensionActionButtonSize
            ExtensionSearchInputBox(
                searchExpanded = searchExpanded,
                searchState = searchState,
                contentColor = contentColor,
                focusRequester = focusRequester,
                onSubmit = onSubmit,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = startPad, end = endPad)
                    .graphicsLayer {
                        alpha = ((searchEffects() - 0.15f) / 0.85f).coerceIn(0f, 1f)
                    },
            )
        }
    }
}

@Composable
private fun ExtensionSearchInputBox(
    searchExpanded: Boolean,
    searchState: TextFieldState,
    contentColor: Color,
    focusRequester: FocusRequester,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    LaunchedEffect(searchExpanded) {
        if (searchExpanded) {
            focusRequester.requestFocus()
            keyboardController?.show()
        } else {
            keyboardController?.hide()
        }
    }
    val textStyle = typography.titleMedium.copy(color = contentColor)
    Box(modifier = modifier, contentAlignment = Alignment.CenterStart) {
        BasicTextField(
            state = searchState,
            lineLimits = TextFieldLineLimits.SingleLine,
            textStyle = textStyle,
            cursorBrush = SolidColor(colorScheme.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            onKeyboardAction = { onSubmit() },
            modifier = Modifier
                .fillMaxSize()
                .focusRequester(focusRequester),
            decorator = { innerTextField ->
                ExtensionSearchInputDecorator(
                    isEmpty = searchState.text.isEmpty(),
                    innerTextField = innerTextField,
                )
            },
        )
    }
}

@Composable
private fun ExtensionSearchInputDecorator(
    isEmpty: Boolean,
    innerTextField: @Composable () -> Unit,
) {
    Box(contentAlignment = Alignment.CenterStart) {
        if (isEmpty) {
            Text(
                text = "Search",
                style = typography.titleMedium,
                color = colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
            )
        }
        innerTextField()
    }
}
