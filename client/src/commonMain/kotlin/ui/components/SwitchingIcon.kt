package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

/** Crossfade changing icons with the fast spatial motion used by the extension FAB. */
@Composable
fun SwitchingIcon(
    icon: DrawableResource,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    iconSize: Dp? = null,
    fill: Boolean = false,
) {
    val iconModifier = when {
        iconSize != null -> Modifier.size(iconSize)
        fill -> Modifier.fillMaxSize()
        else -> Modifier
    }
    var previous by remember { mutableStateOf(icon) }
    var transitionMounted by remember { mutableStateOf(false) }
    // Most icons never change during launch. Mount a crossfade only when there is a switch.
    if (!transitionMounted && previous == icon) {
        Box(modifier) {
            Icon(painterResource(icon), contentDescription, modifier = iconModifier, tint = tint)
        }
        return
    }
    Crossfade(
        targetState = previous,
        modifier = modifier,
        animationSpec = motionScheme.fastSpatialSpec(),
        label = "Icon switch",
    ) { current ->
        Icon(
            painter = painterResource(current),
            contentDescription = contentDescription,
            modifier = iconModifier,
            tint = tint,
        )
    }
    SideEffect {
        transitionMounted = true
        previous = icon
    }
}
