package dev.brahmkshatriya.echo.app.cli

import androidx.compose.runtime.Composable
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.playback.RepeatMode
import dev.brahmkshatriya.echo.core.CoreAudioOutputDto
import dev.brahmkshatriya.echo.core.CoreQueueEntryDto
import dev.brahmkshatriya.echo.models.Album
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.Chapter
import dev.brahmkshatriya.echo.models.EchoUiNode
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.Lyrics
import dev.brahmkshatriya.echo.models.MediaItem
import dev.brahmkshatriya.echo.models.Playlist
import dev.brahmkshatriya.echo.models.QuickSearchItem
import dev.brahmkshatriya.echo.models.Radio
import dev.brahmkshatriya.echo.models.SkipBehavior
import dev.brahmkshatriya.echo.models.Streamable
import dev.brahmkshatriya.echo.models.Tab
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.ktui.compose.Column
import dev.brahmkshatriya.ktui.compose.Divider
import dev.brahmkshatriya.ktui.compose.KtuiModifier
import dev.brahmkshatriya.ktui.compose.LazyColumn
import dev.brahmkshatriya.ktui.compose.LocalTerminalSize
import dev.brahmkshatriya.ktui.compose.Modal
import dev.brahmkshatriya.ktui.compose.ProgressBar
import dev.brahmkshatriya.ktui.compose.Row
import dev.brahmkshatriya.ktui.compose.SpectrumBars
import dev.brahmkshatriya.ktui.compose.Tabs
import dev.brahmkshatriya.ktui.compose.Text
import dev.brahmkshatriya.ktui.compose.TextField
import dev.brahmkshatriya.ktui.style.TuiBorderStyle
import dev.brahmkshatriya.ktui.style.TuiColor
import dev.brahmkshatriya.ktui.style.TuiStyle
import kotlin.math.roundToInt
import kotlin.math.sin

internal enum class EchoTuiTab(val label: String) {
    Home("1:Home"),
    Library("2:Library"),
    Search("3:Search"),
    Queue("4:Queue"),
    Lyrics("5:Lyrics"),
    Extensions("6:Ext"),
    Settings("7:Settings"),
}

internal data class TuiLyricRow(
    val startMs: Long?,
    val text: String,
)

internal sealed interface TuiBrowseEntry {
    val label: String
    val badge: String

    data class Media(
        val item: MediaItem,
        val sectionTitle: String? = null,
    ) : TuiBrowseEntry {
        override val label: String
            get() = mediaItemLabel(item)

        override val badge: String
            get() = when (item) {
                is Track -> "TRK"
                is Album -> "ALB"
                is Artist -> "ART"
                is Playlist -> "PLS"
                is Radio -> "RAD"
            }
    }

    data class FeedLink(
        val title: String,
        val subtitle: String? = null,
        val ref: FeedRef,
    ) : TuiBrowseEntry {
        override val label: String
            get() = subtitle?.takeIf(String::isNotBlank)?.let { "$title - $it" } ?: title

        override val badge: String get() = "DIR"
    }

    data class CustomBlock(
        val id: String,
        val title: String,
        val subtitle: String? = null,
        val surfaceId: String? = null,
    ) : TuiBrowseEntry {
        override val label: String
            get() = subtitle?.takeIf(String::isNotBlank)?.let { "$title - $it" } ?: title

        override val badge: String get() = "UI"
    }
}

internal fun extractBrowseEntries(feedItems: List<FeedItem>): List<TuiBrowseEntry> {
    val out = mutableListOf<TuiBrowseEntry>()
    for (item in feedItems) {
        when (item) {
            is FeedItem.Section -> {
                item.items.forEach { out += TuiBrowseEntry.Media(it, item.title) }
                item.more?.let { ref ->
                    out += TuiBrowseEntry.FeedLink(title = "More: ${item.title}", ref = ref)
                }
            }
            is FeedItem.TrackList -> {
                item.tracks.forEach { out += TuiBrowseEntry.Media(it, item.title) }
                item.more?.let { ref ->
                    out += TuiBrowseEntry.FeedLink(title = "More: ${item.title}", ref = ref)
                }
            }
            is FeedItem.Categories -> {
                for (cat in item.categories) {
                    val ref = cat.feed ?: continue
                    out += TuiBrowseEntry.FeedLink(cat.title, cat.subtitle, ref)
                }
                item.more?.let { ref ->
                    out += TuiBrowseEntry.FeedLink(title = "More: ${item.title}", ref = ref)
                }
            }
            is FeedItem.Category -> {
                item.feed?.let { ref ->
                    out += TuiBrowseEntry.FeedLink(item.title, item.subtitle, ref)
                }
            }
            is FeedItem.Media -> out += TuiBrowseEntry.Media(item.item)
            is FeedItem.Custom -> {
                val summary = summarizeEchoUiNode(item.root)
                if (summary != null) {
                    out += TuiBrowseEntry.CustomBlock(
                        id = item.id,
                        title = summary.first,
                        subtitle = summary.second,
                        surfaceId = item.surfaceId,
                    )
                }
            }
            is FeedItem.Header -> Unit
        }
    }
    return out
}

private fun summarizeEchoUiNode(node: EchoUiNode): Pair<String, String?>? {
    val lines = mutableListOf<String>()
    collectEchoUiSummaryTexts(node, lines, limit = 2)
    val title = lines.firstOrNull() ?: return null
    val subtitle = lines.getOrNull(1)
    return title to subtitle
}

private fun collectEchoUiSummaryTexts(
    node: EchoUiNode,
    out: MutableList<String>,
    limit: Int,
) {
    if (out.size >= limit) return
    fun addIfNew(raw: String?) {
        if (out.size >= limit) return
        val clean = raw?.trim()?.takeIf(String::isNotEmpty) ?: return
        if (clean !in out) out += clean
    }
    when (node) {
        is EchoUiNode.Card -> {
            addIfNew(node.title)
            addIfNew(node.subtitle)
            node.children.forEach { collectEchoUiSummaryTexts(it, out, limit) }
        }
        is EchoUiNode.Column -> node.children.forEach { collectEchoUiSummaryTexts(it, out, limit) }
        is EchoUiNode.Row -> node.children.forEach { collectEchoUiSummaryTexts(it, out, limit) }
        is EchoUiNode.FlowRow -> node.children.forEach { collectEchoUiSummaryTexts(it, out, limit) }
        is EchoUiNode.Text -> addIfNew(node.text)
        is EchoUiNode.ListItem -> {
            addIfNew(node.title)
            addIfNew(node.subtitle ?: node.trailingText)
        }
        is EchoUiNode.SwitchRow -> {
            addIfNew(node.title)
            addIfNew(node.subtitle)
        }
        is EchoUiNode.ProgressBar -> addIfNew(node.label)
        is EchoUiNode.Button -> addIfNew(node.label)
        is EchoUiNode.Chip -> addIfNew(node.label)
        is EchoUiNode.TextField -> addIfNew(node.label)
        is EchoUiNode.Icon,
        is EchoUiNode.Image,
        is EchoUiNode.IconButton,
        EchoUiNode.Divider,
        is EchoUiNode.Spacer,
        -> Unit
    }
}

@Composable
internal fun EchoTuiHeaderBar(
    activeTab: EchoTuiTab,
    activeExtName: String,
    trayActive: Boolean,
    onSelectTab: (EchoTuiTab) -> Unit,
) {
    Row(
        modifier = KtuiModifier.Empty.fillMaxWidth().height(1).background(TuiColor.Black),
        gap = 1,
    ) {
        Text(
            text = " ECHO ",
            style = TuiStyle(fg = TuiColor.Black, bg = TuiColor.BrightCyan, bold = true),
        )
        Tabs(
            titles = EchoTuiTab.entries.map { it.label },
            selectedIndex = activeTab.ordinal,
            onSelect = { idx -> onSelectTab(EchoTuiTab.entries[idx]) },
            modifier = KtuiModifier.Empty.weight(1f),
        )
        val badge = "[$activeExtName${if (trayActive) " • Tray" else ""}]"
        Text(text = badge, color = TuiColor.BrightBlack)
    }
}

@Composable
internal fun BrowseEntriesTabView(
    title: String,
    subTabs: List<Tab>,
    selectedSubTabIndex: Int,
    onSelectSubTab: (Int) -> Unit,
    entries: List<TuiBrowseEntry>,
    selectedIndex: Int,
    hasMore: Boolean,
    loading: Boolean,
    hint: String,
    focused: Boolean,
    onSelect: (Int) -> Unit,
    onActivate: (TuiBrowseEntry) -> Unit,
) {
    val termHeight = LocalTerminalSize.current.height
    val tabOffset = if (subTabs.size > 1) 1 else 0
    val visibleRows = (termHeight - 10 - tabOffset).coerceAtLeast(4)
    val moreSuffix = if (hasMore) " • L: load more" else ""

    Column(
        modifier = KtuiModifier.Empty
            .fillMaxSize()
            .border(TuiBorderStyle.Rounded, color = TuiColor.Cyan, title = title)
            .padding(horizontal = 1),
    ) {
        if (subTabs.size > 1) {
            Tabs(
                titles = subTabs.map { it.title },
                selectedIndex = selectedSubTabIndex.coerceIn(0, subTabs.lastIndex),
                onSelect = onSelectSubTab,
                activeStyle = TuiStyle(fg = TuiColor.Black, bg = TuiColor.BrightWhite, bold = true),
                inactiveStyle = TuiStyle(fg = TuiColor.BrightBlack),
                modifier = KtuiModifier.Empty.fillMaxWidth(),
            )
        }
        Text(text = "$hint$moreSuffix", color = TuiColor.BrightBlack)
        when {
            loading && entries.isEmpty() -> Text(text = "Loading…", color = TuiColor.Yellow)
            entries.isEmpty() -> Text(text = "Nothing here yet.", color = TuiColor.BrightBlack)
            else -> LazyColumn(
                items = entries,
                selectedIndex = selectedIndex,
                onSelect = onSelect,
                onActivate = { _, entry -> onActivate(entry) },
                focused = focused,
                visibleRows = visibleRows,
                modifier = KtuiModifier.Empty.fillMaxWidth().weight(1f),
            ) { idx, entry, selected ->
                val prefix = if (selected) "❯ " else "  "
                val sec = (entry as? TuiBrowseEntry.Media)?.sectionTitle
                    ?.takeIf(String::isNotBlank)
                    ?.let { " [$it]" }
                    .orEmpty()
                val label = "$prefix${idx + 1}. [${entry.badge}] ${entry.label}$sec"
                Text(
                    text = label,
                    style = when {
                        selected -> TuiStyle(fg = TuiColor.Black, bg = TuiColor.Cyan, bold = true)
                        entry is TuiBrowseEntry.FeedLink -> TuiStyle(fg = TuiColor.BrightYellow)
                        entry is TuiBrowseEntry.CustomBlock -> TuiStyle(fg = TuiColor.BrightMagenta)
                        else -> TuiStyle(fg = TuiColor.White)
                    },
                    modifier = KtuiModifier.Empty.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
internal fun SearchTabView(
    query: String,
    editingQuery: Boolean,
    subTabs: List<Tab>,
    selectedSubTabIndex: Int,
    onSelectSubTab: (Int) -> Unit,
    suggestions: List<QuickSearchItem>,
    results: List<TuiBrowseEntry>,
    selectedIndex: Int,
    hasMore: Boolean,
    loading: Boolean,
    onQueryChange: (String) -> Unit,
    onSubmitQuery: () -> Unit,
    onCancelEdit: () -> Unit,
    onSelectResult: (Int) -> Unit,
    onActivateResult: (TuiBrowseEntry) -> Unit,
) {
    val termHeight = LocalTerminalSize.current.height
    val visibleRows = (termHeight - 13).coerceAtLeast(4)
    Column(modifier = KtuiModifier.Empty.fillMaxSize()) {
        Row(
            modifier = KtuiModifier.Empty
                .fillMaxWidth()
                .height(3)
                .border(
                    TuiBorderStyle.Rounded,
                    color = if (editingQuery) TuiColor.BrightCyan else TuiColor.BrightBlack,
                    title = "Search (/ edit • Enter go • Esc browse • Tab tabs)",
                )
                .padding(horizontal = 1),
        ) {
            TextField(
                value = query,
                onValueChange = onQueryChange,
                placeholder = "Song, album, or artist…",
                focused = editingQuery,
                onSubmit = onSubmitQuery,
                onCancel = onCancelEdit,
                modifier = KtuiModifier.Empty.fillMaxWidth(),
            )
        }
        val showSuggestions = editingQuery && suggestions.isNotEmpty()
        SearchResultsPanel(
            subTabs = subTabs,
            selectedSubTabIndex = selectedSubTabIndex,
            onSelectSubTab = onSelectSubTab,
            suggestions = if (showSuggestions) suggestions else emptyList(),
            results = results,
            selectedIndex = selectedIndex,
            hasMore = hasMore,
            loading = loading,
            focused = !editingQuery,
            visibleRows = visibleRows,
            onSelectResult = onSelectResult,
            onActivateResult = onActivateResult,
            modifier = KtuiModifier.Empty
                .fillMaxWidth()
                .weight(1f)
                .border(
                    TuiBorderStyle.Rounded,
                    color = TuiColor.Cyan,
                    title = if (showSuggestions) "Suggestions (${suggestions.size})" else "Results (${results.size})",
                )
                .padding(horizontal = 1),
        )
    }
}

@Composable
private fun SearchResultsPanel(
    subTabs: List<Tab>,
    selectedSubTabIndex: Int,
    onSelectSubTab: (Int) -> Unit,
    suggestions: List<QuickSearchItem>,
    results: List<TuiBrowseEntry>,
    selectedIndex: Int,
    hasMore: Boolean,
    loading: Boolean,
    focused: Boolean,
    visibleRows: Int,
    onSelectResult: (Int) -> Unit,
    onActivateResult: (TuiBrowseEntry) -> Unit,
    modifier: KtuiModifier,
) {
    Column(modifier = modifier) {
        if (suggestions.isNotEmpty()) {
            for (s in suggestions.take(visibleRows)) {
                val text = when (s) {
                    is QuickSearchItem.Query -> if (s.isHistory) "⏱ ${s.query}" else "⌕ ${s.query}"
                    is QuickSearchItem.Media -> "♪ ${mediaItemLabel(s.item)}"
                }
                Text(text = text, color = TuiColor.BrightBlack)
            }
            return@Column
        }
        if (subTabs.size > 1) {
            Tabs(
                titles = subTabs.map { it.title },
                selectedIndex = selectedSubTabIndex.coerceIn(0, subTabs.lastIndex),
                onSelect = onSelectSubTab,
                activeStyle = TuiStyle(fg = TuiColor.Black, bg = TuiColor.BrightWhite, bold = true),
                inactiveStyle = TuiStyle(fg = TuiColor.BrightBlack),
                modifier = KtuiModifier.Empty.fillMaxWidth(),
            )
        }
        if (hasMore) {
            Text("Enter: open/play • P: play directly • L: load more", color = TuiColor.BrightBlack)
        }
        when {
            loading && results.isEmpty() -> Text("Searching…", color = TuiColor.Yellow)
            results.isEmpty() -> Text("Hit / to search.", color = TuiColor.BrightBlack)
            else -> LazyColumn(
                items = results,
                selectedIndex = selectedIndex,
                onSelect = onSelectResult,
                onActivate = { _, entry -> onActivateResult(entry) },
                focused = focused,
                visibleRows = visibleRows,
                modifier = KtuiModifier.Empty.fillMaxWidth().weight(1f),
            ) { idx, entry, selected ->
                val prefix = if (selected) "❯ " else "  "
                val rowStyle = if (selected) {
                    TuiStyle(fg = TuiColor.Black, bg = TuiColor.Cyan, bold = true)
                } else {
                    TuiStyle(fg = TuiColor.White)
                }
                Text(
                    text = "$prefix${idx + 1}. [${entry.badge}] ${entry.label}",
                    style = rowStyle,
                    modifier = KtuiModifier.Empty.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
internal fun QueueTabView(
    entries: List<CoreQueueEntryDto>,
    currentEntryId: Int,
    selectedIndex: Int,
    sleepTimerLabel: String?,
    focused: Boolean,
    onSelect: (Int) -> Unit,
    onActivate: (CoreQueueEntryDto) -> Unit,
) {
    val termHeight = LocalTerminalSize.current.height
    val visibleRows = (termHeight - 10).coerceAtLeast(4)
    val timerSuffix = sleepTimerLabel?.let { " • Sleep: $it" }.orEmpty()
    Column(
        modifier = KtuiModifier.Empty
            .fillMaxSize()
            .border(TuiBorderStyle.Rounded, color = TuiColor.Cyan, title = "Queue (${entries.size})$timerSuffix")
            .padding(horizontal = 1),
    ) {
        Text(
            "Enter: play • U/D: reorder • c: clear • r: radio • T: sleep timer • Q: quality",
            color = TuiColor.BrightBlack,
        )
        if (entries.isEmpty()) {
            Text("Queue is empty. Too quiet in here.", color = TuiColor.BrightBlack)
        } else {
            LazyColumn(
                items = entries,
                selectedIndex = selectedIndex,
                onSelect = onSelect,
                onActivate = { _, entry -> onActivate(entry) },
                focused = focused,
                visibleRows = visibleRows,
                modifier = KtuiModifier.Empty.fillMaxWidth().weight(1f),
            ) { idx, entry, selected ->
                val isCurrent = entry.id == currentEntryId
                val mark = if (isCurrent) "▶" else " "
                val dur = entry.media.durationMs?.let(::formatDurationMs) ?: "--:--"
                val artist = entry.media.artist.takeIf(String::isNotBlank)?.let { " - $it" }.orEmpty()
                val text = "$mark ${idx + 1}. ${entry.media.title}$artist  [$dur]"
                val style = when {
                    selected -> TuiStyle(fg = TuiColor.Black, bg = TuiColor.Cyan, bold = true)
                    isCurrent -> TuiStyle(fg = TuiColor.BrightGreen, bold = true)
                    else -> TuiStyle(fg = TuiColor.White)
                }
                Text(text = text, style = style, modifier = KtuiModifier.Empty.fillMaxWidth())
            }
        }
    }
}

@Composable
internal fun LyricsTabView(
    providerTitle: String?,
    rows: List<TuiLyricRow>,
    chapters: List<Chapter>,
    positionMs: Long,
    selectedIndex: Int,
    autoFollow: Boolean,
    loading: Boolean,
    focused: Boolean,
    onSelect: (Int) -> Unit,
    onJumpToMs: (Long) -> Unit,
) {
    val termHeight = LocalTerminalSize.current.height
    val visibleRows = (termHeight - 11).coerceAtLeast(4)
    val activeIdx = rows.indexOfLast { it.startMs != null && it.startMs <= positionMs }.coerceAtLeast(0)
    val effectiveSelected = if (autoFollow) activeIdx else selectedIndex.coerceIn(0, (rows.size - 1).coerceAtLeast(0))
    val askChapter = chapters.firstOrNull { ch ->
        ch.skip == SkipBehavior.Ask &&
            positionMs >= ch.startMs &&
            (ch.endMs == null || positionMs < ch.endMs!!)
    }

    Column(
        modifier = KtuiModifier.Empty
            .fillMaxSize()
            .border(
                TuiBorderStyle.Rounded,
                color = TuiColor.Cyan,
                title = "${providerTitle ?: "Lyrics & Chapters"} (${if (autoFollow) "Auto-follow" else "Manual • a: follow"})",
            )
            .padding(horizontal = 1),
    ) {
        Text("↑/↓ j/k: scroll • Enter: jump • a: auto-follow", color = TuiColor.BrightBlack)
        if (askChapter != null) {
            Text(
                text = "Chapter '${askChapter.name}': K to skip",
                style = TuiStyle(fg = TuiColor.Black, bg = TuiColor.Yellow, bold = true),
                modifier = KtuiModifier.Empty.fillMaxWidth(),
            )
        }
        when {
            loading -> Text("Loading lyrics…", color = TuiColor.Yellow)
            rows.isEmpty() -> Text("No lyrics for this one. Freestyle it.", color = TuiColor.BrightBlack)
            else -> LazyColumn(
                items = rows,
                selectedIndex = effectiveSelected,
                onSelect = onSelect,
                onActivate = { _, row -> row.startMs?.let(onJumpToMs) },
                focused = focused,
                visibleRows = visibleRows,
                modifier = KtuiModifier.Empty.fillMaxWidth().weight(1f),
            ) { idx, row, selected ->
                val isCurrent = idx == activeIdx && row.startMs != null
                val timePrefix = row.startMs?.let { "[${formatDurationMs(it)}] " }.orEmpty()
                val marker = if (isCurrent) "▶ " else "  "
                val style = when {
                    selected && !autoFollow -> TuiStyle(fg = TuiColor.Black, bg = TuiColor.Cyan, bold = true)
                    isCurrent -> TuiStyle(fg = TuiColor.BrightCyan, bold = true)
                    else -> TuiStyle(fg = TuiColor.White, dim = idx < activeIdx && row.startMs != null)
                }
                Text(
                    text = "$marker$timePrefix${row.text}",
                    style = style,
                    modifier = KtuiModifier.Empty.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
internal fun ExtensionsTabView(
    extensions: List<ManagedExtension>,
    selectedExtId: String?,
    selectedIndex: Int,
    focused: Boolean,
    onSelect: (Int) -> Unit,
    onSelectContent: (ManagedExtension) -> Unit,
) {
    val termHeight = LocalTerminalSize.current.height
    val visibleRows = (termHeight - 10).coerceAtLeast(4)
    Column(
        modifier = KtuiModifier.Empty
            .fillMaxSize()
            .border(TuiBorderStyle.Rounded, color = TuiColor.Cyan, title = "Extensions (${extensions.size})")
            .padding(horizontal = 1),
    ) {
        Text(
            text = "Enter: select • e: enable • r: reload • u: updates • g: UI • l: login • c: CLI • s: settings • P: driver perm",
            color = TuiColor.BrightBlack,
        )
        LazyColumn(
            items = extensions,
            selectedIndex = selectedIndex,
            onSelect = onSelect,
            onActivate = { _, ext -> onSelectContent(ext) },
            focused = focused,
            visibleRows = visibleRows,
            modifier = KtuiModifier.Empty.fillMaxWidth().weight(1f),
        ) { _, ext, selected ->
            val mark = if (ext.id == selectedExtId) "*" else " "
            val cliTag = if (ext.cliCommands.isNotEmpty()) " [CLI:${ext.cliCommands.size}]" else ""
            val uiTag = if (ext.hasCustomSettingsUi()) " [UI]" else ""
            val state = formatExtLoadState(ext.state)
            val row = "$mark ${ext.name} (${ext.id}) v${ext.version} - $state$cliTag$uiTag"
            Text(
                text = row,
                style = if (selected) {
                    TuiStyle(fg = TuiColor.Black, bg = TuiColor.Cyan, bold = true)
                } else if (!ext.enabled) {
                    TuiStyle(fg = TuiColor.BrightBlack)
                } else {
                    TuiStyle(fg = TuiColor.White)
                },
                modifier = KtuiModifier.Empty.fillMaxWidth(),
            )
        }
    }
}

@Composable
internal fun SettingsTabView(
    ctx: CliRuntimeContext,
    outputs: List<CoreAudioOutputDto>,
    selectedOutputId: String?,
    selectedIndex: Int,
    focused: Boolean,
    onSelect: (Int) -> Unit,
    onActivateRow: (Int) -> Unit,
) {
    val termHeight = LocalTerminalSize.current.height
    val visibleRows = (termHeight - 10).coerceAtLeast(4)
    val s = ctx.appSettings
    val rows = buildList {
        add("Stream quality: ${s.streamQuality.label}")
        add("ReplayGain: ${s.replayGainMode.label}")
        add("Protect speakers: ${if (s.replayGainPreventClipping) "ON" else "OFF"}")
        add("Auto-radio: ${if (s.autoStartRadio) "ON" else "OFF"}")
        add("Auto-skip unplayable songs: ${if (s.autoSkipUnplayableTracks) "ON" else "OFF"}")
        add("Keep queue: ${if (s.keepPlayerQueue) "ON" else "OFF"}")
        add("Audio fade: ${if (s.audioFadeSeconds <= 0) "Off" else "${s.audioFadeSeconds}s"}")
        add("Theme: ${s.themeMode.label}")
        add("Tray icon: ${s.trayIconColor.label}")
        add("Native titlebar: ${if (s.nativeTitleBar) "ON" else "OFF"}")
        add("System tray: ${if (ctx.trayActive) "ON" else "OFF"}${if (!ctx.traySupported) " (unsupported)" else ""}")
        add("Output: System default${if (selectedOutputId == null) " *" else ""}")
        for (dev in outputs) {
            val active = if (selectedOutputId == dev.id) " *" else ""
            add("Output: ${dev.name}$active")
        }
    }
    Column(
        modifier = KtuiModifier.Empty
            .fillMaxSize()
            .border(TuiBorderStyle.Rounded, color = TuiColor.Cyan, title = "Settings")
            .padding(horizontal = 1),
    ) {
        Text("Enter: toggle/cycle • T: sleep • Q: quality • : cmd • ? help • q quit", color = TuiColor.BrightBlack)
        LazyColumn(
            items = rows,
            selectedIndex = selectedIndex,
            onSelect = onSelect,
            onActivate = { idx, _ -> onActivateRow(idx) },
            focused = focused,
            visibleRows = visibleRows,
            modifier = KtuiModifier.Empty.fillMaxWidth().weight(1f),
        ) { _, label, selected ->
            val prefix = if (selected) "❯ " else "  "
            Text(
                text = "$prefix$label",
                style = if (selected) {
                    TuiStyle(fg = TuiColor.Black, bg = TuiColor.Cyan, bold = true)
                } else {
                    TuiStyle(fg = TuiColor.White)
                },
                modifier = KtuiModifier.Empty.fillMaxWidth(),
            )
        }
    }
}

@Composable
internal fun NowPlayingFooterBar(
    ctx: CliRuntimeContext,
    frameTick: Int,
) {
    val media = ctx.currentMedia
    val snap = ctx.playback
    val activeQueue = snap.queues.firstOrNull { q -> q.entries.any { it.id == snap.currentEntryId } }
        ?: snap.queues.firstOrNull()
    val volPct = (snap.volume * 100f).roundToInt().coerceIn(0, 100)
    val repeat = activeQueue?.repeatMode ?: RepeatMode.Off.name
    val shuffle = if (activeQueue?.shuffleEnabled == true) "SHUF" else "    "
    val stateIcon = when {
        snap.isLoading -> "…"
        snap.isPlaying -> "▶"
        media != null -> "⏸"
        else -> "■"
    }
    val titleLine = if (media != null) {
        val by = media.artist.takeIf(String::isNotBlank)?.let { " - $it" }.orEmpty()
        val videoHint = if (ctx.isCurrentRealVideo && CliComposeBridge.hasDisplay()) " [VIDEO: v]" else ""
        "$stateIcon ${media.title}$by$videoHint"
    } else {
        "$stateIcon Silence. Pick a track or hit : for commands"
    }

    val audioMeta = snap.activeAudioInfo?.let { a ->
        listOfNotNull(a.codec, a.bitrateBps?.let { "${it / 1000}k" }).joinToString(" ")
    }.orEmpty()

    val dur = ctx.durationMs.coerceAtLeast(0L)
    val pos = ctx.positionMs.coerceIn(0L, if (dur > 0L) dur else Long.MAX_VALUE)
    val fraction = if (dur > 0L) (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f) else 0f
    val timeLabel = "${formatDurationMs(pos)} / ${formatDurationMs(dur)}"
    val spectrum = buildBeatSpectrum(ctx.beatLevel, snap.isPlaying, frameTick)
    val snackbar = ctx.pendingSnackbar

    Column(
        modifier = KtuiModifier.Empty
            .fillMaxWidth()
            .height(5)
            .border(TuiBorderStyle.Rounded, color = TuiColor.BrightBlack, title = "Now Playing")
            .padding(horizontal = 1),
    ) {
        Row(modifier = KtuiModifier.Empty.fillMaxWidth(), gap = 1) {
            Text(
                text = titleLine,
                style = TuiStyle(fg = TuiColor.BrightWhite, bold = true),
                modifier = KtuiModifier.Empty.weight(1f),
            )
            SpectrumBars(levels = spectrum, color = TuiColor.Cyan, modifier = KtuiModifier.Empty.width(8))
            Text(
                text = "$audioMeta  VOL:$volPct%  $shuffle  REP:$repeat".trim(),
                color = TuiColor.BrightBlack,
            )
        }
        ProgressBar(
            progress = if (dur > 0L) fraction else null,
            label = timeLabel,
            pulseOffset = frameTick / 2,
            modifier = KtuiModifier.Empty.fillMaxWidth(),
        )
        if (snackbar != null) {
            Text(
                text = "[${snackbar.extensionId}] ${snackbar.text} | A: ${snackbar.actionLabel ?: "Accept"} • X: Dismiss",
                style = TuiStyle(fg = TuiColor.Black, bg = TuiColor.Yellow, bold = true),
                modifier = KtuiModifier.Empty.fillMaxWidth(),
            )
        } else {
            val status = ctx.statusNotice
                ?: "Space:Play  n/p:Skip  [/]:Seek  -/+:Vol  T:Sleep  Q:Quality  ::Cmd  ?:Help  q:Quit"
            Text(text = status, color = if (ctx.statusNotice != null) TuiColor.Yellow else TuiColor.BrightBlack)
        }
    }
}

@Composable
internal fun SleepTimerModal(
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onActivate: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val options = listOf(
        "Off",
        "15 min",
        "30 min",
        "45 min",
        "60 min",
        "End of track",
    )
    Modal(title = "Sleep Timer", width = 44, height = 11, onDismiss = onDismiss) {
        LazyColumn(
            items = options,
            selectedIndex = selectedIndex,
            onSelect = onSelect,
            onActivate = { idx, _ -> onActivate(idx) },
            focused = true,
            visibleRows = 7,
            modifier = KtuiModifier.Empty.fillMaxSize(),
        ) { _, label, selected ->
            Text(
                text = "${if (selected) "❯ " else "  "}$label",
                style = if (selected) TuiStyle(fg = TuiColor.Black, bg = TuiColor.Cyan, bold = true) else TuiStyle(fg = TuiColor.White),
                modifier = KtuiModifier.Empty.fillMaxWidth(),
            )
        }
    }
}

@Composable
internal fun QualityPickerModal(
    streamables: List<Streamable>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onChooseAuto: () -> Unit,
    onChooseStreamable: (Streamable) -> Unit,
    onDismiss: () -> Unit,
) {
    val labels = listOf("Auto") + streamables.map { s ->
        val parts = listOfNotNull(
            s.label?.takeIf(String::isNotBlank) ?: s.id,
            s.bitrate?.let { "${it}kbps" },
            s.mimeType,
        )
        parts.joinToString(" • ")
    }
    Modal(title = "Stream Quality", width = 56, height = 12, onDismiss = onDismiss) {
        LazyColumn(
            items = labels,
            selectedIndex = selectedIndex,
            onSelect = onSelect,
            onActivate = { idx, _ ->
                if (idx == 0) onChooseAuto()
                else streamables.getOrNull(idx - 1)?.let(onChooseStreamable)
            },
            focused = true,
            visibleRows = 8,
            modifier = KtuiModifier.Empty.fillMaxSize(),
        ) { _, label, selected ->
            Text(
                text = "${if (selected) "❯ " else "  "}$label",
                style = if (selected) TuiStyle(fg = TuiColor.Black, bg = TuiColor.Cyan, bold = true) else TuiStyle(fg = TuiColor.White),
                modifier = KtuiModifier.Empty.fillMaxWidth(),
            )
        }
    }
}

@Composable
internal fun CommandPaletteModal(
    commandInput: String,
    lastOutput: String?,
    onInputChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onDismiss: () -> Unit,
) {
    Modal(
        title = "Command Palette",
        width = 68,
        height = 9,
        onDismiss = onDismiss,
    ) {
        Column(modifier = KtuiModifier.Empty.fillMaxSize(), gap = 1) {
            Row(modifier = KtuiModifier.Empty.fillMaxWidth()) {
                Text(": ", style = TuiStyle(fg = TuiColor.BrightCyan, bold = true))
                TextField(
                    value = commandInput,
                    onValueChange = onInputChange,
                    placeholder = "play jazz | seek +15 | ext echo-offline stats | daemon status",
                    focused = true,
                    onSubmit = onSubmit,
                    onCancel = onDismiss,
                    modifier = KtuiModifier.Empty.weight(1f),
                )
            }
            Divider()
            Text(
                text = lastOutput ?: "Enter: run • Esc: close",
                color = TuiColor.BrightBlack,
                maxLines = 3,
                wrap = true,
            )
        }
    }
}

@Composable
internal fun HelpShortcutsModal(onDismiss: () -> Unit) {
    Modal(
        title = "Shortcuts",
        width = 64,
        height = 18,
        onDismiss = onDismiss,
    ) {
        Column(modifier = KtuiModifier.Empty.fillMaxSize()) {
            Text("1..7          Tabs (Home/Lib/Search/Queue/Lyrics/Ext/Settings)")
            Text("↑/↓ or j/k    Move              Enter: Open / Play")
            Text("P / Backspace Play directly / Back")
            Text("Tab / L       Sub-tabs / Load more")
            Text("Space         Play / Pause      n / p: Next / Prev")
            Text("[ / ]         Seek -5s / +5s    - / +: Vol -5% / +5%")
            Text("m / s / R     Mute / Shuffle / Repeat")
            Text("T / Q         Sleep timer / Stream quality")
            Text("v             Pop out video window")
            Text("a / K         Lyrics auto-follow / Skip chapter")
            Text("A / X         Accept / Dismiss notice action")
            Text("/             Search")
            Text(": or Ctrl+P   Command palette")
            Text("q or Ctrl+C   Quit")
            Text("Esc to close", color = TuiColor.Cyan)
        }
    }
}

internal fun extractLyricRows(lyrics: Lyrics): List<TuiLyricRow> = when (val content = lyrics.content) {
    is Lyrics.Simple -> content.text.lines().map { TuiLyricRow(null, it) }
    is Lyrics.Line -> content.lines.map { TuiLyricRow(it.startMs, it.text) }
    is Lyrics.Word -> content.lines.map { line ->
        TuiLyricRow(line.startMs, line.tokens.joinToString("") { it.text + it.trailingSpace })
    }
    null -> emptyList()
}

private fun buildBeatSpectrum(beatLevel: Float, playing: Boolean, tick: Int): List<Float> {
    if (!playing) return List(8) { 0f }
    val amp = beatLevel.coerceIn(0.15f, 1f)
    return List(8) { idx ->
        val wave = (sin((tick * 0.35 + idx * 0.85)) * 0.5 + 0.5).toFloat()
        (amp * (0.35f + 0.65f * wave)).coerceIn(0.05f, 1f)
    }
}
