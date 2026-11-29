package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconButtonShapes
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.withSaveLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

private val PressColorDelay = 100.milliseconds

@Composable
internal fun TransparentIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    checked: Boolean? = null,
    shape: Shape? = null,
    shapes: IconButtonShapes? = null,
    interactionSource: MutableInteractionSource? = null,
    contentColor: Color = LocalContentColor.current,
    pressedContainerColor: Color = colorScheme.secondaryContainer,
    pressedContentColor: Color = colorScheme.onSecondaryContainer,
    content: @Composable BoxScope.() -> Unit,
) {
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val hovered by source.collectIsHoveredAsState()
    val scheme = motionScheme
    val buttonShape = shape ?: animatedButtonShape(shapes ?: IconButtonDefaults.shapes(), pressed)
    val scale = animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = scheme.fastSpatialSpec(),
        label = "Icon button press scale",
    )
    val hoverAlpha = animateFloatAsState(
        targetValue = if (enabled && hovered) 0.10f else 0f,
        animationSpec = scheme.fastEffectsSpec(),
        label = "Icon button hover",
    )
    val reveal = remember { Animatable(0f) }
    val opacity = remember { Animatable(0f) }
    val currentPressColors by rememberUpdatedState(pressedContainerColor to pressedContentColor)
    var origin by remember { mutableStateOf(Offset.Unspecified) }
    var pressColors by remember { mutableStateOf(currentPressColors) }
    var heldPointer by remember { mutableStateOf<TimeMark?>(null) }

    LaunchedEffect(source, scheme) {
        var activePress: PressInteraction.Press? = null
        var activePointer: TimeMark? = null
        var expansion: Job? = null
        var fade: Job? = null
        source.interactions.collect { interaction ->
            when (interaction) {
                is PressInteraction.Press -> {
                    expansion?.cancel()
                    fade?.cancel()
                    activePress = interaction
                    val pointer = heldPointer
                    activePointer = pointer
                    origin = interaction.pressPosition
                    pressColors = currentPressColors
                    opacity.snapTo(0f)
                    reveal.snapTo(0f)
                    expansion = this@LaunchedEffect.launch {
                        val elapsed = pointer?.elapsedNow()?.inWholeMilliseconds ?: 0L
                        delay(PressColorDelay - elapsed.milliseconds)
                        if (pointer != null && heldPointer !== pointer) return@launch
                        opacity.snapTo(1f)
                        reveal.animateTo(1f, scheme.defaultEffectsSpec())
                    }
                }

                else -> {
                    val press = when (interaction) {
                        is PressInteraction.Release -> interaction.press
                        is PressInteraction.Cancel -> interaction.press
                        else -> return@collect
                    }
                    if (press === activePress) {
                        activePress = null
                        val pointer = activePointer
                        activePointer = null
                        val expanding = expansion
                        fade = this@LaunchedEffect.launch {
                            if (pointer != null) snapshotFlow { heldPointer !== pointer }.first { it }
                            if (reveal.value == 0f) expanding?.cancel()
                            else opacity.animateTo(0f, scheme.defaultEffectsSpec())
                        }
                    }
                }
            }
        }
    }

    // Clickable can cancel the tap as soon as it leaves the bounds. Watch for the actual up
    // without consuming events so the fill can stay visible through the rest of the hold.
    val trackHeldPointer = if (enabled) {
        Modifier.pointerInput(Unit) {
            awaitEachGesture {
                val down =
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                heldPointer = TimeSource.Monotonic.markNow()
                try {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.changes.any { it.id == down.id && !it.pressed }) break
                    }
                } finally {
                    heldPointer = null
                }
            }
        }
    } else Modifier

    val input = if (checked == null)
        Modifier.clickable(
            interactionSource = source,
            indication = null,
            enabled = enabled,
            role = Role.Button,
            onClick = onClick,
        )
    else
        Modifier.toggleable(
            value = checked,
            interactionSource = source,
            indication = null,
            enabled = enabled,
            role = Role.Checkbox,
            onValueChange = { onClick() },
        )

    // Scale the drawing inside the button so the hit area stays stable.
    Box(
        modifier.minimumInteractiveComponentSize()
            .size(IconButtonDefaults.smallContainerSize())
            .then(trackHeldPointer)
            .then(input)
    ) {
        Box(
            modifier = Modifier.matchParentSize()
                .graphicsLayer {
                    scaleX = scale.value
                    scaleY = scale.value
                }
                .clip(buttonShape)
                .drawWithCache {
                    val contentPaint = Paint()
                    val contentBounds = Rect(Offset.Zero, size)

                    onDrawWithContent {
                        val hover = hoverAlpha.value.coerceIn(0f, 1f)
                        if (hover > 0f) drawRect(contentColor.copy(alpha = hover))

                        val alpha = opacity.value.coerceIn(0f, 1f)
                        val fraction = reveal.value.coerceIn(0f, 1f)
                        if (alpha == 0f || fraction == 0f) {
                            drawContent()
                            return@onDrawWithContent
                        }

                        val touch = origin.let { if (it.isSpecified) it else center }
                        val x = touch.x.coerceIn(0f, size.width)
                        val y = touch.y.coerceIn(0f, size.height)
                        val pressCenter = Offset(x, y)
                        val radius =
                            hypot(maxOf(x, size.width - x), maxOf(y, size.height - y)) * fraction
                        val (containerColor, iconColor) = pressColors
                        drawCircle(containerColor, radius, pressCenter, alpha = alpha)

                        // Tint only the foreground pixels reached by the same circle.
                        drawContext.canvas.withSaveLayer(contentBounds, contentPaint) {
                            drawContent()
                            drawCircle(
                                iconColor,
                                radius,
                                pressCenter,
                                alpha = alpha,
                                blendMode = BlendMode.SrcAtop
                            )
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            val iconColor = if (enabled) contentColor else contentColor.copy(alpha = 0.5f)
            CompositionLocalProvider(LocalContentColor provides iconColor) { content() }
        }
    }
}

@Composable
internal fun animatedButtonShape(
    source: MutableInteractionSource,
    shapes: IconButtonShapes = IconButtonDefaults.shapes(),
): Shape {
    if (shapes.shape == shapes.pressedShape) return shapes.shape
    val pressed by source.collectIsPressedAsState()
    return animatedButtonShape(shapes, pressed)
}

@Composable
private fun animatedButtonShape(shapes: IconButtonShapes, pressed: Boolean): Shape {
    val rest = shapes.shape
    val down = shapes.pressedShape
    if (rest == down) return rest
    if (rest !is CornerBasedShape || down !is CornerBasedShape) return if (pressed) down else rest

    val fraction = animateFloatAsState(
        targetValue = if (pressed) 1f else 0f,
        animationSpec = motionScheme.fastSpatialSpec(),
        label = "Icon button shape",
    )
    val currentPressed by rememberUpdatedState(pressed)
    return remember(shapes) {
        object : Shape {
            override fun createOutline(
                size: Size,
                layoutDirection: LayoutDirection,
                density: Density,
            ): Outline {
                val shape = rest.lerp(down, fraction.value.coerceIn(0f, 1f)) as? Shape
                    ?: if (currentPressed) down else rest
                return shape.createOutline(size, layoutDirection, density)
            }
        }
    }
}
