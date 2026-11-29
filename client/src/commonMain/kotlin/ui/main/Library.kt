package dev.brahmkshatriya.echo.app.ui.main

import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.MaterialTheme.shapes
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.ui.theme.LocalSongItemTheme
import dev.brahmkshatriya.echo.app.ui.theme.LocalSurfaceColor
import dev.brahmkshatriya.echo.app.ui.theme.SongItemTheme
import dev.brahmkshatriya.echo.app.ui.theme.LocalPlayerColorSource
import dev.brahmkshatriya.echo.app.ui.theme.LocalAmoledEnabled
import dev.brahmkshatriya.echo.app.ui.theme.PlayerColorSource
import dev.brahmkshatriya.echo.app.ui.player.LocalFftInterpolation
import dev.brahmkshatriya.echo.app.ui.player.LocalKineticShapesEnabled
import dev.brahmkshatriya.echo.app.ui.player.LocalMotionEffects

@Composable
fun Library() {
    val theme = LocalSongItemTheme.current
    val colorSource = LocalPlayerColorSource.current
    val amoled = LocalAmoledEnabled.current
    val fftInterpolation = LocalFftInterpolation.current
    val kineticShapes = LocalKineticShapesEnabled.current
    val motionEffects = LocalMotionEffects.current
    Column(
        modifier = Modifier.fillMaxSize()
            .safeDrawingPadding()
            .padding(8.dp)
            .background(LocalSurfaceColor.current, shapes.large)
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ButtonGroup(
            overflowIndicator = { ButtonGroupDefaults.OverflowIndicator(it) },
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            SongItemTheme.entries.forEach { mode ->
                toggleableItem(
                    checked = theme.value == mode,
                    label = mode.name,
                    onCheckedChange = { checked -> if (checked) theme.value = mode },
                )
            }
        }
        ButtonGroup(
            overflowIndicator = { ButtonGroupDefaults.OverflowIndicator(it) },
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            PlayerColorSource.entries.forEach { source ->
                toggleableItem(
                    checked = colorSource.value == source,
                    label = source.label,
                    onCheckedChange = { checked -> if (checked) colorSource.value = source },
                )
            }
        }
        ButtonGroup(
            overflowIndicator = { ButtonGroupDefaults.OverflowIndicator(it) },
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            listOf(false, true).forEach { enabled ->
                toggleableItem(
                    checked = amoled.value == enabled,
                    label = if (enabled) "Amoled On" else "Amoled Off",
                    onCheckedChange = { checked -> if (checked) amoled.value = enabled },
                )
            }
        }
        LibrarySwitch("Kinetic shapes", kineticShapes.value, { kineticShapes.value = it })
        LibrarySwitch("FFT interpolation", fftInterpolation.value, { fftInterpolation.value = it })
        if (motionEffects.supported) {
            LibrarySwitch(
                "Motion effects",
                motionEffects.enabled,
                motionEffects::setEnabled,
                motionEffects.canToggle
            )
        }
        motionEffects.explanation?.let { Text(it) }
    }
}

@Composable
private fun LibrarySwitch(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true
) {
    Row(
        Modifier.toggleable(
            value = checked,
            enabled = enabled,
            role = Role.Switch,
            onValueChange = onCheckedChange,
        ).padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(label)
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}
