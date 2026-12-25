package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_chevron_right
import org.jetbrains.compose.resources.painterResource
import kotlin.math.roundToInt

private const val DISABLED_SETTING_ALPHA = 0.55f

fun formatMultiSelectionPreview(
    selectedLabels: List<String>,
    emptyLabel: String = "None selected",
): String = when {
    selectedLabels.isEmpty() -> emptyLabel
    selectedLabels.size <= 3 -> selectedLabels.joinToString(", ")
    else -> "${selectedLabels.take(2).joinToString(", ")} +${selectedLabels.size - 2} more"
}

@Composable
fun EchoSettingRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    value: String? = null,
    valueColor: Color = colorScheme.primary,
    valueMaxLines: Int = 1,
    summary: String? = null,
    summaryMaxLines: Int = 2,
    enabled: Boolean = true,
    clickEnabled: Boolean = enabled,
    leadingContent: (@Composable () -> Unit)? = null,
    trailingContent: @Composable () -> Unit = {
        Icon(
            painter = painterResource(Res.drawable.ic_chevron_right),
            contentDescription = null,
            tint = colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    },
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else DISABLED_SETTING_ALPHA)
            .clickable(enabled = clickEnabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        leadingContent?.invoke()
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = typography.titleSmall,
                fontWeight = FontWeight.Medium,
                color = colorScheme.onSurface,
            )
            if (value != null) {
                Text(
                    text = value,
                    style = typography.bodySmall,
                    color = valueColor,
                    maxLines = valueMaxLines,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!summary.isNullOrBlank()) {
                Text(
                    text = summary,
                    style = typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = summaryMaxLines,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        trailingContent()
    }
}

@Composable
fun EchoSwitchSettingRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    summaryColor: Color = colorScheme.onSurfaceVariant,
    enabled: Boolean = true,
    switchColors: SwitchColors = SwitchDefaults.colors(),
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else DISABLED_SETTING_ALPHA)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = typography.titleSmall,
                fontWeight = FontWeight.Medium,
                color = colorScheme.onSurface,
            )
            if (!summary.isNullOrBlank()) {
                Text(
                    text = summary,
                    style = typography.bodySmall,
                    color = summaryColor,
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
            colors = switchColors,
        )
    }
}

@Composable
fun EchoSliderSettingRow(
    title: String,
    summary: String?,
    value: Int,
    min: Int,
    max: Int,
    onValueCommit: (Int) -> Unit,
    modifier: Modifier = Modifier,
    step: Int = 1,
    enabled: Boolean = true,
    stateKey: Any? = null,
    valueLabel: (Int) -> String = Int::toString,
    valueBadge: (@Composable (String) -> Unit)? = null,
) {
    val safeStep = step.coerceAtLeast(1)
    val safeMax = max.coerceAtLeast(min)
    val span = safeMax - min
    val stepIntervals = if (span == 0) 0 else ((span / safeStep) - 1).coerceAtLeast(0)
    val range = min.toFloat()..safeMax.toFloat()
    val sliderState = remember(stateKey, min, safeMax, stepIntervals) {
        SliderState(
            value = value.toFloat().coerceIn(range),
            steps = stepIntervals,
            trackRange = range,
        )
    }
    LaunchedEffect(value, min, safeMax) {
        val target = value.toFloat().coerceIn(range)
        if (sliderState.value != target) {
            sliderState.value = target
        }
    }
    val snapped = snapSliderInt(sliderState.value, min, safeMax, safeStep)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else DISABLED_SETTING_ALPHA)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        EchoSliderHeader(
            title = title,
            summary = summary,
            label = valueLabel(snapped),
            valueBadge = valueBadge,
        )
        Slider(
            state = sliderState,
            onValueChange = { sliderState.value = it },
            onValueChangeFinished = {
                val committed = snapSliderInt(sliderState.value, min, safeMax, safeStep)
                if (committed != value) onValueCommit(committed)
            },
            enabled = enabled && safeMax > min,
        )
    }
}

@Composable
private fun EchoSliderHeader(
    title: String,
    summary: String?,
    label: String,
    valueBadge: (@Composable (String) -> Unit)?,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = typography.titleSmall,
                fontWeight = FontWeight.Medium,
                color = colorScheme.onSurface,
            )
            if (!summary.isNullOrBlank()) {
                Text(
                    text = summary,
                    style = typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                )
            }
        }
        if (valueBadge != null) {
            valueBadge(label)
        } else {
            Surface(
                shape = CircleShape,
                color = colorScheme.secondaryContainer,
                contentColor = colorScheme.onSecondaryContainer,
            ) {
                Text(
                    text = label,
                    style = typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
    }
}

private fun snapSliderInt(rawValue: Float, min: Int, max: Int, safeStep: Int): Int {
    val safeMax = max.coerceAtLeast(min)
    return (min + ((rawValue - min) / safeStep).roundToInt() * safeStep).coerceIn(min, safeMax)
}
