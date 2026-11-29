package dev.brahmkshatriya.echo.app.ui.errors

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.platform.setPlainText
import dev.brahmkshatriya.echo.app.playback.PlaybackError
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.ui.components.BetterSheet
import dev.brahmkshatriya.echo.app.ui.components.materialGroup
import dev.brahmkshatriya.echo.app.ui.theme.LocalSurfaceColor
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_back
import echo.client.generated.resources.ic_content_copy
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource

@Stable
class PlayerSnackbarAnchors {
    val tickerBounds = mutableStateMapOf<Int, Rect>()

    fun clear() = tickerBounds.clear()
}

val LocalPlayerSnackbarAnchors =
    staticCompositionLocalOf<PlayerSnackbarAnchors> {
        error("PlayerBottomSheet must provide snackbar anchors")
    }

@Composable
fun Modifier.playerTickerAnchor(entryId: Int): Modifier {
    val anchors = LocalPlayerSnackbarAnchors.current
    DisposableEffect(anchors, entryId) { onDispose { anchors.tickerBounds.remove(entryId) } }
    return onGloballyPositioned { anchors.tickerBounds[entryId] = it.boundsInRoot() }
}

/** One host above the sheet and all overlays; geometry is read only during placement. */
@Composable
fun PlaybackErrors(
    session: PlayerSession,
    sheet: BetterSheet,
    anchors: PlayerSnackbarAnchors,
    startPadding: androidx.compose.ui.unit.Dp,
    endPadding: androidx.compose.ui.unit.Dp,
    bottomPadding: androidx.compose.ui.unit.Dp,
    onViewError: (PlaybackError) -> Unit,
) {
    val viewError by rememberUpdatedState(onViewError)
    LaunchedEffect(session, sheet.snackBarHostState) {
        snapshotFlow { session.pendingErrors.firstOrNull() }
            .filterNotNull()
            .collectLatest { error ->
                val result =
                    sheet.snackBarHostState.showSnackbar(
                        message = error.title.replace('\n', ' '),
                        actionLabel = "View",
                        withDismissAction = true,
                        duration = SnackbarDuration.Long,
                    )
                session.dismissError(error.id)
                if (result == SnackbarResult.ActionPerformed) viewError(error)
            }
    }
    val safePadding = WindowInsets.safeDrawing.asPaddingValues()
    val safeBottom = safePadding.calculateBottomPadding()
    val safeTop = safePadding.calculateTopPadding()
    Layout(
        content = { SnackbarHost(sheet.snackBarHostState) { data -> PlaybackErrorSnackbar(data) } },
        modifier = Modifier.fillMaxSize(),
    ) { measurables, constraints ->
        val gap = 8.dp.roundToPx()
        val start = startPadding.roundToPx() + gap
        val end = endPadding.roundToPx() + gap
        val child =
            measurables
                .single()
                .measure(
                    constraints.copy(
                        minWidth = 0,
                        minHeight = 0,
                        maxWidth = (constraints.maxWidth - start - end).coerceAtLeast(0),
                    )
                )
        val baseBottom =
            constraints.maxHeight - safeBottom.roundToPx() - bottomPadding.roundToPx() - gap
        val fallbackExpandedBottom =
            constraints.maxHeight - safeBottom.roundToPx() - 64.dp.roundToPx() - gap
        layout(constraints.maxWidth, constraints.maxHeight) {
            if (child.height == 0) {
                child.placeRelative(start, baseBottom)
                return@layout
            }
            val progress = sheet.progressState.value
            val tickerTop = anchors.tickerBounds[session.currentEntryId]?.top
            val expandedBottom =
                tickerTop
                    ?.takeIf {
                        it >= child.height + safeTop.roundToPx() + gap &&
                                it <= constraints.maxHeight
                    }
                    ?.minus(gap)
                    ?.roundToInt() ?: fallbackExpandedBottom
            val collapsedBottom =
                if (session.hasQueue) minOf(baseBottom, sheet.offsetState.value.roundToInt() - gap)
                else baseBottom
            val expansion = ((progress - 0.5f) * 2f).coerceIn(0f, 1f)
            val bottom =
                if (progress <= 0f) collapsedBottom
                else (collapsedBottom + (expandedBottom - collapsedBottom) * expansion).roundToInt()
            val y = (bottom - child.height).coerceAtLeast(safeTop.roundToPx() + gap)
            child.placeRelative(start, y)
        }
    }
}

@Composable
private fun PlaybackErrorSnackbar(data: SnackbarData) {
    val appColors = MaterialTheme.colorScheme
    val fallbackColors = remember { darkColorScheme() }
    val colors = if (appColors.surface.luminance() < 0.5f) appColors else fallbackColors
    MaterialTheme(colorScheme = colors) {
        Snackbar(
            shape = MaterialTheme.shapes.large,
            containerColor = colors.surfaceContainerHigh,
            contentColor = colors.onSurface,
            actionOnNewLine = true,
            action = {
                Row(
                    modifier = Modifier.padding(bottom = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (data.visuals.withDismissAction)
                        TextButton(
                            onClick = data::dismiss,
                            colors =
                                ButtonDefaults.textButtonColors(
                                    contentColor = colors.onSurfaceVariant
                                ),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        ) {
                            Text("Dismiss")
                        }
                    data.visuals.actionLabel?.let { label ->
                        FilledTonalButton(
                            onClick = data::performAction,
                            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                        ) {
                            Text(label)
                        }
                    }
                }
            },
        ) {
            Text(data.visuals.message, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun ErrorDetailsPage(title: String, details: String, onBack: () -> Unit) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize().safeDrawingPadding(),
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0.dp),
            topBar = {
                TopAppBar(
                    title = { Text("Playback error") },
                    expandedHeight = 56.dp,
                    windowInsets = WindowInsets(0.dp),
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                    navigationIcon = {
                        IconButton(onClick = onBack, shapes = IconButtonDefaults.shapes()) {
                            Icon(
                                painterResource(Res.drawable.ic_back),
                                contentDescription = "Back",
                            )
                        }
                    },
                )
            },
            floatingActionButton = {
                FloatingActionButton(
                    onClick = { scope.launch { clipboard.setPlainText(details) } },
                ) {
                    Icon(
                        painterResource(Res.drawable.ic_content_copy),
                        contentDescription = "Copy error details",
                    )
                }
            },
        ) { padding ->
            val listState = rememberLazyListState()
            val cardColors = CardDefaults.cardColors(containerColor = LocalSurfaceColor.current)
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding)
                    .padding(bottom = 8.dp),
                contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 8.dp),
            ) {
                item(key = "error-title") {
                    SelectionContainer {
                        Text(
                            title,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                                .semantics { heading() },
                            style = MaterialTheme.typography.titleLarge,
                        )
                    }
                }
                materialGroup(listState) {
                    card(key = "error-details", contentType = "error-details", colors = cardColors) {
                        SelectionContainer {
                            Text(
                                details,
                                modifier = Modifier.fillMaxWidth().padding(16.dp),
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                    }
                }
                item(key = "copy-button-spacing") {
                    Spacer(Modifier.height(80.dp))
                }
            }
        }
    }
}
