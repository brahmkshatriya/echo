package dev.brahmkshatriya.echo.app.ui.player.song

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.onStart
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.ui.player.DesktopPlayerTab
import dev.brahmkshatriya.echo.app.ui.player.PlayerIconButton
import dev.brahmkshatriya.echo.app.ui.player.PlayerIconButtonGroup
import dev.brahmkshatriya.echo.app.ui.player.PlayerPresentationMode
import dev.brahmkshatriya.echo.app.ui.player.PlayerPresentationState
import dev.brahmkshatriya.echo.app.ui.player.PlayerQueueRowHorizontalPadding
import dev.brahmkshatriya.echo.app.ui.player.playerBottomBarControlSize
import dev.brahmkshatriya.echo.app.ui.player.playerBottomBarHeight
import dev.brahmkshatriya.echo.app.ui.theme.playerItemContentColor
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_edit
import echo.client.generated.resources.ic_info
import echo.client.generated.resources.ic_playlist_play
import echo.client.generated.resources.ic_playlist_remove
import org.jetbrains.compose.resources.painterResource
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds

internal class DesktopPlayerChromeState {
    var audioSettingsOpen by mutableStateOf(false)
    var revealed by mutableStateOf(true)
        private set
    var mouseInside by mutableStateOf(false)
        private set

    private val interactions = MutableSharedFlow<Unit>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    fun reveal() {
        revealed = true
        interactions.tryEmit(Unit)
    }

    suspend fun hideWhenIdle() {
        interactions.onStart { emit(Unit) }.collectLatest {
            revealed = true
            delay(5.seconds)
            revealed = false
        }
    }

    fun Modifier.observeInput(): Modifier = pointerInput(this@DesktopPlayerChromeState) {
        try {
            awaitPointerEventScope {
                var lastMousePosition: Offset? = null
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Final)
                    val mouse = event.changes.firstOrNull { it.type == PointerType.Mouse }
                    if (mouse != null) {
                        mouseInside = event.type != PointerEventType.Exit &&
                            mouse.position.x >= 0f && mouse.position.x < size.width &&
                            mouse.position.y >= 0f && mouse.position.y < size.height
                    }
                    val mouseActivity = mouse != null && mouseInside && (
                        event.type == PointerEventType.Scroll ||
                            mouse.position != lastMousePosition
                        )
                    if (mouse != null) lastMousePosition = mouse.position.takeIf { mouseInside }
                    // At rest, hover moves can report equal current and previous positions.
                    // Remember the last event so layout-only updates don't reset the timeout.
                    if (mouseActivity || event.changes.any { it.changedToUpIgnoreConsumed() })
                        reveal()
                }
            }
        } finally {
            mouseInside = false
        }
    }
}

internal data class DesktopPlayerChrome(
    val state: DesktopPlayerChromeState,
    val visible: Boolean,
    val hideProgress: State<Float>,
)

internal val LocalDesktopPlayerChrome = compositionLocalOf<DesktopPlayerChrome?> { null }

@Composable
internal fun rememberDesktopPlayerChrome(hideWhenIdle: Boolean): DesktopPlayerChrome {
    val chrome = remember { DesktopPlayerChromeState() }
    val canHide = hideWhenIdle && !chrome.audioSettingsOpen
    LaunchedEffect(canHide) {
        chrome.reveal()
        if (canHide) chrome.hideWhenIdle()
    }
    val visible = !canHide || chrome.revealed
    val hideProgress = animateFloatAsState(
        targetValue = if (visible) 0f else 1f,
        animationSpec = motionScheme.defaultSpatialSpec(),
        label = "Desktop player chrome",
    )
    return DesktopPlayerChrome(chrome, visible, hideProgress)
}

@Composable
internal fun DesktopChromeVisibility(
    visible: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val effects = motionScheme.fastEffectsSpec<Float>()
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(effects),
        exit = fadeOut(effects),
    ) { content() }
}

@Composable
internal fun DesktopSongPlayer(
    chromeVisible: Boolean,
    modifier: Modifier = Modifier,
    hero: @Composable () -> Unit,
    panel: @Composable () -> Unit,
    bottomBar: @Composable () -> Unit,
) {
    Layout(modifier = modifier, content = {
        Box(Modifier.clipToBounds()) { hero() }
        Column(Modifier.clipToBounds()) {
            Box(Modifier.fillMaxSize().weight(1f)) { panel() }
            Box(Modifier.height(playerBottomBarHeight)) {
                DesktopChromeVisibility(chromeVisible, content = bottomBar)
            }
        }
    }) { children, constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val coverInset = DesktopChromeGutter.roundToPx()
        val playerMaxWidth = minOf(
            (width * 0.46f).roundToInt(),
            maxDesktopSongCoverSize.dp.roundToPx() + coverInset * 2,
        )
        val player = children[0].measure(
            Constraints(maxWidth = playerMaxWidth, minHeight = height, maxHeight = height),
        )
        // The artwork and the right panel surfaces both have their own horizontal insets.
        val visualGap = 64.dp.roundToPx()
        val sideStart = (player.width - coverInset + visualGap -
            PlayerQueueRowHorizontalPadding.roundToPx()).coerceIn(0, width)
        val side = children[1].measure(Constraints.fixed(width - sideStart, height))
        layout(width, height) {
            side.place(sideStart, 0)
            player.place(0, 0)
        }
    }
}

@Composable
internal fun DesktopQueueHeader(
    presentation: PlayerPresentationState,
    session: PlayerSession,
    summary: String,
    interactive: Boolean,
) {
    val actionsEnabled = interactive && session.queues.isNotEmpty()
    val actionSize = 48.dp
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        QueueHeaderText(
            title = "Queues (${session.queues.size})",
            summary = summary,
            modifier = Modifier.weight(1f),
            horizontalAlignment = Alignment.Start,
        )
        val editing = presentation.desktopQueueEditing
        IconToggleButton(
            checked = editing,
            onCheckedChange = { presentation.desktopQueueEditing = it },
            enabled = actionsEnabled,
            modifier = Modifier.size(actionSize),
        ) {
            Icon(
                painterResource(Res.drawable.ic_edit),
                contentDescription = "Edit queue",
                tint = if (editing) colorScheme.primary else playerItemContentColor,
            )
        }
        IconButton(
            enabled = actionsEnabled,
            onClick = {
                presentation.desktopQueueEditing = false
                session.clearQueue()
            },
            modifier = Modifier.size(actionSize),
        ) {
            Icon(painterResource(Res.drawable.ic_playlist_remove), "Clear all queues")
        }
    }
}

@Composable
internal fun DesktopPlayerBottomBar(
    presentation: PlayerPresentationState,
    interactive: Boolean,
    ticker: @Composable () -> Unit,
    onTickerClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val showKineticShapes = presentation.mode == PlayerPresentationMode.Kinetic
    PlayerIconButtonGroup(
        buttons = listOf(
            DesktopPlayerTab.Info to Res.drawable.ic_info,
            DesktopPlayerTab.Queue to Res.drawable.ic_playlist_play,
        ).map { (tab, icon) ->
            PlayerIconButton(
                label = tab.name,
                icon = icon,
                onClick = {
                    if (showKineticShapes) presentation.showCover()
                    presentation.desktopTab = tab
                },
                selected = !showKineticShapes && presentation.desktopTab == tab,
            )
        },
        interactive = interactive,
        modifier = modifier.height(playerBottomBarHeight)
            .padding(horizontal = PlayerQueueRowHorizontalPadding, vertical = 8.dp)
            .selectableGroup(),
        middleItem = {
            customItem(
                {
                    Box(Modifier.weight(1f).height(playerBottomBarControlSize)) { ticker() }
                },
                { menu ->
                    DropdownMenuItem(
                        text = { Text("Lyrics") },
                        enabled = interactive,
                        onClick = {
                            menu.dismiss()
                            onTickerClick()
                        },
                    )
                },
            )
        },
    )
}
