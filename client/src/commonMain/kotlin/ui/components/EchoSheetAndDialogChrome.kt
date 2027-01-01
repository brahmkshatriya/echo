package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.SheetState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.ui.BlockDesktopUnmountEffect
import dev.brahmkshatriya.echo.app.ui.shortcuts.mouseModalBackNavigation
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_close
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource

@Composable
fun rememberEchoSheetDismiss(
    sheetState: SheetState,
    onDismiss: () -> Unit,
): () -> Unit {
    val scope = rememberCoroutineScope()
    val latestOnDismiss by rememberUpdatedState(onDismiss)
    return remember(sheetState, scope) {
        {
            scope.launch {
                sheetState.hide()
                latestOnDismiss()
            }
        }
    }
}

@Composable
fun EchoSheetHeader(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    contentPadding: PaddingValues = PaddingValues(start = 24.dp, end = 16.dp, top = 16.dp, bottom = 8.dp),
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (trailingContent != null) 8.dp else 16.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        trailingContent?.invoke(this)
        IconButton(
            onClick = onDismiss,
            shapes = IconButtonDefaults.shapes(),
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_close),
                contentDescription = "Close",
            )
        }
    }
}

@Composable
fun EchoSelectableOptionRow(
    title: String,
    selected: Boolean,
    shape: Shape,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    subtitleMaxLines: Int = 2,
    minHeight: Dp = 58.dp,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
    leadingContent: (@Composable () -> Unit)? = null,
    trailingContent: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
) {
    val containerColor by animateColorAsState(
        targetValue = if (selected) {
            colorScheme.secondaryContainer
        } else {
            colorScheme.surfaceContainerHigh
        },
        animationSpec = motionScheme.fastEffectsSpec(),
        label = "EchoOptionBg",
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) {
            colorScheme.onSecondaryContainer
        } else {
            colorScheme.onSurface
        },
        animationSpec = motionScheme.fastEffectsSpec(),
        label = "EchoOptionFg",
    )
    val subtitleColor = if (selected) {
        colorScheme.onSecondaryContainer.copy(alpha = 0.8f)
    } else {
        colorScheme.onSurfaceVariant
    }

    Surface(
        selected = selected,
        onClick = onClick,
        enabled = enabled,
        shape = shape,
        color = containerColor,
        contentColor = contentColor,
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.45f),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = minHeight)
                .padding(contentPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RadioButton(
                selected = selected,
                onClick = null,
                enabled = enabled,
                colors = RadioButtonDefaults.colors(
                    selectedColor = colorScheme.onSecondaryContainer,
                    unselectedColor = colorScheme.onSurfaceVariant,
                ),
            )
            leadingContent?.invoke()
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = typography.bodySmall,
                        color = subtitleColor,
                        maxLines = subtitleMaxLines,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            trailingContent?.invoke()
        }
    }
}

@Composable
fun EchoAlertDialog(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    dismissEnabled: Boolean = true,
    scrollable: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    BlockDesktopUnmountEffect()
    BasicAlertDialog(
        onDismissRequest = { if (dismissEnabled) onDismiss() },
        modifier = modifier,
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = AlertDialogDefaults.containerColor,
            tonalElevation = AlertDialogDefaults.TonalElevation,
            modifier = Modifier
                .fillMaxWidth()
                .mouseModalBackNavigation(dismissEnabled = dismissEnabled),
        ) {
            EchoAlertDialogBody(
                title = title,
                dismissEnabled = dismissEnabled,
                scrollable = scrollable,
                onDismiss = onDismiss,
                content = content,
            )
        }
    }
}

@Composable
private fun EchoAlertDialogBody(
    title: String,
    dismissEnabled: Boolean,
    scrollable: Boolean,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scrollModifier = if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier
    Box(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(scrollModifier)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = title,
                style = typography.headlineSmall,
                color = AlertDialogDefaults.titleContentColor,
                modifier = Modifier.padding(top = 6.dp, end = 40.dp),
            )
            content()
        }
        IconButton(
            onClick = onDismiss,
            enabled = dismissEnabled,
            shapes = IconButtonDefaults.shapes(),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 12.dp, end = 12.dp),
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_close),
                contentDescription = "Close",
            )
        }
    }
}

@Composable
fun EchoCountBadge(
    count: Int,
    selected: Boolean,
    modifier: Modifier = Modifier,
    excluded: Boolean = false,
    selectedContentColor: Color = colorScheme.onSecondaryContainer,
    animateCorner: Boolean = true,
    fontWeight: FontWeight? = null,
) {
    val cornerPercent = if (animateCorner) {
        val animated by animateIntAsState(
            targetValue = if (selected) 50 else 30,
            animationSpec = motionScheme.fastSpatialSpec(),
            label = "Count badge corner",
        )
        animated.coerceIn(0, 50)
    } else {
        50
    }
    val bgColor = when {
        excluded -> colorScheme.error.copy(alpha = 0.2f)
        selected -> selectedContentColor.copy(alpha = 0.14f)
        else -> colorScheme.surfaceContainerHighest
    }
    val textColor = when {
        excluded -> colorScheme.onErrorContainer
        selected -> selectedContentColor
        else -> colorScheme.onSurfaceVariant
    }
    Box(
        modifier = modifier
            .heightIn(min = 20.dp)
            .widthIn(min = 20.dp)
            .clip(RoundedCornerShape(percent = cornerPercent))
            .background(bgColor)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = count.toString(),
            style = if (fontWeight != null) {
                typography.labelSmall.copy(fontWeight = fontWeight)
            } else {
                typography.labelSmall
            },
            color = textColor,
            maxLines = 1,
            softWrap = false,
        )
    }
}
