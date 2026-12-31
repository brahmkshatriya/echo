package dev.brahmkshatriya.echo.app.ui.player.song

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionPlaybackBridge
import dev.brahmkshatriya.echo.app.playback.PlayableMedia
import dev.brahmkshatriya.echo.app.playback.PlayerTimelineState
import dev.brahmkshatriya.echo.app.playback.SubtitleCue
import dev.brahmkshatriya.echo.app.playback.activeTextAt
import dev.brahmkshatriya.echo.app.ui.components.EchoModalBottomSheet
import dev.brahmkshatriya.echo.app.ui.components.EchoSelectableOptionRow
import dev.brahmkshatriya.echo.app.ui.components.EchoSheetHeader
import dev.brahmkshatriya.echo.app.ui.components.outlinedGroupItemShape
import dev.brahmkshatriya.echo.app.ui.components.rememberEchoSheetDismiss
import dev.brahmkshatriya.echo.app.ui.errors.LocalAppErrorReporter
import dev.brahmkshatriya.echo.app.ui.errors.report
import dev.brahmkshatriya.echo.app.ui.feed.SheetHorizontalPadding
import dev.brahmkshatriya.echo.app.ui.player.components.PlayerAudioSettingsButtonHeight
import dev.brahmkshatriya.echo.app.ui.player.components.formatTime
import dev.brahmkshatriya.echo.app.ui.theme.playerItemContentColor
import dev.brahmkshatriya.echo.models.Chapter
import dev.brahmkshatriya.echo.models.SkipBehavior
import dev.brahmkshatriya.echo.models.Streamable
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_close_small
import echo.client.generated.resources.ic_format_quotes
import echo.client.generated.resources.ic_queue_music
import echo.client.generated.resources.ic_skip_next
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

@Stable
class TrackChaptersState {
    var chapters: List<Chapter> by mutableStateOf(emptyList())
        internal set
    private var dismissedAskSegments: Set<Pair<Long, Long>> by mutableStateOf(emptySet())

    fun segmentGaps(durationMs: Float): List<Float> {
        if (chapters.isEmpty() || durationMs <= 0f) return emptyList()
        val points = linkedSetOf<Float>()
        for (chapter in chapters) {
            val start = chapter.startMs.toFloat()
            if (start > 0f && start < durationMs) points += start
            val end = chapter.endMs?.toFloat()
            if (end != null && end > 0f && end < durationMs) points += end
        }
        return points.sorted()
    }

    fun activeChapter(positionMs: Long): Chapter? {
        if (chapters.isEmpty() || positionMs < 0L) return null
        for (index in chapters.indices) {
            val current = chapters[index]
            val endMs = current.endMs ?: chapters.getOrNull(index + 1)?.startMs ?: Long.MAX_VALUE
            if (positionMs in current.startMs until endMs) return current
        }
        return chapters.lastOrNull { positionMs >= it.startMs }
    }

    fun askSkipChapter(positionMs: Long): Chapter? {
        if (chapters.isEmpty() || positionMs < 0L) return null
        return chapters.firstOrNull { chapter ->
            val endMs = chapter.endMs ?: return@firstOrNull false
            chapter.skip == SkipBehavior.Ask &&
                endMs > chapter.startMs &&
                positionMs in chapter.startMs until endMs &&
                (chapter.startMs to endMs) !in dismissedAskSegments
        }
    }

    fun dismissAskSkip(chapter: Chapter) {
        val endMs = chapter.endMs ?: return
        dismissedAskSegments += (chapter.startMs to endMs)
    }
}

@Composable
internal fun rememberTrackChaptersState(
    media: PlayableMedia?,
    shouldLoad: Boolean,
): TrackChaptersState {
    val playbackBridge = LocalExtensionPlaybackBridge.current
    val state = remember(media?.id) { TrackChaptersState() }
    val extensionId = media?.extensionId
    val track = media?.sourceTrack
    LaunchedEffect(media?.id, extensionId, track?.id, shouldLoad) {
        if (!shouldLoad || extensionId == null || track == null) return@LaunchedEffect
        val loaded = runCatchingNonCancellation {
            playbackBridge.loadTrackChapters(extensionId, track)
        }.getOrElse { emptyList() }
        state.chapters = loaded
    }
    return state
}

@Stable
class TrackSubtitlesState(
    availableTracks: List<Streamable>,
) {
    var availableTracks: List<Streamable> by mutableStateOf(availableTracks)
        internal set
    var selectedTrackId: String? by mutableStateOf(null)
        private set
    var cues: List<SubtitleCue> by mutableStateOf(emptyList())
        internal set
    var isLoading: Boolean by mutableStateOf(false)
        internal set
    var loadError: String? by mutableStateOf(null)
        internal set

    val selectedTrack: Streamable?
        get() = selectedTrackId?.let { id -> availableTracks.firstOrNull { it.id == id } }

    fun selectTrack(streamableId: String?) {
        if (selectedTrackId == streamableId) return
        selectedTrackId = streamableId
        loadError = null
        if (streamableId == null) {
            cues = emptyList()
            isLoading = false
        }
    }

    fun activeTextAt(positionMs: Long): String? =
        if (selectedTrackId == null) null else cues.activeTextAt(positionMs)
}

@Composable
internal fun rememberTrackSubtitlesState(
    media: PlayableMedia?,
): TrackSubtitlesState {
    val playbackBridge = LocalExtensionPlaybackBridge.current
    val errorReporter = LocalAppErrorReporter.current
    val subtitleTracks = remember(media?.sourceTrack?.streamables) {
        media?.sourceTrack?.streamables
            ?.filter { it.kind == Streamable.Kind.Subtitle }
            .orEmpty()
    }
    val state = remember(media?.id) { TrackSubtitlesState(subtitleTracks) }
    LaunchedEffect(subtitleTracks) {
        state.availableTracks = subtitleTracks
        if (state.selectedTrackId != null && subtitleTracks.none { it.id == state.selectedTrackId }) {
            state.selectTrack(null)
        }
    }
    val extensionId = media?.extensionId
    val track = media?.sourceTrack
    val selected = state.selectedTrack
    LaunchedEffect(media?.id, extensionId, track?.id, selected?.id) {
        if (extensionId == null || track == null || selected == null) {
            state.cues = emptyList()
            state.isLoading = false
            state.loadError = null
            return@LaunchedEffect
        }
        state.isLoading = true
        state.loadError = null
        val result = runCatchingNonCancellation {
            playbackBridge.loadTrackSubtitleCues(extensionId, track, selected)
        }
        result.onSuccess { loaded ->
            state.cues = loaded
            state.loadError = null
        }.onFailure { err ->
            state.cues = emptyList()
            val message = err.message?.takeIf(String::isNotBlank) ?: "Failed to load subtitles"
            state.loadError = message
            errorReporter?.report(
                error = err,
                fallbackMessage = "Could not load subtitles",
                header = "Subtitles Error",
                extensionId = extensionId,
                subtitle = subtitleDisplayLabel(selected),
            )
        }
        state.isLoading = false
    }
    return state
}

@Composable
internal fun TrackExtrasPillButtons(
    chaptersState: TrackChaptersState?,
    subtitlesState: TrackSubtitlesState?,
    timelineState: PlayerTimelineState,
    onSeek: (Float) -> Unit,
    onSheetVisibilityChanged: (Boolean) -> Unit = {},
) {
    var showChaptersSheet by remember { mutableStateOf(false) }
    var showSubtitlesSheet by remember { mutableStateOf(false) }
    val chapters = chaptersState?.chapters.orEmpty()
    val subtitles = subtitlesState?.availableTracks.orEmpty()

    if (chapters.isNotEmpty()) {
        val activeName by remember(chaptersState, timelineState) {
            derivedStateOf { chaptersState?.activeChapter(timelineState.positionMs.toLong())?.name }
        }
        TrackExtraPillButton(
            icon = Res.drawable.ic_queue_music,
            label = activeName?.takeIf(String::isNotBlank) ?: "Chapters",
            active = false,
            clickLabel = "Open chapters",
            contentDescription = "Chapters",
            onClick = { showChaptersSheet = true },
        )
    }
    if (subtitles.isNotEmpty()) {
        val selected = subtitlesState?.selectedTrack
        TrackExtraPillButton(
            icon = Res.drawable.ic_format_quotes,
            label = if (selected != null) subtitleShortLabel(selected) else "CC",
            active = selected != null,
            isLoading = subtitlesState?.isLoading == true,
            clickLabel = "Choose subtitles",
            contentDescription = if (selected != null) "Subtitles active" else "Subtitles",
            onClick = { showSubtitlesSheet = true },
        )
    }

    if (showChaptersSheet && chapters.isNotEmpty()) {
        ChaptersBottomSheet(
            chapters = chapters,
            timelineState = timelineState,
            onSelectChapter = { chapter ->
                onSeek(chapter.startMs.toFloat())
            },
            onDismiss = { showChaptersSheet = false },
            onSheetVisibilityChanged = onSheetVisibilityChanged,
        )
    }
    if (showSubtitlesSheet && subtitlesState != null && subtitles.isNotEmpty()) {
        SubtitlesBottomSheet(
            subtitles = subtitles,
            selectedId = subtitlesState.selectedTrackId,
            isLoading = subtitlesState.isLoading,
            errorMessage = subtitlesState.loadError,
            onSelect = { id ->
                subtitlesState.selectTrack(id)
            },
            onDismiss = { showSubtitlesSheet = false },
            onSheetVisibilityChanged = onSheetVisibilityChanged,
        )
    }
}

@Composable
private fun TrackExtraPillButton(
    icon: DrawableResource,
    label: String,
    active: Boolean,
    clickLabel: String,
    contentDescription: String,
    onClick: () -> Unit,
    isLoading: Boolean = false,
) {
    val bgColor = if (active) {
        colorScheme.primary.copy(alpha = 0.24f)
    } else {
        playerItemContentColor.copy(alpha = 0.1f)
    }
    Row(
        Modifier
            .clip(RoundedCornerShape(100))
            .background(bgColor)
            .clickable(role = Role.Button, onClickLabel = clickLabel, onClick = onClick)
            .semantics(mergeDescendants = true) {
                this.contentDescription = contentDescription
            }
            .heightIn(min = PlayerAudioSettingsButtonHeight)
            .padding(horizontal = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isLoading) {
            LoadingIndicator(
                modifier = Modifier.size(16.dp),
                color = playerItemContentColor,
            )
        } else {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(18.dp))
        }
        Text(
            text = label,
            style = typography.labelLarge,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 112.dp),
        )
    }
}

@Composable
internal fun TrackPlaybackOverlays(
    chaptersState: TrackChaptersState,
    subtitlesState: TrackSubtitlesState,
    timelineState: PlayerTimelineState,
    visible: Boolean,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val captionText by remember(visible, subtitlesState, timelineState) {
        derivedStateOf {
            if (visible) subtitlesState.activeTextAt(timelineState.positionMs.toLong()) else null
        }
    }
    val askChapter by remember(visible, chaptersState, timelineState) {
        derivedStateOf {
            if (visible) chaptersState.askSkipChapter(timelineState.positionMs.toLong()) else null
        }
    }

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SubtitleCaptionOverlay(text = captionText)
        AnimatedVisibility(
            visible = askChapter != null,
            enter = fadeIn(motionScheme.fastEffectsSpec()) + slideInVertically { it / 2 },
            exit = fadeOut(motionScheme.fastEffectsSpec()) + slideOutVertically { it / 2 },
        ) {
            val chapter = askChapter ?: return@AnimatedVisibility
            SkipChapterPill(
                chapter = chapter,
                onSkip = {
                    val endMs = chapter.endMs ?: return@SkipChapterPill
                    chaptersState.dismissAskSkip(chapter)
                    onSeek(endMs.toFloat())
                },
                onDismiss = { chaptersState.dismissAskSkip(chapter) },
            )
        }
    }
}

@Composable
internal fun SubtitleCaptionOverlay(
    text: String?,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = !text.isNullOrBlank(),
        enter = fadeIn(motionScheme.fastEffectsSpec()),
        exit = fadeOut(motionScheme.fastEffectsSpec()),
        modifier = modifier,
    ) {
        val caption = text?.takeIf(String::isNotBlank) ?: return@AnimatedVisibility
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = Color.Black.copy(alpha = 0.76f),
            contentColor = Color.White,
        ) {
            Text(
                text = caption,
                style = typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .widthIn(max = 520.dp)
                    .padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
internal fun SkipChapterPill(
    chapter: Chapter,
    onSkip: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = chapter.name.takeIf(String::isNotBlank)?.let { "Skip $it" } ?: "Skip segment"
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(100),
        color = colorScheme.secondaryContainer,
        contentColor = colorScheme.onSecondaryContainer,
        shadowElevation = 4.dp,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(100))
                    .clickable(role = Role.Button, onClick = onSkip)
                    .padding(horizontal = 4.dp, vertical = 4.dp),
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_skip_next),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = label,
                    style = typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 200.dp),
                )
            }
            Icon(
                painter = painterResource(Res.drawable.ic_close_small),
                contentDescription = "Dismiss skip prompt",
                modifier = Modifier
                    .clip(RoundedCornerShape(100))
                    .clickable(role = Role.Button, onClick = onDismiss)
                    .padding(6.dp)
                    .size(16.dp),
            )
        }
    }
}

@Composable
internal fun ChaptersBottomSheet(
    chapters: List<Chapter>,
    timelineState: PlayerTimelineState,
    onSelectChapter: (Chapter) -> Unit,
    onDismiss: () -> Unit,
    onSheetVisibilityChanged: (Boolean) -> Unit = {},
) {
    val notifyVisibility by rememberUpdatedState(onSheetVisibilityChanged)
    DisposableEffect(Unit) {
        notifyVisibility(true)
        onDispose { notifyVisibility(false) }
    }
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val dismissAnimated = rememberEchoSheetDismiss(sheetState, onDismiss)
    val activeChapterIndex by remember(chapters, timelineState) {
        derivedStateOf {
            findActiveChapterIndex(chapters, timelineState.positionMs.toLong())
        }
    }

    EchoModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            EchoSheetHeader(
                title = "Chapters",
                subtitle = "${chapters.size} ${if (chapters.size == 1) "chapter" else "chapters"}",
                onDismiss = dismissAnimated,
            )
            ChaptersSheetList(
                chapters = chapters,
                activeChapterIndex = activeChapterIndex,
                onSelectChapter = { chapter ->
                    onSelectChapter(chapter)
                    dismissAnimated()
                },
            )
        }
    }
}

@Composable
private fun ChaptersSheetList(
    chapters: List<Chapter>,
    activeChapterIndex: Int,
    onSelectChapter: (Chapter) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = SheetHorizontalPadding)
            .padding(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        chapters.forEachIndexed { index, chapter ->
            EchoSelectableOptionRow(
                title = chapter.name.ifBlank { "Chapter ${index + 1}" },
                subtitle = buildChapterSubtitle(chapter),
                selected = index == activeChapterIndex,
                shape = outlinedGroupItemShape(index, chapters.size),
                onClick = { onSelectChapter(chapter) },
            )
        }
    }
}

@Composable
internal fun SubtitlesBottomSheet(
    subtitles: List<Streamable>,
    selectedId: String?,
    isLoading: Boolean,
    errorMessage: String? = null,
    onSelect: (String?) -> Unit,
    onDismiss: () -> Unit,
    onSheetVisibilityChanged: (Boolean) -> Unit = {},
) {
    val notifyVisibility by rememberUpdatedState(onSheetVisibilityChanged)
    DisposableEffect(Unit) {
        notifyVisibility(true)
        onDispose { notifyVisibility(false) }
    }
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val dismissAnimated = rememberEchoSheetDismiss(sheetState, onDismiss)

    EchoModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            EchoSheetHeader(
                title = "Subtitles",
                subtitle = when {
                    isLoading -> "Loading captions…"
                    !errorMessage.isNullOrBlank() -> errorMessage
                    else -> null
                },
                onDismiss = dismissAnimated,
            )
            SubtitlesSheetList(
                subtitles = subtitles,
                selectedId = selectedId,
                onSelect = { id ->
                    onSelect(id)
                    dismissAnimated()
                },
            )
        }
    }
}

@Composable
private fun SubtitlesSheetList(
    subtitles: List<Streamable>,
    selectedId: String?,
    onSelect: (String?) -> Unit,
) {
    val totalRows = subtitles.size + 1
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = SheetHorizontalPadding)
            .padding(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        EchoSelectableOptionRow(
            title = "Off",
            selected = selectedId == null,
            shape = outlinedGroupItemShape(0, totalRows),
            onClick = { onSelect(null) },
        )
        subtitles.forEachIndexed { index, track ->
            EchoSelectableOptionRow(
                title = subtitleDisplayLabel(track),
                subtitle = track.mimeType?.takeIf(String::isNotBlank),
                selected = selectedId == track.id,
                shape = outlinedGroupItemShape(index + 1, totalRows),
                onClick = { onSelect(track.id) },
            )
        }
    }
}

private fun findActiveChapterIndex(chapters: List<Chapter>, positionMs: Long): Int {
    if (chapters.isEmpty() || positionMs < 0L) return -1
    for (index in chapters.indices) {
        val chapter = chapters[index]
        val endMs = chapter.endMs ?: chapters.getOrNull(index + 1)?.startMs ?: Long.MAX_VALUE
        if (positionMs in chapter.startMs until endMs) return index
    }
    return -1
}

private fun buildChapterSubtitle(chapter: Chapter): String {
    val startLabel = formatTime(chapter.startMs.toFloat())
    val range = chapter.endMs?.let { "$startLabel – ${formatTime(it.toFloat())}" } ?: startLabel
    return when (chapter.skip) {
        SkipBehavior.None -> range
        SkipBehavior.Skip -> "$range · Auto-skip"
        SkipBehavior.Ask -> "$range · Skippable"
    }
}

private fun subtitleDisplayLabel(streamable: Streamable): String =
    streamable.label?.takeIf(String::isNotBlank)
        ?: streamable.extras["language"]?.takeIf(String::isNotBlank)
        ?: streamable.id

private fun subtitleShortLabel(streamable: Streamable): String {
    val full = subtitleDisplayLabel(streamable)
    return if (full.length <= 8) full else "CC"
}
