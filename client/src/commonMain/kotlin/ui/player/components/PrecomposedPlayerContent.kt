package dev.brahmkshatriya.echo.app.ui.player.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SheetValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.SubcomposeLayoutState
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import dev.brahmkshatriya.echo.app.ui.player.LocalPlayerSheet

private const val ExpandedPlayerSlot = "expanded-player"

/** Prepare the hidden player content on idle after the first frame. */
@Composable
fun PrecomposedPlayerContent(
    viewport: IntSize,
    compactContent: @Composable () -> Unit,
    expandedContent: @Composable () -> Unit,
) {
    val sheet = LocalPlayerSheet.current
    val expansionRequested by remember(sheet) {
        derivedStateOf {
            sheet == null ||
                    sheet.sheetState.targetValue == SheetValue.Expanded ||
                    sheet.progressState.value > 0f
        }
    }
    val layoutState = remember { SubcomposeLayoutState() }
    var expandedMounted by remember { mutableStateOf(expansionRequested) }
    val currentExpandedContent = rememberUpdatedState(expandedContent)
    val retainedExpandedContent: @Composable () -> Unit = remember {
        { currentExpandedContent.value() }
    }

    Box(Modifier.fillMaxSize()) {
        if (!expandedMounted) compactContent()
        SubcomposeLayout(layoutState, Modifier.fillMaxSize()) { constraints ->
            val children =
                if (expandedMounted) subcompose(ExpandedPlayerSlot, retainedExpandedContent)
                else emptyList()
            val placeables = children.map { it.measure(constraints) }
            layout(constraints.maxWidth, constraints.maxHeight) {
                placeables.forEach { it.placeRelative(0, 0) }
            }
        }
    }

    LaunchedEffect(layoutState, expansionRequested, viewport) {
        if (expansionRequested) {
            expandedMounted = true
            return@LaunchedEffect
        }
        if (expandedMounted) return@LaunchedEffect
        // Allow initial launch layout to settle, then premeasure once on idle
        withFrameNanos {}
        val pending = layoutState.precompose(ExpandedPlayerSlot, retainedExpandedContent)
        try {
            val constraints = Constraints.fixed(viewport.width, viewport.height)
            repeat(pending.placeablesCount) { index ->
                pending.premeasure(index, constraints)
            }
        } finally {
            // Keep slot precomposed until subcompose mounts it or composition disposes
        }
    }
}
