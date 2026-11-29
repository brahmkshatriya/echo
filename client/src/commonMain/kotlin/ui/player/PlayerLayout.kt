package dev.brahmkshatriya.echo.app.ui.player

import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.relocation.BringIntoViewModifierNode


private data object BlockBringIntoViewElement : ModifierNodeElement<BlockBringIntoViewNode>() {
    override fun create() = BlockBringIntoViewNode()

    override fun update(node: BlockBringIntoViewNode) = Unit

    override fun InspectorInfo.inspectableProperties() {
        name = "blockDescendantBringIntoView"
    }
}

private class BlockBringIntoViewNode : Modifier.Node(), BringIntoViewModifierNode {
    override suspend fun bringIntoView(
        childCoordinates: LayoutCoordinates,
        boundsProvider: () -> Rect?,
    ) = Unit
}

fun Modifier.blockDescendantBringIntoView(): Modifier = then(BlockBringIntoViewElement)

/** Keep scroll fades on the scroll clock and exclude invisible controls from hit testing. */
fun Modifier.playerScrollFade(opacity: () -> Float): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    layout(placeable.width, placeable.height) {
        val alpha = opacity().coerceIn(0f, 1f)
        if (alpha > 0f) placeable.placeRelativeWithLayer(0, 0) { this.alpha = alpha }
    }
}

internal fun Modifier.expandedListItemTransform(
    offset: State<Int>,
    opacity: State<Float>?,
): Modifier {
    val layer: GraphicsLayerScope.() -> Unit = { alpha = opacity?.value ?: 0f }
    return layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        layout(placeable.width, placeable.height) {
            placeable.placeRelativeWithLayer(0, offset.value, layerBlock = layer)
        }
    }
}
