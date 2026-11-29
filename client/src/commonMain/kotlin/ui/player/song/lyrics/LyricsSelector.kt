package dev.brahmkshatriya.echo.app.ui.player.song.lyrics

import dev.brahmkshatriya.echo.app.ui.theme.playerItemContentColor
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import dev.brahmkshatriya.echo.app.playback.PlayerTimelineState
import dev.brahmkshatriya.echo.app.ui.components.BetterImage
import dev.brahmkshatriya.echo.app.ui.components.TransparentIconButton
import dev.brahmkshatriya.echo.app.ui.components.animatedButtonShape
import dev.brahmkshatriya.echo.app.ui.components.ScaledTopAppBar
import dev.brahmkshatriya.echo.app.ui.components.animatedPolygonIconShape
import dev.brahmkshatriya.echo.app.ui.components.materialGroup
import dev.brahmkshatriya.echo.app.ui.player.playerBottomBarControlSize
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_back
import echo.client.generated.resources.ic_check_circle
import echo.client.generated.resources.ic_chevron_backward
import echo.client.generated.resources.ic_close_small
import echo.client.generated.resources.ic_playlist_remove
import echo.client.generated.resources.ic_search_outline
import org.jetbrains.compose.resources.painterResource

object LyricsSelectorPlayerInfo : NavigationEventInfo()

object LyricsSelectorPageInfo : NavigationEventInfo()

val LyricsPosition.textAlign: TextAlign
    get() =
        when (this) {
            LyricsPosition.Start -> TextAlign.Start
            LyricsPosition.End -> TextAlign.End
        }

@Composable
fun LyricsSelectionPillContent(
    modifier: Modifier = Modifier,
    selectedLyrics: LyricsSelectionItem?,
    chromeCollapsed: Boolean = false,
) {
    Column(
        modifier = modifier.fillMaxSize().padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (selectedLyrics != null) {
            Crossfade(
                targetState = if (chromeCollapsed) "Lyrics By" else "Selected Lyrics",
                modifier = Modifier.fillMaxWidth(),
                animationSpec = motionScheme.fastEffectsSpec(),
                label = "Lyrics pill label",
            ) { label ->
                Text(
                    text = label,
                    modifier = Modifier.fillMaxWidth(),
                    style = typography.labelSmall,
                    color = playerItemContentColor.copy(0.66f),
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = selectedLyrics.extension,
                style = typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        } else Text(text = "Choose Lyrics", style = typography.labelLarge)
    }
}

@Composable
fun LyricsSelectionPage(
    selectedLyrics: LyricsSelectionItem?,
    items: List<LyricsSelectionItem>,
    timelineState: PlayerTimelineState,
    isPlaying: Boolean,
    topPadding: Dp,
    interactive: Boolean = true,
    onSelect: (LyricsSelectionItem) -> Unit,
    onClearSelection: () -> Unit,
    onBack: () -> Unit,
) {
    val queryState = rememberTextFieldState()
    var appliedQuery by remember { mutableStateOf("") }
    val filteredItems =
        remember(items, appliedQuery) {
            val needle = appliedQuery.trim()
            if (needle.isEmpty()) items
            else
                items.filter { item ->
                    item.title.contains(needle, ignoreCase = true) ||
                            item.subtitle.contains(needle, ignoreCase = true) ||
                            item.extension.contains(needle, ignoreCase = true)
                }
        }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val resultsListState = rememberLazyListState()

    Box(modifier = Modifier.fillMaxSize().imePadding().navigationBarsPadding()) {
        Scaffold(
            modifier = Modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection),
            containerColor = Color.Transparent,
            contentColor = colorScheme.onSurface,
            contentWindowInsets = WindowInsets(0.dp),
            topBar = {
                Column {
                    ScaledTopAppBar(
                        modifier = Modifier.padding(top = topPadding),
                        title = selectedLyrics?.title ?: "No lyrics selected",
                        subtitle = selectedLyrics?.subtitle ?: "Choose a lyrics source",
                        actions = {
                            IconButton(
                                onClick = onClearSelection,
                                enabled = interactive && selectedLyrics != null,
                            ) {
                                Icon(
                                    painter = painterResource(Res.drawable.ic_playlist_remove),
                                    contentDescription = "Deselect lyrics",
                                )
                            }
                        },
                        windowInsets = WindowInsets(0.dp),
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = Color.Transparent,
                            scrolledContainerColor = Color.Transparent,
                        ),
                        scrollBehavior = scrollBehavior,
                    )
                    Box(
                        Modifier.fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .height(playerBottomBarControlSize)
                            .clip(RoundedCornerShape(playerBottomBarControlSize / 2f))
                            .background(playerItemContentColor.copy(0.1f))
                    ) {
                        if (selectedLyrics != null) LyricsTicker(
                            lyrics = selectedLyrics.lyrics,
                            timingIndex = selectedLyrics.timingIndex,
                            timelineState = timelineState,
                            isPlaying = isPlaying,
                            active = interactive,
                        ) else NoLyricsTicker()
                    }
                }
            },
            bottomBar = {
                LyricsSelectionSearchBar(
                    queryState = queryState,
                    onClear = {
                        queryState.clearText()
                        appliedQuery = ""
                    },
                    onSearch = { appliedQuery = queryState.text.toString().trim() },
                    onBack = onBack,
                    interactive = interactive,
                )
            },
        ) { contentPadding ->
            val cardColors = CardDefaults.cardColors(containerColor = colorScheme.surface)
            LazyColumn(
                state = resultsListState,
                modifier = Modifier.fillMaxSize().padding(contentPadding),
                contentPadding = PaddingValues(horizontal = 8.dp),
                reverseLayout = true,
                userScrollEnabled = interactive,
                verticalArrangement = Arrangement.Bottom,
            ) {
                materialGroup(lazyListState = resultsListState, gap = 3.dp, reverseLayout = true) {
                    filteredItems.forEach { item ->
                        card(
                            key = "${item.extension}:${item.title}:${item.subtitle}",
                            contentType = "lyrics-selection",
                            colors = cardColors,
                        ) {
                            LyricsSelectionRow(
                                item = item,
                                selected = item == selectedLyrics,
                                enabled = interactive,
                                onClick = { onSelect(item) },
                            )
                        }
                    }
                }
                if (filteredItems.isEmpty())
                    item {
                        Text(
                            text = "No lyrics found",
                            modifier = Modifier.fillMaxWidth().padding(24.dp),
                            style = typography.bodyLarge,
                            color = colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
            }
        }
    }
}

@Composable
private fun LyricsSelectionRow(
    item: LyricsSelectionItem,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .clickable(enabled = enabled, onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = item.title,
                style = typography.titleMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                color = colorScheme.onSurface,
            )
            Text(
                text = item.subtitle.substringAfter(" • "),
                style = typography.bodyMedium,
                color = colorScheme.onSurfaceVariant,
            )
        }
        if (selected)
            Icon(
                painter = painterResource(Res.drawable.ic_check_circle),
                contentDescription = "Selected lyrics",
                modifier = Modifier.size(24.dp),
                tint = colorScheme.tertiary,
            )
    }
}

@Composable
private fun LyricsSelectionSearchBar(
    modifier: Modifier = Modifier,
    queryState: TextFieldState,
    onClear: () -> Unit,
    onSearch: () -> Unit,
    onBack: () -> Unit,
    interactive: Boolean,
) {
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val density = LocalDensity.current
    val imeInsets = WindowInsets.ime
    var fieldFocused by remember { mutableStateOf(false) }
    var searchExpanded by remember { mutableStateOf(false) }
    val extensionName = "Spotify"
    val widthMotion = motionScheme.fastSpatialSpec<IntSize>()
    val fadeMotion = motionScheme.fastEffectsSpec<Float>()

    fun closeSearch() {
        val keyboardVisible = imeInsets.getBottom(density) > 0
        keyboardController?.hide()
        // Hiding the software keyboard preserves its editor session. With a
        // hardware keyboard, leaving search releases focus instead.
        if (!keyboardVisible) {
            focusManager.clearFocus(force = true)
            searchExpanded = false
        }
    }

    LaunchedEffect(interactive) {
        if (!interactive) {
            keyboardController?.hide()
            focusManager.clearFocus(force = true)
            searchExpanded = false
        }
    }

    LaunchedEffect(fieldFocused, interactive) {
        if (fieldFocused && interactive) {
            var imeWasVisible = false
            snapshotFlow { imeInsets.getBottom(density) > 0 }
                .collect { visible ->
                    if (visible) {
                        imeWasVisible = true
                        searchExpanded = true
                    } else if (imeWasVisible) searchExpanded = false
                }
        }
    }

    Row(
        modifier = modifier.fillMaxWidth().padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AnimatedVisibility(
            visible = !searchExpanded,
            enter =
                fadeIn(animationSpec = fadeMotion) +
                        expandHorizontally(
                            animationSpec = widthMotion,
                            expandFrom = Alignment.Start
                        ),
            exit =
                fadeOut(animationSpec = fadeMotion) +
                        shrinkHorizontally(
                            animationSpec = widthMotion,
                            shrinkTowards = Alignment.Start
                        ),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val backInteractionSource = remember { MutableInteractionSource() }
                TransparentIconButton(
                    onClick = onBack,
                    enabled = interactive,
                    shape =
                        animatedPolygonIconShape(
                            shape = MaterialShapes.Circle,
                            pressedShape = MaterialShapes.Square,
                            interactionSource = backInteractionSource,
                        ),
                    interactionSource = backInteractionSource,
                    contentColor = playerItemContentColor,
                    pressedContainerColor = colorScheme.secondary,
                    pressedContentColor = colorScheme.onSecondary,
                ) {
                    Icon(
                        painterResource(Res.drawable.ic_back),
                        contentDescription = "Close lyrics selector",
                    )
                }
                Spacer(Modifier.size(4.dp))
            }
        }
        Row(
            modifier =
                Modifier.height(playerBottomBarControlSize)
                    .weight(1f)
                    .clip(RoundedCornerShape(playerBottomBarControlSize / 2))
                    .background(colorScheme.onSurface.copy(alpha = 0.08f))
                    .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AnimatedVisibility(
                visible = searchExpanded,
                enter =
                    fadeIn(animationSpec = fadeMotion) +
                            expandHorizontally(
                                animationSpec = widthMotion,
                                expandFrom = Alignment.Start,
                            ),
                exit =
                    fadeOut(animationSpec = fadeMotion) +
                            shrinkHorizontally(
                                animationSpec = widthMotion,
                                shrinkTowards = Alignment.Start,
                            ),
            ) {
                IconButton(
                    onClick = ::closeSearch,
                    enabled = interactive,
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_chevron_backward),
                        contentDescription = "Exit search",
                    )
                }
            }

            Box(
                modifier = Modifier.weight(1f).padding(horizontal = 4.dp, vertical = 4.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (queryState.text.isEmpty())
                    Crossfade(
                        targetState = searchExpanded,
                        animationSpec = fadeMotion,
                        label = "LyricsSearchPlaceholder",
                    ) { focused ->
                        Text(
                            text = if (focused) "Search lyrics" else extensionName,
                            modifier = Modifier.padding(start = if (focused) 0.dp else 8.dp),
                            style = typography.bodyLarge,
                            color =
                                if (focused) colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                                else colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                BasicTextField(
                    state = queryState,
                    enabled = interactive,
                    modifier =
                        Modifier.fillMaxWidth()
                            .onFocusChanged {
                                fieldFocused = it.isFocused
                                searchExpanded = it.isFocused
                            }
                            .onPreviewKeyEvent { event ->
                                if (event.type != KeyEventType.KeyDown)
                                    return@onPreviewKeyEvent false
                                when (event.key) {
                                    Key.Escape -> {
                                        closeSearch()
                                        true
                                    }

                                    Key.Enter -> {
                                        onSearch()
                                        true
                                    }

                                    else -> false
                                }
                            },
                    lineLimits = TextFieldLineLimits.SingleLine,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    onKeyboardAction = { onSearch() },
                    textStyle = typography.bodyLarge.copy(color = colorScheme.onSurface),
                    cursorBrush =
                        SolidColor(
                            if (searchExpanded) colorScheme.onSurface else Color.Transparent
                        ),
                )
            }

            if (queryState.text.isNotEmpty())
                IconButton(
                    onClick = onClear,
                    enabled = interactive,
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_close_small),
                        contentDescription = "Clear search",
                    )
                }

            TransparentIconButton(
                onClick = onSearch,
                enabled = interactive,
                modifier = Modifier.size(40.dp),
                contentColor = colorScheme.onSurface,
                pressedContainerColor = colorScheme.primary,
                pressedContentColor = colorScheme.onPrimary,
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_search_outline),
                    contentDescription = "Search lyrics",
                )
            }
        }

        AnimatedVisibility(
            visible = !searchExpanded,
            enter = fadeIn(animationSpec = fadeMotion) +
                    expandHorizontally(animationSpec = widthMotion, expandFrom = Alignment.End),
            exit = fadeOut(animationSpec = fadeMotion) +
                    shrinkHorizontally(animationSpec = widthMotion, shrinkTowards = Alignment.End),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.size(4.dp))
                val extensionInteraction = remember { MutableInteractionSource() }
                IconButton(
                    onClick = {},
                    enabled = interactive,
                    shape = animatedButtonShape(extensionInteraction),
                    interactionSource = extensionInteraction,
                ) {
                    BetterImage(
                        model = {
                            "https://play-lh.googleusercontent.com/7ynvVIRdhJNAngCg_GI7i8TtH8BqkJYmffeUHsG-mJOdzt1XLvGmbsKuc5Q1SInBjDKN"
                        },
                        contentDescription = extensionName,
                        modifier = Modifier.padding(4.dp).clip(CircleShape),
                    )
                }
            }
        }
    }
}
