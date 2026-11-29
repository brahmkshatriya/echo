package dev.brahmkshatriya.echo.app.ui.player.components

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import dev.brahmkshatriya.echo.app.ui.components.TransparentIconButton
import dev.brahmkshatriya.echo.app.ui.components.animatedPolygonIconShape
import dev.brahmkshatriya.echo.app.ui.theme.playerItemContentColor
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_playlist_play
import org.jetbrains.compose.resources.painterResource

@Composable
fun QueueButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    checked: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    TransparentIconButton(
        checked = checked,
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        shape = animatedPolygonIconShape(
            shape = MaterialShapes.Circle,
            pressedShape = MaterialShapes.Square,
            checkedShape = MaterialShapes.Circle,
            checked = checked,
            interactionSource = interaction,
        ),
        interactionSource = interaction,
        contentColor = playerItemContentColor,
        pressedContainerColor = if (checked) colorScheme.tertiary else colorScheme.secondary,
        pressedContentColor = if (checked) colorScheme.onTertiary else colorScheme.onSecondary,
    ) {
        Icon(
            painterResource(Res.drawable.ic_playlist_play),
            contentDescription = if (checked) "Hide queue" else "Show queue"
        )
    }
}
