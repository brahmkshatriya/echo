package dev.brahmkshatriya.echo.app.ui.player.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

internal val EndTimestampHorizontalPadding = 8.dp

@Composable
internal fun PlayerEndTimestamp(
    text: String,
    style: TextStyle,
    showLiveIndicator: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    centerLabel: Boolean = false,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (showLiveIndicator) LiveIndicator()
        Text(
            text = text,
            style = style.copy(fontFeatureSettings = "tnum"),
            maxLines = 1,
            softWrap = false,
            textAlign = TextAlign.Center,
            modifier = modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(interactionSource = interactionSource, onClick = onClick)
                .padding(
                    start = if (showLiveIndicator && !centerLabel) 0.dp else EndTimestampHorizontalPadding,
                    end = EndTimestampHorizontalPadding,
                    top = 4.dp,
                    bottom = 4.dp
                ),
        )
    }
}

@Composable
private fun LiveIndicator() {
    val tooltip = rememberTooltipState()
    val scope = rememberCoroutineScope()
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = {
            PlainTooltip {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LiveDot()
                    Text("Live")
                }
            }
        },
        state = tooltip,
        focusable = true,
        enableUserInput = false,
    ) {
        Box(
            modifier = Modifier.size(24.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button) { scope.launch { tooltip.show() } }
                .semantics { contentDescription = "Live" },
            contentAlignment = Alignment.Center,
        ) {
            LiveDot()
        }
    }
}

@Composable
private fun LiveDot() {
    Box(Modifier.size(4.dp).background(Color(0xFFF44336), CircleShape))
}
