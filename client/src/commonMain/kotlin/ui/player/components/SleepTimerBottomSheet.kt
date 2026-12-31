package dev.brahmkshatriya.echo.app.ui.player.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.ShapeDefaults
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.brahmkshatriya.echo.app.platform.currentLocalHour
import dev.brahmkshatriya.echo.app.platform.currentLocalMinute
import dev.brahmkshatriya.echo.app.platform.rememberScrollTickHaptic
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.playback.SleepTimerState
import dev.brahmkshatriya.echo.app.settings.LocalAppSettings
import dev.brahmkshatriya.echo.app.ui.components.EchoAlertDialog
import dev.brahmkshatriya.echo.app.ui.components.EchoModalBottomSheet
import dev.brahmkshatriya.echo.app.ui.components.LocalSnackbarHostState
import dev.brahmkshatriya.echo.app.ui.components.rememberEchoSheetDismiss
import dev.brahmkshatriya.echo.app.ui.feed.ItemMoreSheetCloseButton
import dev.brahmkshatriya.echo.app.ui.feed.SheetGroupOuterRadius
import dev.brahmkshatriya.echo.app.ui.feed.SheetHorizontalPadding
import dev.brahmkshatriya.echo.app.ui.theme.googleSansFont
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_keyboard_arrow_down
import echo.client.generated.resources.ic_timer
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import kotlin.math.abs
import kotlin.math.roundToInt

private const val RULER_MIN_MINUTES = 5
private const val RULER_MAX_MINUTES = 360
private const val RULER_STEP_MINUTES = 5
private const val RULER_MAJOR_INTERVAL_MINUTES = 15
private const val MINUTES_PER_DAY = 24 * 60
private const val MS_PER_MINUTE = 60_000L
private const val QUICK_EXTEND_MINUTES = 5

private val RulerTickSlotWidth = 22.dp
private val RulerHeight = 68.dp
private val HeaderVisualSize = 56.dp

private data class SleepTimerPreset(
    val minutes: Int,
    val label: String,
)

private val SleepTimerPresets = listOf(
    SleepTimerPreset(15, "15m"),
    SleepTimerPreset(30, "30m"),
    SleepTimerPreset(45, "45m"),
    SleepTimerPreset(60, "1h"),
    SleepTimerPreset(120, "2h"),
)

private val RulerMinuteSteps: List<Int> =
    (RULER_MIN_MINUTES..RULER_MAX_MINUTES step RULER_STEP_MINUTES).toList()

private val ScheduleClockIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "ScheduleClock",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            fill = SolidColor(Color.Black),
            pathFillType = PathFillType.NonZero,
        ) {
            // Outer clock ring (Material rounded schedule icon)
            moveTo(11.99f, 2f)
            curveTo(6.47f, 2f, 2f, 6.48f, 2f, 12f)
            reflectiveCurveTo(6.47f, 22f, 11.99f, 22f)
            curveTo(17.52f, 22f, 22f, 17.52f, 22f, 12f)
            reflectiveCurveTo(17.52f, 2f, 11.99f, 2f)
            close()
            moveTo(12f, 20f)
            curveTo(7.58f, 20f, 4f, 16.42f, 4f, 12f)
            reflectiveCurveTo(7.58f, 4f, 12f, 4f)
            reflectiveCurveTo(20f, 7.58f, 20f, 12f)
            reflectiveCurveTo(16.42f, 20f, 12f, 20f)
            close()
            // Clock hands
            moveTo(12.5f, 7f)
            horizontalLineTo(11f)
            verticalLineTo(12.41f)
            lineTo(15.25f, 14.95f)
            lineTo(16f, 13.72f)
            lineTo(12.5f, 11.65f)
            close()
        }
    }.build()
}

@Composable
internal fun SleepTimerBottomSheet(
    session: PlayerSession,
    onDismiss: () -> Unit,
) {
    val settingsStore = LocalAppSettings.current
    val snackbarHostState = LocalSnackbarHostState.current
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val dismissAnimated = rememberEchoSheetDismiss(sheetState, onDismiss)

    val initialMinutes = remember(settingsStore) {
        snapToRulerStep(settingsStore?.snapshot?.sleepTimerMinutes ?: 30)
    }
    var selectedMinutes by remember { mutableIntStateOf(initialMinutes) }
    var showTimePickerDialog by remember { mutableStateOf(false) }

    fun showConfirmation(message: String) {
        val host = snackbarHostState ?: return
        session.scope.launch {
            host.currentSnackbarData?.dismiss()
            host.showSnackbar(message)
        }
    }

    fun applyDuration(minutes: Int, persistPreference: Boolean) {
        val clampedMinutes = minutes.coerceIn(1, MINUTES_PER_DAY)
        if (persistPreference) {
            settingsStore?.update { it.copy(sleepTimerMinutes = clampedMinutes) }
        }
        val durationMs = clampedMinutes * MS_PER_MINUTE
        session.setSleepTimerDuration(durationMs)
        dismissAnimated()
        showConfirmation("Sleep timer set for ${formatSleepDuration(durationMs)}")
    }

    fun applyEndOfTrack() {
        session.setSleepTimerEndOfTrack()
        dismissAnimated()
        showConfirmation("Pausing at end of track")
    }

    fun cancelActiveTimer() {
        session.cancelSleepTimer()
        dismissAnimated()
        showConfirmation("Sleep timer cancelled")
    }

    fun extendCountdownByFiveMinutes() {
        val nextDurationMs = session.sleepTimerRemainingMs + QUICK_EXTEND_MINUTES * MS_PER_MINUTE
        session.setSleepTimerDuration(nextDurationMs)
        showConfirmation("Added $QUICK_EXTEND_MINUTES min to sleep timer")
    }

    EchoModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        SleepTimerSheetBody(
            session = session,
            selectedMinutes = selectedMinutes,
            onSelectedMinutesChange = { selectedMinutes = it },
            onOpenTimePicker = { showTimePickerDialog = true },
            onExtendFiveMinutes = ::extendCountdownByFiveMinutes,
            onCancelTimer = ::cancelActiveTimer,
            onPresetClick = { minutes -> applyDuration(minutes, persistPreference = true) },
            onEndOfTrackClick = ::applyEndOfTrack,
            onStartClick = { applyDuration(selectedMinutes, persistPreference = true) },
            onClose = dismissAnimated,
        )
    }

    if (showTimePickerDialog) {
        SleepTimerScheduleDialog(
            defaultOffsetMinutes = selectedMinutes,
            onDismiss = { showTimePickerDialog = false },
            onConfirmMinutes = { deltaMinutes ->
                showTimePickerDialog = false
                applyDuration(deltaMinutes, persistPreference = false)
            },
        )
    }
}

@Composable
private fun SleepTimerSheetBody(
    session: PlayerSession,
    selectedMinutes: Int,
    onSelectedMinutesChange: (Int) -> Unit,
    onOpenTimePicker: () -> Unit,
    onExtendFiveMinutes: () -> Unit,
    onCancelTimer: () -> Unit,
    onPresetClick: (Int) -> Unit,
    onEndOfTrackClick: () -> Unit,
    onStartClick: () -> Unit,
    onClose: () -> Unit,
) {
    val timerState = session.sleepTimer
    val remainingMs = session.sleepTimerRemainingMs
    val subtitle = rememberSleepTimerSubtitle(timerState, remainingMs)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SleepTimerSheetHeader(
            subtitle = subtitle,
            isActive = session.isSleepTimerActive,
            onScheduleClick = onOpenTimePicker,
            onClose = onClose,
        )

        AnimatedVisibility(
            visible = session.isSleepTimerActive,
            enter = fadeIn(motionScheme.fastEffectsSpec()) + expandVertically(),
            exit = fadeOut(motionScheme.fastEffectsSpec()) + shrinkVertically(),
        ) {
            ActiveSleepTimerStatusCard(
                timerState = timerState,
                remainingMs = remainingMs,
                onExtendFiveMinutes = onExtendFiveMinutes,
                onCancelTimer = onCancelTimer,
                modifier = Modifier.padding(horizontal = SheetHorizontalPadding),
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = formatSleepDuration(selectedMinutes * MS_PER_MINUTE),
                style = typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = colorScheme.primary,
                textAlign = TextAlign.Center,
            )
            Icon(
                painter = painterResource(Res.drawable.ic_keyboard_arrow_down),
                contentDescription = null,
                tint = colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            SleepTimerDurationRuler(
                selectedMinutes = selectedMinutes,
                onSelectedMinutesChange = onSelectedMinutesChange,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        SleepTimerPresetButtonGroup(
            selectedMinutes = selectedMinutes,
            onPresetClick = onPresetClick,
            modifier = Modifier.padding(horizontal = SheetHorizontalPadding),
        )

        SleepTimerActionButtonGroup(
            endOfTrackEnabled = session.hasQueue && session.currentEntryId >= 0,
            isActive = session.isSleepTimerActive,
            onEndOfTrackClick = onEndOfTrackClick,
            onStartClick = onStartClick,
            modifier = Modifier.padding(horizontal = SheetHorizontalPadding),
        )
    }
}

@Composable
private fun SleepTimerSheetHeader(
    subtitle: String,
    isActive: Boolean,
    onScheduleClick: () -> Unit,
    onClose: () -> Unit,
) {
    val titleStyle = rememberSleepTimerTitleStyle()
    val badgeContainer = if (isActive) colorScheme.primaryContainer else colorScheme.secondaryContainer
    val badgeContent = if (isActive) colorScheme.onPrimaryContainer else colorScheme.onSecondaryContainer

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = SheetHorizontalPadding,
                end = SheetHorizontalPadding - 4.dp,
                top = 16.dp,
                bottom = 4.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(HeaderVisualSize)
                .clip(MaterialShapes.Cookie6Sided.toShape())
                .background(badgeContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_timer),
                contentDescription = null,
                tint = badgeContent,
                modifier = Modifier.size(28.dp),
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = "Sleep timer",
                style = titleStyle,
                color = colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = subtitle,
                style = typography.bodyMedium,
                color = if (isActive) colorScheme.primary else colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        IconButton(
            onClick = onScheduleClick,
            shapes = IconButtonDefaults.shapes(),
            modifier = Modifier.size(40.dp),
        ) {
            Icon(
                imageVector = ScheduleClockIcon,
                contentDescription = "Sleep at specific time",
                tint = colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
        }

        ItemMoreSheetCloseButton(
            onClose = onClose,
            size = 40.dp,
            iconSize = 22.dp,
        )
    }
}

@Composable
private fun ActiveSleepTimerStatusCard(
    timerState: SleepTimerState,
    remainingMs: Long,
    onExtendFiveMinutes: () -> Unit,
    onCancelTimer: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val statusText = when (timerState) {
        is SleepTimerState.Countdown -> "${formatCountdownRemaining(remainingMs)} remaining"
        is SleepTimerState.EndOfTrack -> "Pausing at end of track"
        SleepTimerState.Off -> return
    }
    Surface(
        shape = RoundedCornerShape(SheetGroupOuterRadius),
        color = colorScheme.secondaryContainer,
        contentColor = colorScheme.onSecondaryContainer,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "Active timer",
                    style = typography.labelMedium,
                    color = colorScheme.onSecondaryContainer.copy(alpha = 0.78f),
                )
                Text(
                    text = statusText,
                    style = typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (timerState is SleepTimerState.Countdown) {
                Surface(
                    onClick = onExtendFiveMinutes,
                    shape = CircleShape,
                    color = colorScheme.onSecondaryContainer.copy(alpha = 0.14f),
                    contentColor = colorScheme.onSecondaryContainer,
                ) {
                    Text(
                        text = "+${QUICK_EXTEND_MINUTES}m",
                        style = typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
            TextButton(
                onClick = onCancelTimer,
                colors = ButtonDefaults.textButtonColors(
                    contentColor = colorScheme.onSecondaryContainer,
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Text("Cancel")
            }
        }
    }
}

@Composable
private fun SleepTimerDurationRuler(
    selectedMinutes: Int,
    onSelectedMinutesChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val initialIndex = remember { minuteToRulerIndex(selectedMinutes) }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialIndex)
    val snapFlingBehavior = rememberSnapFlingBehavior(lazyListState = listState)
    val scope = rememberCoroutineScope()
    val performTickHaptic = rememberScrollTickHaptic()

    val centeredIndex by remember(listState) {
        derivedStateOf {
            val layoutInfo = listState.layoutInfo
            val visibleItems = layoutInfo.visibleItemsInfo
            if (visibleItems.isEmpty()) return@derivedStateOf initialIndex
            val viewportCenter = (layoutInfo.viewportStartOffset + layoutInfo.viewportEndOffset) / 2
            var bestIndex = visibleItems.first().index
            var bestDistance = Int.MAX_VALUE
            for (item in visibleItems) {
                val itemCenter = item.offset + item.size / 2
                val distance = abs(itemCenter - viewportCenter)
                if (distance < bestDistance) {
                    bestDistance = distance
                    bestIndex = item.index
                }
            }
            bestIndex.coerceIn(0, RulerMinuteSteps.lastIndex)
        }
    }

    LaunchedEffect(listState) {
        var initialized = false
        snapshotFlow { centeredIndex }
            .distinctUntilChanged()
            .collect { index ->
                val minutes = RulerMinuteSteps[index]
                if (initialized) {
                    val isMajor = minutes == RULER_MIN_MINUTES || minutes % RULER_MAJOR_INTERVAL_MINUTES == 0
                    performTickHaptic(isMajor)
                } else {
                    initialized = true
                }
                onSelectedMinutesChange(minutes)
            }
    }

    BoxWithConstraints(
        modifier = modifier
            .height(RulerHeight)
            .rulerWheelStep(
                listState = listState,
                currentIndex = { centeredIndex },
                onStepTo = { target -> scope.launch { listState.animateScrollToItem(target) } },
            ),
        contentAlignment = Alignment.Center,
    ) {
        val sidePadding = ((maxWidth - RulerTickSlotWidth) / 2).coerceAtLeast(0.dp)
        LazyRow(
            state = listState,
            flingBehavior = snapFlingBehavior,
            contentPadding = PaddingValues(horizontal = sidePadding),
            verticalAlignment = Alignment.Top,
            modifier = Modifier
                .fillMaxWidth()
                .height(RulerHeight)
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithCache {
                    val edgeFade = Brush.horizontalGradient(
                        0f to Color.Transparent,
                        0.16f to Color.Black,
                        0.84f to Color.Black,
                        1f to Color.Transparent,
                    )
                    onDrawWithContent {
                        drawContent()
                        drawRect(brush = edgeFade, blendMode = BlendMode.DstIn)
                    }
                },
        ) {
            itemsIndexed(
                items = RulerMinuteSteps,
                key = { _, minutes -> minutes },
            ) { index, minutes ->
                RulerTickItem(
                    minutes = minutes,
                    isMajor = minutes == RULER_MIN_MINUTES || minutes % RULER_MAJOR_INTERVAL_MINUTES == 0,
                    isSelected = index == centeredIndex,
                    onClick = {
                        scope.launch { listState.animateScrollToItem(index) }
                    },
                )
            }
        }

        // Center needle aligned with the snapped tick mark.
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 4.dp)
                .width(3.dp)
                .height(34.dp)
                .clip(CircleShape)
                .background(colorScheme.primary),
        )
    }
}

@Composable
private fun RulerTickItem(
    minutes: Int,
    isMajor: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val tickHeight = if (isMajor) 28.dp else 16.dp
    val tickWidth = if (isMajor) 2.dp else 1.5.dp
    val tickColor = when {
        isSelected -> Color.Transparent
        isMajor -> colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
        else -> colorScheme.onSurfaceVariant.copy(alpha = 0.30f)
    }
    Column(
        modifier = Modifier
            .width(RulerTickSlotWidth)
            .height(RulerHeight)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(top = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .height(28.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .width(tickWidth)
                    .height(tickHeight)
                    .clip(CircleShape)
                    .background(tickColor),
            )
        }
        if (isMajor) {
            Text(
                text = minutes.toString(),
                style = typography.labelSmall.copy(
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    fontSize = 11.sp,
                ),
                color = if (isSelected) colorScheme.primary else colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

@Composable
private fun SleepTimerPresetButtonGroup(
    selectedMinutes: Int,
    onPresetClick: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SleepTimerPresets.forEachIndexed { index, preset ->
            val selected = preset.minutes == selectedMinutes
            val shapes = connectedButtonShapes(index, SleepTimerPresets.size)
            val colors = if (selected) {
                ButtonDefaults.buttonColors(
                    containerColor = colorScheme.tertiary,
                    contentColor = colorScheme.onTertiary,
                )
            } else {
                ButtonDefaults.filledTonalButtonColors(
                    containerColor = colorScheme.tertiaryContainer,
                    contentColor = colorScheme.onTertiaryContainer,
                )
            }
            Button(
                onClick = { onPresetClick(preset.minutes) },
                shapes = shapes,
                colors = colors,
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 10.dp),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 44.dp),
            ) {
                Text(
                    text = preset.label,
                    style = typography.labelLarge.copy(
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    ),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
private fun SleepTimerActionButtonGroup(
    endOfTrackEnabled: Boolean,
    isActive: Boolean,
    onEndOfTrackClick: () -> Unit,
    onStartClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilledTonalButton(
            onClick = onEndOfTrackClick,
            enabled = endOfTrackEnabled,
            shapes = connectedButtonShapes(index = 0, count = 2),
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 56.dp),
        ) {
            Text(
                text = "End of track",
                style = typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                maxLines = 1,
                softWrap = false,
            )
        }
        Button(
            onClick = onStartClick,
            shapes = connectedButtonShapes(index = 1, count = 2),
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 56.dp),
        ) {
            Text(
                text = if (isActive) "Update" else "Start",
                style = typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun connectedButtonShapes(index: Int, count: Int) = when {
    count <= 1 -> ButtonDefaults.shapes()
    index == 0 -> ButtonDefaults.shapes(
        shape = ButtonGroupDefaults.connectedLeadingButtonShape,
        pressedShape = ButtonGroupDefaults.connectedLeadingButtonPressShape,
    )
    index == count - 1 -> ButtonDefaults.shapes(
        shape = ButtonGroupDefaults.connectedTrailingButtonShape,
        pressedShape = ButtonGroupDefaults.connectedTrailingButtonPressShape,
    )
    else -> ButtonDefaults.shapes(
        shape = ShapeDefaults.Small,
        pressedShape = ButtonGroupDefaults.connectedMiddleButtonPressShape,
    )
}

@Composable
private fun SleepTimerScheduleDialog(
    defaultOffsetMinutes: Int,
    onDismiss: () -> Unit,
    onConfirmMinutes: (Int) -> Unit,
) {
    val nowMinutes = remember { currentLocalMinutesOfDay() }
    val initialTargetMinutes = remember(nowMinutes, defaultOffsetMinutes) {
        (nowMinutes + defaultOffsetMinutes) % MINUTES_PER_DAY
    }
    val timePickerState = rememberTimePickerState(
        initialHour = initialTargetMinutes / 60,
        initialMinute = initialTargetMinutes % 60,
    )
    val deltaMinutes by remember(timePickerState, nowMinutes) {
        derivedStateOf {
            computeMinutesUntilTarget(
                nowMinutes = nowMinutes,
                targetHour = timePickerState.hour,
                targetMinute = timePickerState.minute,
            )
        }
    }

    EchoAlertDialog(
        title = "Sleep at time",
        onDismiss = onDismiss,
        scrollable = true,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TimePicker(state = timePickerState)
            Text(
                text = "Pauses in ${formatSleepDuration(deltaMinutes * MS_PER_MINUTE)}",
                style = typography.bodyMedium,
                color = colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                TextButton(onClick = onDismiss) {
                    Text("Cancel")
                }
                Button(
                    onClick = {
                        val liveNow = currentLocalMinutesOfDay()
                        val liveDelta = computeMinutesUntilTarget(liveNow, timePickerState.hour, timePickerState.minute)
                        onConfirmMinutes(liveDelta)
                    },
                ) {
                    Text("Set timer")
                }
            }
        }
    }
}

private fun Modifier.rulerWheelStep(
    listState: LazyListState,
    currentIndex: () -> Int,
    onStepTo: (Int) -> Unit,
): Modifier = pointerInput(listState) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent()
            if (event.type != PointerEventType.Scroll) continue
            val scroll = event.changes.firstOrNull()?.scrollDelta ?: continue
            val axisDelta = if (abs(scroll.x) > abs(scroll.y)) scroll.x else scroll.y
            if (axisDelta == 0f) continue
            event.changes.forEach { it.consume() }
            val step = if (axisDelta > 0f) 1 else -1
            val current = currentIndex()
            val targetIndex = (current + step).coerceIn(0, RulerMinuteSteps.lastIndex)
            if (targetIndex != current) onStepTo(targetIndex)
        }
    }
}

@Composable
private fun rememberSleepTimerTitleStyle(): TextStyle {
    val titleFont = googleSansFont(
        weight = FontWeight.Bold,
        variationSettings = FontVariation.Settings(
            FontVariation.Setting("wght", 750f),
            FontVariation.Setting("ROND", 100f),
        ),
    )
    return typography.titleLarge.copy(
        fontFamily = remember(titleFont) { FontFamily(titleFont) },
        fontWeight = FontWeight.Bold,
        fontSize = 21.sp,
        lineHeight = 26.sp,
    )
}

private fun rememberSleepTimerSubtitle(
    timerState: SleepTimerState,
    remainingMs: Long,
): String = when (timerState) {
    SleepTimerState.Off -> "Pause playback automatically"
    is SleepTimerState.Countdown -> "Pausing in ${formatCountdownRemaining(remainingMs)}"
    is SleepTimerState.EndOfTrack -> "Pausing at end of track"
}

private fun snapToRulerStep(minutes: Int): Int {
    val clamped = minutes.coerceIn(RULER_MIN_MINUTES, RULER_MAX_MINUTES)
    val snapped = ((clamped.toFloat() / RULER_STEP_MINUTES).roundToInt() * RULER_STEP_MINUTES)
    return snapped.coerceIn(RULER_MIN_MINUTES, RULER_MAX_MINUTES)
}

private fun minuteToRulerIndex(minutes: Int): Int {
    val snapped = snapToRulerStep(minutes)
    return ((snapped - RULER_MIN_MINUTES) / RULER_STEP_MINUTES).coerceIn(0, RulerMinuteSteps.lastIndex)
}

private fun currentLocalMinutesOfDay(): Int {
    val hour = currentLocalHour().coerceIn(0, 23)
    val minute = currentLocalMinute().coerceIn(0, 59)
    return hour * 60 + minute
}

private fun computeMinutesUntilTarget(
    nowMinutes: Int,
    targetHour: Int,
    targetMinute: Int,
): Int {
    val targetMinutes = targetHour * 60 + targetMinute
    val delta = targetMinutes - nowMinutes
    return if (delta > 0) delta else MINUTES_PER_DAY + delta
}

internal fun formatSleepDuration(durationMs: Long): String {
    val totalMinutes = ((durationMs + MS_PER_MINUTE - 1L) / MS_PER_MINUTE).coerceAtLeast(1L)
    val hours = totalMinutes / 60L
    val minutes = totalMinutes % 60L
    val hourLabel = when (hours) {
        0L -> null
        1L -> "1 hour"
        else -> "$hours hours"
    }
    val minuteLabel = if (minutes > 0L) "$minutes min" else null
    return listOfNotNull(hourLabel, minuteLabel).joinToString(" ")
}

private fun formatCountdownRemaining(remainingMs: Long): String {
    val totalSeconds = ((remainingMs + 999L) / 1_000L).coerceAtLeast(1L)
    val hours = totalSeconds / 3_600L
    val minutes = (totalSeconds % 3_600L) / 60L
    val seconds = totalSeconds % 60L
    return when {
        hours > 0L && minutes > 0L -> "${hours}h ${minutes}m"
        hours > 0L -> "${hours}h ${seconds}s"
        minutes > 0L -> "${minutes}m ${seconds.toString().padStart(2, '0')}s"
        else -> "${seconds}s"
    }
}
