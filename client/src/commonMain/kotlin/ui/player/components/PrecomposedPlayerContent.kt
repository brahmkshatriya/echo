package dev.brahmkshatriya.echo.app.ui.player.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SheetValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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

private const val EXPANDED_PLAYER_SLOT = "expanded-player"

private class PrecomposedHandleHolder {
    var handle: SubcomposeLayoutState.PrecomposedSlotHandle? = null

    fun dispose() {
        handle?.dispose()
        handle = null
    }
}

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
    val handleHolder = remember(layoutState) { PrecomposedHandleHolder() }
    var expandedMounted by remember { mutableStateOf(expansionRequested) }
    val currentExpandedContent = rememberUpdatedState(expandedContent)
    val retainedExpandedContent: @Composable () -> Unit = remember {
        { currentExpandedContent.value() }
    }

    DisposableEffect(layoutState, handleHolder) {
        onDispose { handleHolder.dispose() }
    }

    Box(Modifier.fillMaxSize()) {
        if (!expandedMounted) compactContent()
        SubcomposeLayout(layoutState, Modifier.fillMaxSize()) { constraints ->
            val children =
                if (expandedMounted) subcompose(EXPANDED_PLAYER_SLOT, retainedExpandedContent)
                else emptyList()
            val placeables = children.map { it.measure(constraints) }
            layout(constraints.maxWidth, constraints.maxHeight) {
                placeables.forEach { it.placeRelative(0, 0) }
            }
        }
    }

    LaunchedEffect(layoutState, expansionRequested, viewport) {
        if (expansionRequested) {
            handleHolder.handle = null
            expandedMounted = true
            return@LaunchedEffect
        }
        if (expandedMounted) return@LaunchedEffect
        if (viewport.width <= 0 || viewport.height <= 0) {
            handleHolder.dispose()
            return@LaunchedEffect
        }
        // Allow initial launch layout to settle, then premeasure once on idle.
        withFrameNanos {}
        handleHolder.dispose()
        val pending = layoutState.precompose(EXPANDED_PLAYER_SLOT, retainedExpandedContent)
        handleHolder.handle = pending
        val constraints = Constraints.fixed(viewport.width, viewport.height)
        repeat(pending.placeablesCount) { index ->
            pending.premeasure(index, constraints)
        }
    }
}
