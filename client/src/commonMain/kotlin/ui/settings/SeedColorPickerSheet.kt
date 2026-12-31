package dev.brahmkshatriya.echo.app.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.delete
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.settings.AppThemeGenerator
import dev.brahmkshatriya.echo.app.settings.AppThemeSeedSource
import dev.brahmkshatriya.echo.app.ui.components.EchoModalBottomSheet
import dev.brahmkshatriya.echo.app.ui.components.EchoSheetHeader
import dev.brahmkshatriya.echo.app.ui.extensions.rememberSafeEchoSheetDismiss
import dev.brahmkshatriya.echo.app.ui.feed.parseHexColorOrNull
import dev.brahmkshatriya.echo.app.ui.theme.cachedThemeColorScheme
import dev.brahmkshatriya.echo.app.ui.theme.generateThemeColorScheme
import dev.brahmkshatriya.echo.app.ui.theme.putCachedThemeColorScheme
import dev.brahmkshatriya.echo.app.ui.theme.themeColorSchemeCacheKey
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlin.math.max
import kotlin.math.min
import kotlin.time.Duration.Companion.milliseconds

@Composable
internal fun SeedColorPickerSheet(
    initialColor: Color,
    generator: AppThemeGenerator,
    isDark: Boolean,
    onDismiss: () -> Unit,
    onApply: (Color) -> Unit,
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val dismiss = rememberSafeEchoSheetDismiss(sheetState = sheetState, onDismiss = onDismiss)

    val initialHsv = remember(initialColor) { colorToHsv(initialColor) }
    var hue by remember { mutableFloatStateOf(initialHsv[0]) }
    var saturation by remember { mutableFloatStateOf(initialHsv[1]) }
    var value by remember { mutableFloatStateOf(initialHsv[2]) }
    val hexTextState = rememberTextFieldState(
        initialText = formatHexColor(initialColor.toArgb().toLong() and 0xFFFFFFFFL),
    )
    var editingHex by remember { mutableStateOf(false) }
    var syncedHexPending by remember { mutableStateOf<String?>(null) }

    val selectedColor = remember(hue, saturation, value) { Color.hsv(hue, saturation, value) }
    val hexText = hexTextState.text.toString()
    val hexError = if (editingHex && parseHexColorOrNull(hexText) == null) {
        "Needs 6-digit hex (e.g. #22BBFF)"
    } else {
        null
    }
    val initialPreviewScheme = remember(initialColor, generator, isDark) {
        val key = themeColorSchemeCacheKey(
            generator = generator,
            seedSource = AppThemeSeedSource.Color,
            customSeedColor = initialColor,
            imagePalette = null,
            imageSeedHash = 0,
            systemTheme = null,
            isDark = isDark,
        )
        cachedThemeColorScheme(key) ?: generateThemeColorScheme(
            generator = generator,
            seedSource = AppThemeSeedSource.Color,
            customSeedColor = initialColor,
            imagePalette = null,
            imageSeedHash = 0,
            systemTheme = null,
            isDark = isDark,
        ).also { putCachedThemeColorScheme(key, it) }
    }
    var previewScheme by remember(initialPreviewScheme) { mutableStateOf(initialPreviewScheme) }

    LaunchedEffect(generator, isDark) {
        snapshotFlow { selectedColor }
            .collectLatest { color ->
                delay(40.milliseconds)
                val key = themeColorSchemeCacheKey(
                    generator = generator,
                    seedSource = AppThemeSeedSource.Color,
                    customSeedColor = color,
                    imagePalette = null,
                    imageSeedHash = 0,
                    systemTheme = null,
                    isDark = isDark,
                )
                previewScheme = getOrComputeThemeColorScheme(key) {
                    generateThemeColorScheme(
                        generator = generator,
                        seedSource = AppThemeSeedSource.Color,
                        customSeedColor = color,
                        imagePalette = null,
                        imageSeedHash = 0,
                        systemTheme = null,
                        isDark = isDark,
                    )
                }
            }
    }

    LaunchedEffect(selectedColor) {
        if (!editingHex) {
            val formatted = formatHexColor(selectedColor.toArgb().toLong() and 0xFFFFFFFFL)
            if (hexTextState.text.toString() != formatted) {
                syncedHexPending = formatted
                hexTextState.setTextAndPlaceCursorAtEnd(formatted)
            }
        }
    }

    LaunchedEffect(hexTextState) {
        snapshotFlow { hexTextState.text.toString() }
            .drop(1)
            .collect { text ->
                if (text == syncedHexPending) {
                    syncedHexPending = null
                    return@collect
                }
                syncedHexPending = null
                editingHex = true
                parseHexColorOrNull(text)?.let { parsed ->
                    val hsv = colorToHsv(parsed)
                    hue = hsv[0]
                    saturation = hsv[1]
                    value = hsv[2]
                }
            }
    }

    EchoModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(top = 12.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SeedColorPickerHeader(
                generatorLabel = generator.label,
                primary = previewScheme.primary,
                secondary = previewScheme.secondary,
                tertiary = previewScheme.tertiary,
                onDismiss = dismiss,
            )
            SaturationValuePickerBox(
                hue = hue,
                saturation = saturation,
                value = value,
                onChange = { s, v ->
                    editingHex = false
                    saturation = s
                    value = v
                },
            )
            HueSliderBar(
                hue = hue,
                onHueChange = { nextHue ->
                    editingHex = false
                    hue = nextHue
                },
            )
            SeedColorHexRow(
                selectedColor = selectedColor,
                hexTextState = hexTextState,
                errorText = hexError,
            )
            Button(
                onClick = {
                    val appliedColor = if (editingHex) parseHexColorOrNull(hexText) else selectedColor
                    if (appliedColor != null) {
                        onApply(appliedColor)
                        dismiss()
                    }
                },
                enabled = hexError == null,
                shapes = ButtonDefaults.shapes(),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
            ) {
                Text("Apply")
            }
        }
    }
}

@Composable
private fun SeedColorPickerHeader(
    generatorLabel: String,
    primary: Color,
    secondary: Color,
    tertiary: Color,
    onDismiss: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TriColorPaletteCircle(
            primary = primary,
            secondary = secondary,
            tertiary = tertiary,
            isSelected = false,
            size = 42.dp,
        )
        EchoSheetHeader(
            title = "Pick a color",
            subtitle = "$generatorLabel preview",
            onDismiss = onDismiss,
            contentPadding = PaddingValues(0.dp),
            modifier = Modifier.weight(1f),
        )
    }
}

private val HexColorInputTransformation = InputTransformation {
    var i = 0
    while (i < length) {
        val ch = asCharSequence()[i]
        when {
            i >= 7 -> delete(i, length)
            ch in 'a'..'f' -> {
                replace(i, i + 1, ch.uppercase())
                i++
            }
            ch == '#' || ch in '0'..'9' || ch in 'A'..'F' -> i++
            else -> delete(i, i + 1)
        }
    }
}

@Composable
private fun SeedColorHexRow(
    selectedColor: Color,
    hexTextState: TextFieldState,
    errorText: String?,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .padding(top = 8.dp)
                .size(48.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(selectedColor)
                .border(1.dp, colorScheme.outlineVariant, RoundedCornerShape(14.dp)),
        )
        OutlinedTextField(
            state = hexTextState,
            inputTransformation = HexColorInputTransformation,
            lineLimits = TextFieldLineLimits.SingleLine,
            isError = errorText != null,
            supportingText = errorText?.let { msg -> { Text(msg) } },
            label = { Text("Hex") },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.weight(1f),
        )
    }
}

private fun updateSvFromOffset(
    position: Offset,
    size: IntSize,
    onChange: (saturation: Float, value: Float) -> Unit,
) {
    if (size.width <= 0 || size.height <= 0) return
    val s = (position.x / size.width.toFloat()).coerceIn(0f, 1f)
    val v = (1f - position.y / size.height.toFloat()).coerceIn(0f, 1f)
    onChange(s, v)
}

private suspend fun PointerInputScope.detectDragPositions(
    onPosition: (Offset) -> Unit,
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        down.consume()
        onPosition(down.position)
        var activePointerId = down.id
        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull { it.id == activePointerId }
                ?: event.changes.firstOrNull()
                ?: break
            if (!change.pressed) {
                change.consume()
                break
            }
            activePointerId = change.id
            change.consume()
            onPosition(change.position)
        }
    }
}

@Composable
private fun SaturationValuePickerBox(
    hue: Float,
    saturation: Float,
    value: Float,
    onChange: (saturation: Float, value: Float) -> Unit,
) {
    val hueColor = remember(hue) { Color.hsv(hue, 1f, 1f) }
    val selectedColor = remember(hue, saturation, value) { Color.hsv(hue, saturation, value) }
    val latestOnChange by rememberUpdatedState(onChange)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(190.dp)
            .clip(RoundedCornerShape(18.dp))
            .border(1.dp, colorScheme.outlineVariant.copy(alpha = 0.5f), RoundedCornerShape(18.dp))
            .pointerInput(Unit) {
                detectDragPositions { position ->
                    updateSvFromOffset(position, size, latestOnChange)
                }
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawRect(brush = Brush.horizontalGradient(listOf(Color.White, hueColor)))
            drawRect(brush = Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
            val thumbCenter = Offset(
                x = (saturation * size.width).coerceIn(0f, size.width),
                y = ((1f - value) * size.height).coerceIn(0f, size.height),
            )
            drawCircle(
                color = Color.Black.copy(alpha = 0.35f),
                radius = 12.dp.toPx(),
                center = thumbCenter,
            )
            drawCircle(
                color = selectedColor,
                radius = 9.dp.toPx(),
                center = thumbCenter,
            )
            drawCircle(
                color = Color.White,
                radius = 9.dp.toPx(),
                center = thumbCenter,
                style = Stroke(width = 2.5.dp.toPx()),
            )
        }
    }
}

private fun updateHueFromOffset(
    position: Offset,
    size: IntSize,
    onHueChange: (Float) -> Unit,
) {
    if (size.width <= 0) return
    val next = ((position.x / size.width.toFloat()).coerceIn(0f, 1f)) * 360f
    onHueChange(next.coerceIn(0f, 359.9f))
}

@Composable
private fun HueSliderBar(
    hue: Float,
    onHueChange: (Float) -> Unit,
) {
    val spectrumColors = remember {
        listOf(
            Color.hsv(0f, 1f, 1f),
            Color.hsv(60f, 1f, 1f),
            Color.hsv(120f, 1f, 1f),
            Color.hsv(180f, 1f, 1f),
            Color.hsv(240f, 1f, 1f),
            Color.hsv(300f, 1f, 1f),
            Color.hsv(360f, 1f, 1f),
        )
    }
    val thumbFill = remember(hue) { Color.hsv(hue, 1f, 1f) }
    val latestOnHueChange by rememberUpdatedState(onHueChange)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(34.dp)
            .clip(CircleShape)
            .border(1.dp, colorScheme.outlineVariant.copy(alpha = 0.5f), CircleShape)
            .pointerInput(Unit) {
                detectDragPositions { position ->
                    updateHueFromOffset(position, size, latestOnHueChange)
                }
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawRect(brush = Brush.horizontalGradient(spectrumColors))
            val margin = 3.dp.toPx()
            val radius = (size.height / 2f - margin).coerceAtLeast(1f)
            val minCx = radius + margin
            val maxCx = (size.width - radius - margin).coerceAtLeast(minCx)
            val cx = (hue / 360f * size.width).coerceIn(minCx, maxCx)
            val center = Offset(cx, size.height / 2f)
            drawCircle(color = Color.Black.copy(alpha = 0.25f), radius = radius + 2.dp.toPx(), center = center)
            drawCircle(color = thumbFill, radius = radius, center = center)
            drawCircle(color = Color.White, radius = radius, center = center, style = Stroke(width = 2.5.dp.toPx()))
        }
    }
}

private fun colorToHsv(color: Color): FloatArray {
    val r = color.red
    val g = color.green
    val b = color.blue
    val maxC = max(r, max(g, b))
    val minC = min(r, min(g, b))
    val delta = maxC - minC
    val h = when {
        delta == 0f -> 0f
        maxC == r -> 60f * (((g - b) / delta) % 6f)
        maxC == g -> 60f * (((b - r) / delta) + 2f)
        else -> 60f * (((r - g) / delta) + 4f)
    }.let { if (it < 0f) it + 360f else it }
    val s = if (maxC == 0f) 0f else delta / maxC
    return floatArrayOf(h.coerceIn(0f, 359.9f), s.coerceIn(0f, 1f), maxC.coerceIn(0f, 1f))
}

internal fun formatHexColor(argb: Long): String {
    val rgb = (argb and 0xFFFFFFL).toInt()
    val r = ((rgb shr 16) and 0xFF).toString(16).padStart(2, '0')
    val g = ((rgb shr 8) and 0xFF).toString(16).padStart(2, '0')
    val b = (rgb and 0xFF).toString(16).padStart(2, '0')
    return "#$r$g$b".uppercase()
}
