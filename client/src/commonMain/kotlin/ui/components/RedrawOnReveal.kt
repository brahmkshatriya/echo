package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.UnplacedAwareModifierNode
import androidx.compose.ui.node.invalidateDrawForSubtree
import androidx.compose.ui.platform.InspectorInfo

/** Refresh cached descendant layers when retained content is shown again. */
fun Modifier.redrawOnReveal(visible: Boolean): Modifier =
    then(RevealElement(visible))

private data class RevealElement(val visible: Boolean) : ModifierNodeElement<RevealNode>() {
    override fun create() = RevealNode(visible)

    override fun update(node: RevealNode) = node.update(visible)

    override fun InspectorInfo.inspectableProperties() {
        name = "redrawOnReveal"
        properties["visible"] = visible
    }
}

private class RevealNode(private var visible: Boolean) : Modifier.Node(),
    GlobalPositionAwareModifierNode, UnplacedAwareModifierNode {
    private var redrawAfterPlacement = true

    override fun onAttach() {
        redrawAfterPlacement = true
    }

    fun update(visible: Boolean) {
        val revealed = visible && !this.visible
        this.visible = visible
        if (revealed && isAttached) {
            redrawAfterPlacement = true
            // A retained page can become visible through layer properties alone.
            invalidateDrawForSubtree()
        }
    }

    override fun onUnplaced() {
        redrawAfterPlacement = true
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        if (visible && redrawAfterPlacement) {
            redrawAfterPlacement = false
            // Prefetch can record layers before their descendants are placed.
            invalidateDrawForSubtree()
        }
    }
}
