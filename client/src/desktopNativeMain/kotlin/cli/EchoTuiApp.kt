package dev.brahmkshatriya.echo.app.cli

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import dev.brahmkshatriya.echo.app.extensions.EchoExtensionHandle
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.playback.RepeatMode
import dev.brahmkshatriya.echo.app.settings.AppThemeMode
import dev.brahmkshatriya.echo.app.settings.ReplayGainMode
import dev.brahmkshatriya.echo.app.settings.StreamQualityPreference
import dev.brahmkshatriya.echo.app.settings.TrayIconColor
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.formatLyricsAttribution
import dev.brahmkshatriya.echo.core.CoreAudioOutputDto
import dev.brahmkshatriya.echo.models.Album
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.Chapter
import dev.brahmkshatriya.echo.models.MediaItem
import dev.brahmkshatriya.echo.models.Playlist
import dev.brahmkshatriya.echo.models.QuickSearchItem
import dev.brahmkshatriya.echo.models.Radio
import dev.brahmkshatriya.echo.models.SkipBehavior
import dev.brahmkshatriya.echo.models.Streamable
import dev.brahmkshatriya.echo.models.Tab
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import dev.brahmkshatriya.ktui.compose.Box
import dev.brahmkshatriya.ktui.compose.Column
import dev.brahmkshatriya.ktui.compose.KtuiModifier
import dev.brahmkshatriya.ktui.compose.LocalKtuiExit
import dev.brahmkshatriya.ktui.compose.runKtuiApplication
import dev.brahmkshatriya.ktui.input.TuiEvent
import dev.brahmkshatriya.ktui.input.TuiKey
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private data class TuiInteractiveCliAction(
    val args: List<String>,
)

internal data class TuiDrillPage(
    val title: String,
    val extId: String,
    val items: List<TuiBrowseEntry>,
    val nextCursor: String? = null,
    val selectedIndex: Int = 0,
    val loadMore: (suspend (String) -> Pair<List<TuiBrowseEntry>, String?>)? = null,
)

private class EchoTuiSessionModel {
    var activeTab by mutableStateOf(EchoTuiTab.Home)

    var homeTabs by mutableStateOf<List<Tab>>(emptyList())
    var homeTabIndex by mutableIntStateOf(0)
    var homeItems by mutableStateOf<List<TuiBrowseEntry>>(emptyList())
    var homeNextCursor by mutableStateOf<String?>(null)
    var homeSelection by mutableIntStateOf(0)

    var libraryTabs by mutableStateOf<List<Tab>>(emptyList())
    var libraryTabIndex by mutableIntStateOf(0)
    var libraryItems by mutableStateOf<List<TuiBrowseEntry>>(emptyList())
    var libraryNextCursor by mutableStateOf<String?>(null)
    var librarySelection by mutableIntStateOf(0)

    var searchQuery by mutableStateOf("")
    var editingSearch by mutableStateOf(false)
    var searchTabs by mutableStateOf<List<Tab>>(emptyList())
    var searchTabIndex by mutableIntStateOf(0)
    var searchSuggestions by mutableStateOf<List<QuickSearchItem>>(emptyList())
    var searchItems by mutableStateOf<List<TuiBrowseEntry>>(emptyList())
    var searchNextCursor by mutableStateOf<String?>(null)
    var searchSelection by mutableIntStateOf(0)

    var drillStack by mutableStateOf<List<TuiDrillPage>>(emptyList())
    var loadingFeed by mutableStateOf(false)

    var queueSelection by mutableIntStateOf(0)
    var extSelection by mutableIntStateOf(0)
    var settingsSelection by mutableIntStateOf(0)

    var lyricsTitle by mutableStateOf<String?>(null)
    var lyricRows by mutableStateOf<List<TuiLyricRow>>(emptyList())
    var lyricsSelection by mutableIntStateOf(0)
    var lyricsAutoFollow by mutableStateOf(true)
    var chapters by mutableStateOf<List<Chapter>>(emptyList())
    var loadingLyrics by mutableStateOf(false)
    var loadedLyricsTrackKey by mutableStateOf<String?>(null)

    var audioOutputs by mutableStateOf<List<CoreAudioOutputDto>>(emptyList())
    var selectedAudioOutputId by mutableStateOf<String?>(null)

    var showCommandPalette by mutableStateOf(false)
    var commandInput by mutableStateOf("")
    var lastCommandOutput by mutableStateOf<String?>(null)
    var showHelp by mutableStateOf(false)
    var showSleepTimerModal by mutableStateOf(false)
    var sleepTimerSelection by mutableIntStateOf(0)
    var showQualityModal by mutableStateOf(false)
    var qualitySelection by mutableIntStateOf(0)
    var frameTick by mutableIntStateOf(0)

    val hasOpenModal: Boolean
        get() = showCommandPalette || showHelp || showSleepTimerModal || showQualityModal
}

internal suspend fun runEchoTui(ctx: CliRuntimeContext) {
    val model = EchoTuiSessionModel()
    ctx.client.setAudioAnalyzerActive(true)
    try {
        while (true) {
            val action = runSingleTuiSession(ctx, model) ?: break
            executeInteractiveCliAction(ctx, action)
        }
    } finally {
        ctx.client.setAudioAnalyzerActive(false)
    }
}

private suspend fun runSingleTuiSession(
    ctx: CliRuntimeContext,
    model: EchoTuiSessionModel,
): TuiInteractiveCliAction? {
    var pendingCli: TuiInteractiveCliAction? = null
    var exitTuiHandle: (() -> Unit)? = null
    val requestCliSuspend: (TuiInteractiveCliAction) -> Unit = { action ->
        pendingCli = action
        exitTuiHandle?.invoke()
    }
    runKtuiApplication(
        backend = ctx.console.backend,
        fps = 20,
        enableMouse = true,
        onGlobalKey = { ev ->
            handleGlobalTuiKey(
                ev = ev,
                ctx = ctx,
                model = model,
                onQuit = { exitTuiHandle?.invoke() },
                onSuspendForCli = requestCliSuspend,
            )
        },
    ) {
        val exitTui = LocalKtuiExit.current
        exitTuiHandle = exitTui
        EchoTuiRootContent(
            ctx = ctx,
            model = model,
            onRequestCliSuspend = requestCliSuspend,
        )
    }
    return pendingCli
}

@Composable
private fun EchoTuiRootContent(
    ctx: CliRuntimeContext,
    model: EchoTuiSessionModel,
    onRequestCliSuspend: (TuiInteractiveCliAction) -> Unit,
) {
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        while (true) {
            delay(100.milliseconds)
            model.frameTick++
        }
    }
    LaunchedEffect(model.activeTab, ctx.extensions.selectedContentExtensionId) {
        model.drillStack = emptyList()
        loadActiveTabData(ctx, model)
    }
    LaunchedEffect(ctx.currentMedia?.id, ctx.currentMedia?.extensionId, model.activeTab) {
        loadTrackLyricsAndChapters(ctx, model)
    }
    LaunchedEffect(model.searchQuery, model.editingSearch) {
        if (model.editingSearch && model.searchQuery.isNotBlank()) {
            delay(180.milliseconds)
            loadSearchSuggestions(ctx, model)
        } else {
            model.searchSuggestions = emptyList()
        }
    }

    val activeExt = ctx.resolveTargetExtension()
    val contentFocused = !model.hasOpenModal && !model.editingSearch

    Column(modifier = KtuiModifier.Empty.fillMaxSize()) {
        EchoTuiHeaderBar(
            activeTab = model.activeTab,
            activeExtName = activeExt?.name ?: "None",
            trayActive = ctx.trayActive,
            onSelectTab = { model.activeTab = it },
        )
        Box(modifier = KtuiModifier.Empty.fillMaxWidth().weight(1f)) {
            EchoTuiTabContent(
                ctx = ctx,
                model = model,
                activeExt = activeExt,
                contentFocused = contentFocused,
                scope = scope,
            )
        }
        NowPlayingFooterBar(ctx = ctx, frameTick = model.frameTick)
        EchoTuiModals(ctx = ctx, model = model, onRequestCliSuspend = onRequestCliSuspend)
    }
}

@Composable
private fun EchoTuiModals(
    ctx: CliRuntimeContext,
    model: EchoTuiSessionModel,
    onRequestCliSuspend: (TuiInteractiveCliAction) -> Unit,
) {
    if (model.showCommandPalette) {
        CommandPaletteModal(
            commandInput = model.commandInput,
            lastOutput = model.lastCommandOutput,
            onInputChange = { model.commandInput = it },
            onSubmit = {
                val tokens = splitCommandTokens(model.commandInput)
                model.commandInput = ""
                model.showCommandPalette = false
                if (tokens.isNotEmpty()) {
                    onRequestCliSuspend(TuiInteractiveCliAction(tokens))
                }
            },
            onDismiss = { model.showCommandPalette = false },
        )
    }
    if (model.showSleepTimerModal) {
        SleepTimerModal(
            selectedIndex = model.sleepTimerSelection,
            onSelect = { model.sleepTimerSelection = it },
            onActivate = { idx ->
                applySleepTimerSelection(ctx, idx)
                model.showSleepTimerModal = false
            },
            onDismiss = { model.showSleepTimerModal = false },
        )
    }
    if (model.showQualityModal) {
        val streamables = ctx.currentMedia?.sourceTrack?.streamables
            ?.filter { it.kind != Streamable.Kind.Subtitle }
            .orEmpty()
        QualityPickerModal(
            streamables = streamables,
            selectedIndex = model.qualitySelection,
            onSelect = { model.qualitySelection = it },
            onChooseAuto = {
                val entryId = ctx.playback.currentEntryId
                if (entryId >= 0) ctx.client.selectAutoQuality(entryId)
                ctx.statusNotice = "Stream quality: Auto"
                model.showQualityModal = false
            },
            onChooseStreamable = { s ->
                val entryId = ctx.playback.currentEntryId
                if (entryId >= 0) ctx.client.selectQuality(entryId, s.id)
                ctx.statusNotice = "Stream quality: ${s.label ?: s.id}"
                model.showQualityModal = false
            },
            onDismiss = { model.showQualityModal = false },
        )
    }
    if (model.showHelp) {
        HelpShortcutsModal(onDismiss = { model.showHelp = false })
    }
}

@Composable
private fun EchoTuiTabContent(
    ctx: CliRuntimeContext,
    model: EchoTuiSessionModel,
    activeExt: ManagedExtension?,
    contentFocused: Boolean,
    scope: CoroutineScope,
) {
    val topDrill = model.drillStack.lastOrNull()
    val inBrowseTab = model.activeTab == EchoTuiTab.Home ||
        model.activeTab == EchoTuiTab.Library ||
        model.activeTab == EchoTuiTab.Search
    if (inBrowseTab && topDrill != null) {
        BrowseEntriesTabView(
            title = "← ${topDrill.title} (Backspace/Esc: back)",
            subTabs = emptyList(),
            selectedSubTabIndex = 0,
            onSelectSubTab = {},
            entries = topDrill.items,
            selectedIndex = topDrill.selectedIndex,
            hasMore = topDrill.nextCursor != null,
            loading = model.loadingFeed,
            hint = "Enter: open/play • P: play directly • Backspace: back",
            focused = contentFocused,
            onSelect = { idx -> updateTopDrillSelection(model, idx) },
            onActivate = { entry -> scope.launch { activateBrowseEntry(ctx, model, topDrill.extId, entry) } },
        )
        return
    }

    val queueEntries = ctx.playback.queues.flatMap { it.entries }
    when (model.activeTab) {
        EchoTuiTab.Home -> BrowseEntriesTabView(
            title = "Home - ${activeExt?.name ?: "No extension"}",
            subTabs = model.homeTabs,
            selectedSubTabIndex = model.homeTabIndex,
            onSelectSubTab = { idx ->
                model.homeTabIndex = idx
                scope.launch { loadHomeTabPage(ctx, model, append = false) }
            },
            entries = model.homeItems,
            selectedIndex = model.homeSelection,
            hasMore = model.homeNextCursor != null,
            loading = model.loadingFeed,
            hint = "Enter: open/play • P: play • Tab: sub-tabs • r: refresh",
            focused = contentFocused,
            onSelect = { model.homeSelection = it },
            onActivate = { entry ->
                val extId = activeExt?.id ?: return@BrowseEntriesTabView
                scope.launch { activateBrowseEntry(ctx, model, extId, entry) }
            },
        )
        EchoTuiTab.Library -> BrowseEntriesTabView(
            title = "Library - ${activeExt?.name ?: "No extension"}",
            subTabs = model.libraryTabs,
            selectedSubTabIndex = model.libraryTabIndex,
            onSelectSubTab = { idx ->
                model.libraryTabIndex = idx
                scope.launch { loadLibraryTabPage(ctx, model, append = false) }
            },
            entries = model.libraryItems,
            selectedIndex = model.librarySelection,
            hasMore = model.libraryNextCursor != null,
            loading = model.loadingFeed,
            hint = "Enter: open/play • P: play • Tab: switch tab • r: refresh",
            focused = contentFocused,
            onSelect = { model.librarySelection = it },
            onActivate = { entry ->
                val extId = activeExt?.id ?: return@BrowseEntriesTabView
                scope.launch { activateBrowseEntry(ctx, model, extId, entry) }
            },
        )
        EchoTuiTab.Search -> SearchTabView(
            query = model.searchQuery,
            editingQuery = model.editingSearch,
            subTabs = model.searchTabs,
            selectedSubTabIndex = model.searchTabIndex,
            onSelectSubTab = { idx ->
                model.searchTabIndex = idx
                scope.launch { loadSearchTabPage(ctx, model, append = false) }
            },
            suggestions = model.searchSuggestions,
            results = model.searchItems,
            selectedIndex = model.searchSelection,
            hasMore = model.searchNextCursor != null,
            loading = model.loadingFeed,
            onQueryChange = { model.searchQuery = it },
            onSubmitQuery = {
                model.editingSearch = false
                model.searchSuggestions = emptyList()
                scope.launch { runTuiSearch(ctx, model) }
            },
            onCancelEdit = {
                model.editingSearch = false
                model.searchSuggestions = emptyList()
            },
            onSelectResult = { model.searchSelection = it },
            onActivateResult = { entry ->
                val extId = activeExt?.id ?: return@SearchTabView
                scope.launch { activateBrowseEntry(ctx, model, extId, entry) }
            },
        )
        EchoTuiTab.Queue -> QueueTabView(
            entries = queueEntries,
            currentEntryId = ctx.playback.currentEntryId,
            selectedIndex = model.queueSelection,
            sleepTimerLabel = formatSleepTimerLabel(ctx),
            focused = contentFocused,
            onSelect = { model.queueSelection = it },
            onActivate = { entry -> ctx.client.selectEntry(entry.id) },
        )
        EchoTuiTab.Lyrics -> LyricsTabView(
            providerTitle = model.lyricsTitle,
            rows = model.lyricRows,
            chapters = model.chapters,
            positionMs = ctx.positionMs,
            selectedIndex = model.lyricsSelection,
            autoFollow = model.lyricsAutoFollow,
            loading = model.loadingLyrics,
            focused = contentFocused,
            onSelect = { idx ->
                model.lyricsAutoFollow = false
                model.lyricsSelection = idx
            },
            onJumpToMs = { targetMs ->
                val id = ctx.playback.currentEntryId
                if (id >= 0) ctx.client.seekTo(id, targetMs.toFloat())
            },
        )
        EchoTuiTab.Extensions -> ExtensionsTabView(
            extensions = ctx.extensions.extensions,
            selectedExtId = ctx.extensions.selectedContentExtensionId,
            selectedIndex = model.extSelection,
            focused = contentFocused,
            onSelect = { model.extSelection = it },
            onSelectContent = { ext ->
                scope.launch {
                    ctx.client.selectContentExtension(ext.id)
                    ctx.statusNotice = "Selected ${ext.name}"
                }
            },
        )
        EchoTuiTab.Settings -> SettingsTabView(
            ctx = ctx,
            outputs = model.audioOutputs,
            selectedOutputId = model.selectedAudioOutputId,
            selectedIndex = model.settingsSelection,
            focused = contentFocused,
            onSelect = { model.settingsSelection = it },
            onActivateRow = { rowIdx ->
                scope.launch { activateSettingsRow(ctx, model, rowIdx) }
            },
        )
    }
}

private suspend fun executeInteractiveCliAction(
    ctx: CliRuntimeContext,
    action: TuiInteractiveCliAction,
) {
    ctx.console.println("")
    EchoCliEntry.dispatchCliSubcommand(ctx, action.args)
    ctx.console.println("")
    ctx.console.prompt("Enter to go back to Echo", default = "")
    ctx.refreshStatusFromCore()
}

private fun handleGlobalTuiKey(
    ev: TuiEvent.Key,
    ctx: CliRuntimeContext,
    model: EchoTuiSessionModel,
    onQuit: () -> Unit,
    onSuspendForCli: (TuiInteractiveCliAction) -> Unit,
): Boolean {
    if (ev.modifiers.ctrl && (ev.key as? TuiKey.Character)?.char?.lowercaseChar() == 'p') {
        model.showCommandPalette = !model.showCommandPalette
        return true
    }
    if (model.hasOpenModal || model.editingSearch || ev.modifiers.ctrl || ev.modifiers.alt) {
        return false
    }
    if ((ev.key == TuiKey.Backspace || ev.key == TuiKey.Escape) && model.drillStack.isNotEmpty()) {
        model.drillStack = model.drillStack.dropLast(1)
        return true
    }
    if (ev.key == TuiKey.Tab || ev.key == TuiKey.BackTab) {
        return cycleCurrentSubTab(ctx, model, forward = ev.key == TuiKey.Tab)
    }
    val ch = (ev.key as? TuiKey.Character)?.char ?: return false

    if (ctx.pendingSnackbar != null) {
        if (ch == 'A') { ctx.resolvePendingSnackbar(actionClicked = true); return true }
        if (ch == 'X') { ctx.resolvePendingSnackbar(actionClicked = false); return true }
    }

    return when (ch) {
        'q' -> { onQuit(); true }
        '1' -> { model.activeTab = EchoTuiTab.Home; true }
        '2' -> { model.activeTab = EchoTuiTab.Library; true }
        '3' -> { model.activeTab = EchoTuiTab.Search; true }
        '4' -> { model.activeTab = EchoTuiTab.Queue; true }
        '5' -> { model.activeTab = EchoTuiTab.Lyrics; true }
        '6' -> { model.activeTab = EchoTuiTab.Extensions; true }
        '7' -> { model.activeTab = EchoTuiTab.Settings; true }
        ' ' -> { ctx.client.togglePlayPause(); true }
        'n' -> { ctx.client.next(); true }
        'p' -> { ctx.client.previous(); true }
        '[' -> { seekRelative(ctx, -5_000L); true }
        ']' -> { seekRelative(ctx, 5_000L); true }
        '-' -> { adjustVolume(ctx, -0.05f); true }
        '+', '=' -> { adjustVolume(ctx, 0.05f); true }
        'm' -> { toggleMute(ctx); true }
        's' -> {
            if (model.activeTab == EchoTuiTab.Extensions) {
                handleTabSpecificShortcut(ch, ctx, model, onSuspendForCli)
            } else {
                toggleShuffle(ctx)
                true
            }
        }
        'R' -> { cycleRepeat(ctx); true }
        'T' -> { model.showSleepTimerModal = true; true }
        'Q' -> {
            if (ctx.currentMedia != null) {
                model.qualitySelection = 0
                model.showQualityModal = true
            } else {
                ctx.statusNotice = "Nothing playing to change quality for."
            }
            true
        }
        '/' -> { model.activeTab = EchoTuiTab.Search; model.editingSearch = true; true }
        ':' -> { model.showCommandPalette = true; true }
        '?' -> { model.showHelp = true; true }
        'v' -> {
            val media = ctx.currentMedia
            if (media != null && ctx.isCurrentRealVideo) {
                val opened = CliComposeBridge.spawnVideoHelper(media.title, ctx.console)
                ctx.statusNotice = if (opened) "Popped out video: '${media.title}'" else "No display for video."
            } else {
                ctx.statusNotice = "No video on this track."
            }
            true
        }
        'K' -> { skipAskChapter(ctx, model); true }
        else -> handleTabSpecificShortcut(ch, ctx, model, onSuspendForCli)
    }
}

private fun cycleCurrentSubTab(
    ctx: CliRuntimeContext,
    model: EchoTuiSessionModel,
    forward: Boolean,
): Boolean {
    if (model.drillStack.isNotEmpty()) return false
    val delta = if (forward) 1 else -1
    return when (model.activeTab) {
        EchoTuiTab.Home -> {
            if (model.homeTabs.size <= 1) return false
            model.homeTabIndex = (model.homeTabIndex + delta + model.homeTabs.size) % model.homeTabs.size
            ctx.scope.launch { loadHomeTabPage(ctx, model, append = false) }
            true
        }
        EchoTuiTab.Library -> {
            if (model.libraryTabs.size <= 1) return false
            model.libraryTabIndex = (model.libraryTabIndex + delta + model.libraryTabs.size) % model.libraryTabs.size
            ctx.scope.launch { loadLibraryTabPage(ctx, model, append = false) }
            true
        }
        EchoTuiTab.Search -> {
            if (model.searchTabs.size <= 1) return false
            model.searchTabIndex = (model.searchTabIndex + delta + model.searchTabs.size) % model.searchTabs.size
            ctx.scope.launch { loadSearchTabPage(ctx, model, append = false) }
            true
        }
        else -> false
    }
}

private fun handleTabSpecificShortcut(
    ch: Char,
    ctx: CliRuntimeContext,
    model: EchoTuiSessionModel,
    onSuspendForCli: (TuiInteractiveCliAction) -> Unit,
): Boolean {
    if (model.activeTab == EchoTuiTab.Lyrics && ch == 'a') {
        model.lyricsAutoFollow = !model.lyricsAutoFollow
        ctx.statusNotice = "Lyrics auto-follow: ${if (model.lyricsAutoFollow) "ON" else "OFF"}"
        return true
    }
    if (model.activeTab == EchoTuiTab.Queue) {
        return handleQueueShortcut(ch, ctx, model)
    }
    if (model.activeTab == EchoTuiTab.Extensions) {
        val ext = ctx.extensions.extensions.getOrNull(model.extSelection) ?: return false
        return handleExtensionTabShortcut(ch, ctx, ext, onSuspendForCli)
    }
    val inBrowse = model.activeTab == EchoTuiTab.Home ||
        model.activeTab == EchoTuiTab.Library ||
        model.activeTab == EchoTuiTab.Search
    if (inBrowse) {
        return handleBrowseShortcut(ch, ctx, model)
    }
    return false
}

private fun handleQueueShortcut(
    ch: Char,
    ctx: CliRuntimeContext,
    model: EchoTuiSessionModel,
): Boolean {
    val entries = ctx.playback.queues.flatMap { it.entries }
    return when (ch) {
        'c' -> { ctx.client.clearQueue(); ctx.statusNotice = "Queue cleared"; true }
        'r' -> {
            val media = ctx.currentMedia
            val extId = media?.extensionId
            val track = media?.sourceTrack
            if (extId != null && track != null) {
                ctx.scope.launch { ctx.client.startRadio(extId, track, null, shuffle = false) }
                ctx.statusNotice = "Starting radio…"
            }
            true
        }
        'U' -> {
            val idx = model.queueSelection
            val entry = entries.getOrNull(idx) ?: return true
            if (idx > 0) {
                ctx.client.moveQueueEntry(entry.id, idx - 1)
                model.queueSelection = idx - 1
            }
            true
        }
        'D' -> {
            val idx = model.queueSelection
            val entry = entries.getOrNull(idx) ?: return true
            if (idx < entries.lastIndex) {
                ctx.client.moveQueueEntry(entry.id, idx + 1)
                model.queueSelection = idx + 1
            }
            true
        }
        else -> false
    }
}

private fun handleBrowseShortcut(
    ch: Char,
    ctx: CliRuntimeContext,
    model: EchoTuiSessionModel,
): Boolean = when (ch) {
    'r' -> {
        if (model.activeTab == EchoTuiTab.Home || model.activeTab == EchoTuiTab.Library) {
            model.drillStack = emptyList()
            ctx.scope.launch { loadActiveTabData(ctx, model) }
            true
        } else {
            false
        }
    }
    'L' -> {
        ctx.scope.launch { loadMoreForCurrentBrowse(ctx, model) }
        true
    }
    'P' -> {
        val extId = model.drillStack.lastOrNull()?.extId ?: ctx.resolveTargetExtension()?.id ?: return false
        val selectedEntry = currentSelectedBrowseEntry(model) as? TuiBrowseEntry.Media ?: return false
        ctx.scope.launch { playTuiItem(ctx, extId, selectedEntry.item) }
        true
    }
    else -> false
}

private fun currentSelectedBrowseEntry(model: EchoTuiSessionModel): TuiBrowseEntry? {
    model.drillStack.lastOrNull()?.let { page ->
        return page.items.getOrNull(page.selectedIndex)
    }
    return when (model.activeTab) {
        EchoTuiTab.Home -> model.homeItems.getOrNull(model.homeSelection)
        EchoTuiTab.Library -> model.libraryItems.getOrNull(model.librarySelection)
        EchoTuiTab.Search -> model.searchItems.getOrNull(model.searchSelection)
        else -> null
    }
}

private fun handleExtensionTabShortcut(
    ch: Char,
    ctx: CliRuntimeContext,
    ext: ManagedExtension,
    onSuspendForCli: (TuiInteractiveCliAction) -> Unit,
): Boolean = when (ch) {
    'e' -> {
        ctx.scope.launch {
            ctx.client.setExtensionEnabled(ext.id, !ext.enabled)
            ctx.statusNotice = "${if (!ext.enabled) "Enabled" else "Disabled"} ${ext.name}"
        }
        true
    }
    'r' -> {
        ctx.scope.launch {
            ctx.client.reloadExtension(ext.id)
            ctx.statusNotice = "Reloaded ${ext.name}"
        }
        true
    }
    'u' -> {
        onSuspendForCli(TuiInteractiveCliAction(listOf("ext", "updates")))
        true
    }
    'g' -> {
        val surfaceId = ext.firstCustomSettingSurfaceId()
        if (surfaceId != null) {
            val opened = CliComposeBridge.spawnDeclarativeUiHelper(
                extension = ext,
                surfaceId = surfaceId,
                title = "${ext.name} - Settings",
                console = ctx.console,
            )
            ctx.statusNotice = if (opened) "Opened ${ext.name} UI" else "No display for ${ext.name}'s UI."
        } else {
            ctx.statusNotice = "${ext.name} has no custom UI."
        }
        true
    }
    'l' -> {
        onSuspendForCli(TuiInteractiveCliAction(listOf("auth", "login", ext.id)))
        true
    }
    'c' -> {
        onSuspendForCli(TuiInteractiveCliAction(listOf("ext", ext.id, "help")))
        true
    }
    's' -> {
        onSuspendForCli(TuiInteractiveCliAction(listOf("ext", "settings", ext.id, "list")))
        true
    }
    'P' -> {
        ctx.scope.launch {
            val next = ext.permissionPolicy.copy(nativeDriver = !ext.permissionPolicy.nativeDriver)
            ctx.client.updatePermissionPolicy(ext.id, next)
            ctx.statusNotice = "${ext.name} nativeDriver=${next.nativeDriver}"
        }
        true
    }
    else -> false
}

private suspend fun activateBrowseEntry(
    ctx: CliRuntimeContext,
    model: EchoTuiSessionModel,
    extId: String,
    entry: TuiBrowseEntry,
) {
    val ext = ctx.extensions.get(extId) ?: return
    val handle = ext.handle ?: return
    when (entry) {
        is TuiBrowseEntry.FeedLink -> openFeedLinkDrillPage(model, extId, handle, entry)
        is TuiBrowseEntry.Media -> activateMediaEntry(ctx, model, extId, handle, entry.item)
        is TuiBrowseEntry.CustomBlock -> openCustomBrowseBlock(ctx, ext, entry)
    }
}

private fun openCustomBrowseBlock(
    ctx: CliRuntimeContext,
    ext: ManagedExtension,
    entry: TuiBrowseEntry.CustomBlock,
) {
    val surfaceId = entry.surfaceId
    if (surfaceId == null) {
        ctx.statusNotice = entry.label
        return
    }
    val opened = CliComposeBridge.spawnDeclarativeUiHelper(
        extension = ext,
        surfaceId = surfaceId,
        title = "${ext.name} - ${entry.title}",
        console = ctx.console,
    )
    ctx.statusNotice = if (opened) {
        "Opened ${ext.name} UI"
    } else {
        "No display for ${ext.name}'s UI."
    }
}

private suspend fun openFeedLinkDrillPage(
    model: EchoTuiSessionModel,
    extId: String,
    handle: EchoExtensionHandle,
    entry: TuiBrowseEntry.FeedLink,
) {
    model.loadingFeed = true
    val page = runCatchingNonCancellation { handle.loadFeed(entry.ref, null, null) }.getOrNull()
    model.loadingFeed = false
    val items = page?.let { extractBrowseEntries(it.items) }.orEmpty()
    model.drillStack = model.drillStack + TuiDrillPage(
        title = entry.ref.title ?: entry.title,
        extId = extId,
        items = items,
        nextCursor = page?.nextCursor,
        loadMore = { cursor ->
            val next = runCatchingNonCancellation { handle.loadFeed(entry.ref, null, cursor) }.getOrNull()
            next?.let { extractBrowseEntries(it.items) }.orEmpty() to next?.nextCursor
        },
    )
}

private suspend fun activateMediaEntry(
    ctx: CliRuntimeContext,
    model: EchoTuiSessionModel,
    extId: String,
    handle: EchoExtensionHandle,
    item: MediaItem,
) {
    when (item) {
        is Track, is Radio -> playTuiItem(ctx, extId, item)
        is Album -> openAlbumDrillPage(ctx, model, extId, handle, item)
        is Playlist -> openPlaylistDrillPage(ctx, model, extId, handle, item)
        is Artist -> openArtistDrillPage(ctx, model, extId, handle, item)
    }
}

private suspend fun openAlbumDrillPage(
    ctx: CliRuntimeContext,
    model: EchoTuiSessionModel,
    extId: String,
    handle: EchoExtensionHandle,
    album: Album,
) {
    model.loadingFeed = true
    val page = runCatchingNonCancellation { handle.loadAlbumTracks(album, null) }.getOrNull()
    model.loadingFeed = false
    val items = page?.items?.map { TuiBrowseEntry.Media(it) }.orEmpty()
    if (items.isEmpty()) {
        playTuiItem(ctx, extId, album)
        return
    }
    model.drillStack = model.drillStack + TuiDrillPage(
        title = "Album: ${album.title}",
        extId = extId,
        items = items,
        nextCursor = page?.nextCursor,
        loadMore = { cursor ->
            val next = runCatchingNonCancellation { handle.loadAlbumTracks(album, cursor) }.getOrNull()
            next?.items?.map { TuiBrowseEntry.Media(it) }.orEmpty() to next?.nextCursor
        },
    )
}

private suspend fun openPlaylistDrillPage(
    ctx: CliRuntimeContext,
    model: EchoTuiSessionModel,
    extId: String,
    handle: EchoExtensionHandle,
    playlist: Playlist,
) {
    model.loadingFeed = true
    val page = runCatchingNonCancellation { handle.loadPlaylistTracks(playlist, null) }.getOrNull()
    model.loadingFeed = false
    val items = page?.items?.map { TuiBrowseEntry.Media(it) }.orEmpty()
    if (items.isEmpty()) {
        playTuiItem(ctx, extId, playlist)
        return
    }
    model.drillStack = model.drillStack + TuiDrillPage(
        title = "Playlist: ${playlist.title}",
        extId = extId,
        items = items,
        nextCursor = page?.nextCursor,
        loadMore = { cursor ->
            val next = runCatchingNonCancellation { handle.loadPlaylistTracks(playlist, cursor) }.getOrNull()
            next?.items?.map { TuiBrowseEntry.Media(it) }.orEmpty() to next?.nextCursor
        },
    )
}

private suspend fun openArtistDrillPage(
    ctx: CliRuntimeContext,
    model: EchoTuiSessionModel,
    extId: String,
    handle: EchoExtensionHandle,
    artist: Artist,
) {
    model.loadingFeed = true
    val page = runCatchingNonCancellation { handle.loadArtistFeed(artist, null, null) }.getOrNull()
    model.loadingFeed = false
    val items = page?.let { extractBrowseEntries(it.items) }.orEmpty()
    if (items.isEmpty()) {
        playTuiItem(ctx, extId, artist)
        return
    }
    model.drillStack = model.drillStack + TuiDrillPage(
        title = "Artist: ${artist.name}",
        extId = extId,
        items = items,
        nextCursor = page?.nextCursor,
        loadMore = { cursor ->
            val next = runCatchingNonCancellation { handle.loadArtistFeed(artist, null, cursor) }.getOrNull()
            next?.let { extractBrowseEntries(it.items) }.orEmpty() to next?.nextCursor
        },
    )
}

private suspend fun loadMoreForCurrentBrowse(ctx: CliRuntimeContext, model: EchoTuiSessionModel) {
    val topDrill = model.drillStack.lastOrNull()
    if (topDrill != null) {
        val cursor = topDrill.nextCursor ?: return
        val loader = topDrill.loadMore ?: return
        model.loadingFeed = true
        val (extra, next) = loader(cursor)
        model.loadingFeed = false
        val updated = topDrill.copy(items = topDrill.items + extra, nextCursor = next)
        model.drillStack = model.drillStack.dropLast(1) + updated
        return
    }
    when (model.activeTab) {
        EchoTuiTab.Home -> if (model.homeNextCursor != null) loadHomeTabPage(ctx, model, append = true)
        EchoTuiTab.Library -> if (model.libraryNextCursor != null) loadLibraryTabPage(ctx, model, append = true)
        EchoTuiTab.Search -> if (model.searchNextCursor != null) loadSearchTabPage(ctx, model, append = true)
        else -> Unit
    }
}

private fun updateTopDrillSelection(model: EchoTuiSessionModel, index: Int) {
    val top = model.drillStack.lastOrNull() ?: return
    model.drillStack = model.drillStack.dropLast(1) + top.copy(selectedIndex = index)
}

private suspend fun loadActiveTabData(ctx: CliRuntimeContext, model: EchoTuiSessionModel) {
    when (model.activeTab) {
        EchoTuiTab.Home -> {
            val ext = ctx.resolveTargetExtension()
            val handle = ext?.handle ?: return
            if (Capability.HomeFeed !in ext.capabilities) {
                model.homeTabs = emptyList()
                model.homeItems = emptyList()
                model.homeNextCursor = null
                return
            }
            model.homeTabs = runCatchingNonCancellation { handle.homeTabs() }.getOrDefault(emptyList())
            model.homeTabIndex = 0
            loadHomeTabPage(ctx, model, append = false)
        }
        EchoTuiTab.Library -> {
            val ext = ctx.resolveTargetExtension()
            val handle = ext?.handle ?: return
            if (Capability.LibraryFeed !in ext.capabilities) {
                model.libraryTabs = emptyList()
                model.libraryItems = emptyList()
                model.libraryNextCursor = null
                return
            }
            model.libraryTabs = runCatchingNonCancellation { handle.libraryTabs() }.getOrDefault(emptyList())
            model.libraryTabIndex = 0
            loadLibraryTabPage(ctx, model, append = false)
        }
        EchoTuiTab.Settings -> {
            val res = runCatchingNonCancellation { ctx.client.listAudioOutputs() }.getOrNull()
            if (res != null) {
                model.audioOutputs = res.outputs
                model.selectedAudioOutputId = res.selectedId
            }
        }
        else -> Unit
    }
}

private suspend fun loadHomeTabPage(ctx: CliRuntimeContext, model: EchoTuiSessionModel, append: Boolean) {
    val handle = ctx.resolveTargetExtension()?.handle ?: return
    val tab = model.homeTabs.getOrNull(model.homeTabIndex)
    val cursor = if (append) model.homeNextCursor else null
    model.loadingFeed = true
    val page = runCatchingNonCancellation { handle.homePage(tab, cursor) }.getOrNull()
    val entries = page?.let { extractBrowseEntries(it.items) }.orEmpty()
    model.homeItems = if (append) model.homeItems + entries else entries
    model.homeNextCursor = page?.nextCursor
    if (!append) model.homeSelection = 0
    model.loadingFeed = false
}

private suspend fun loadLibraryTabPage(ctx: CliRuntimeContext, model: EchoTuiSessionModel, append: Boolean) {
    val handle = ctx.resolveTargetExtension()?.handle ?: return
    val tab = model.libraryTabs.getOrNull(model.libraryTabIndex)
    val cursor = if (append) model.libraryNextCursor else null
    model.loadingFeed = true
    val page = runCatchingNonCancellation { handle.libraryPage(tab, cursor) }.getOrNull()
    val entries = page?.let { extractBrowseEntries(it.items) }.orEmpty()
    model.libraryItems = if (append) model.libraryItems + entries else entries
    model.libraryNextCursor = page?.nextCursor
    if (!append) model.librarySelection = 0
    model.loadingFeed = false
}

private suspend fun loadSearchSuggestions(ctx: CliRuntimeContext, model: EchoTuiSessionModel) {
    val ext = ctx.resolveTargetExtension()
    val handle = ext?.handle ?: return
    if (Capability.QuickSearch !in ext.capabilities) return
    model.searchSuggestions = runCatchingNonCancellation {
        handle.quickSearch(model.searchQuery.trim())
    }.getOrDefault(emptyList())
}

private suspend fun runTuiSearch(ctx: CliRuntimeContext, model: EchoTuiSessionModel) {
    val q = model.searchQuery.trim()
    if (q.isEmpty()) return
    val ext = ctx.resolveTargetExtension()
    val handle = ext?.handle ?: return
    if (Capability.SearchFeed !in ext.capabilities) return
    model.searchTabs = runCatchingNonCancellation { handle.searchTabs(q) }.getOrDefault(emptyList())
    model.searchTabIndex = 0
    loadSearchTabPage(ctx, model, append = false)
}

private suspend fun loadSearchTabPage(ctx: CliRuntimeContext, model: EchoTuiSessionModel, append: Boolean) {
    val q = model.searchQuery.trim()
    if (q.isEmpty()) return
    val handle = ctx.resolveTargetExtension()?.handle ?: return
    val tab = model.searchTabs.getOrNull(model.searchTabIndex)
    val cursor = if (append) model.searchNextCursor else null
    model.loadingFeed = true
    val page = runCatchingNonCancellation { handle.searchResults(q, tab, cursor) }.getOrNull()
    val entries = page?.let { extractBrowseEntries(it.items) }.orEmpty()
    model.searchItems = if (append) model.searchItems + entries else entries
    model.searchNextCursor = page?.nextCursor
    if (!append) model.searchSelection = 0
    model.loadingFeed = false
}

private suspend fun loadTrackLyricsAndChapters(ctx: CliRuntimeContext, model: EchoTuiSessionModel) {
    val media = ctx.currentMedia
    val track = media?.sourceTrack
    val trackKey = media?.let { "${it.extensionId}:${it.id}" }
    if (track == null || trackKey == null) {
        model.lyricRows = emptyList()
        model.chapters = emptyList()
        model.lyricsTitle = null
        model.loadedLyricsTrackKey = null
        return
    }
    if (model.loadedLyricsTrackKey == trackKey) return
    model.loadedLyricsTrackKey = trackKey
    model.lyricsAutoFollow = true
    model.loadingLyrics = true
    val extHandle = media.extensionId?.let { ctx.extensions.get(it)?.handle }
    model.chapters = if (extHandle != null && Capability.TrackChapters in extHandle.capabilities) {
        runCatchingNonCancellation { extHandle.loadTrackChapters(track) }.getOrDefault(emptyList())
    } else {
        emptyList()
    }
    val found = fetchFirstLyricsForTrack(ctx, track)
    if (found != null) {
        val attribution = formatLyricsAttribution(found.second.source, found.first)
        model.lyricsTitle = "${found.second.title} ($attribution)"
        model.lyricRows = extractLyricRows(found.second)
    } else {
        model.lyricsTitle = track.title
        model.lyricRows = emptyList()
    }
    model.loadingLyrics = false
}

private suspend fun playTuiItem(ctx: CliRuntimeContext, extId: String, item: MediaItem) {
    ctx.statusNotice = "Playing ${mediaItemLabel(item)}…"
    ctx.client.playMediaItem(extId, item, shuffle = false).fold(
        onSuccess = { ctx.statusNotice = null },
        onFailure = { err -> ctx.statusNotice = "Play failed: ${err.message ?: err}" },
    )
}

private fun applySleepTimerSelection(ctx: CliRuntimeContext, idx: Int) {
    when (idx) {
        0 -> { ctx.client.cancelSleepTimer(); ctx.statusNotice = "Sleep timer off" }
        1 -> { ctx.client.setSleepTimerDuration(15 * 60_000L); ctx.statusNotice = "Sleep: 15 min" }
        2 -> { ctx.client.setSleepTimerDuration(30 * 60_000L); ctx.statusNotice = "Sleep: 30 min" }
        3 -> { ctx.client.setSleepTimerDuration(45 * 60_000L); ctx.statusNotice = "Sleep: 45 min" }
        4 -> { ctx.client.setSleepTimerDuration(60 * 60_000L); ctx.statusNotice = "Sleep: 60 min" }
        5 -> { ctx.client.setSleepTimerEndOfTrack(); ctx.statusNotice = "Sleep: end of track" }
    }
}

private fun formatSleepTimerLabel(ctx: CliRuntimeContext): String? {
    val rem = ctx.playback.sleepTimerRemainingMs
    if (rem > 0L) return formatDurationMs(rem)
    return if (ctx.playback.sleepTimer.kind.equals("EndOfTrack", ignoreCase = true)) "End of track" else null
}

private suspend fun activateSettingsRow(ctx: CliRuntimeContext, model: EchoTuiSessionModel, idx: Int) {
    val current = ctx.appSettings
    when (idx) {
        0 -> {
            val all = StreamQualityPreference.entries
            ctx.client.updateAppSettings(current.copy(streamQuality = all[(current.streamQuality.ordinal + 1) % all.size]))
        }
        1 -> {
            val all = ReplayGainMode.entries
            ctx.client.updateAppSettings(current.copy(replayGainMode = all[(current.replayGainMode.ordinal + 1) % all.size]))
        }
        2 -> ctx.client.updateAppSettings(current.copy(replayGainPreventClipping = !current.replayGainPreventClipping))
        3 -> ctx.client.updateAppSettings(current.copy(autoStartRadio = !current.autoStartRadio))
        4 -> ctx.client.updateAppSettings(current.copy(autoSkipUnplayableTracks = !current.autoSkipUnplayableTracks))
        5 -> ctx.client.updateAppSettings(current.copy(keepPlayerQueue = !current.keepPlayerQueue))
        6 -> {
            val steps = listOf(0, 2, 4, 6, 8, 10)
            val next = steps.firstOrNull { it > current.audioFadeSeconds } ?: steps.first()
            ctx.client.updateAppSettings(current.copy(audioFadeSeconds = next).sanitized())
        }
        7 -> {
            val all = AppThemeMode.entries
            ctx.client.updateAppSettings(current.copy(themeMode = all[(current.themeMode.ordinal + 1) % all.size]))
        }
        8 -> {
            val all = TrayIconColor.entries
            ctx.client.updateAppSettings(current.copy(trayIconColor = all[(current.trayIconColor.ordinal + 1) % all.size]))
        }
        9 -> ctx.client.updateAppSettings(current.copy(nativeTitleBar = !current.nativeTitleBar))
        10 -> {
            val nextWant = !ctx.trayActive
            val active = ctx.client.setTrayEnabled(nextWant)
            ctx.trayActive = active
            ctx.explicitTrayOverride = nextWant
            ctx.statusNotice = "Tray ${if (active) "on" else "off"}"
        }
        11 -> {
            ctx.client.selectAudioOutput(null)
            model.selectedAudioOutputId = null
            ctx.statusNotice = "Output: system default"
        }
        else -> {
            val dev = model.audioOutputs.getOrNull(idx - 12) ?: return
            ctx.client.selectAudioOutput(dev.id)
            model.selectedAudioOutputId = dev.id
            ctx.statusNotice = "Output: ${dev.name}"
        }
    }
}

private fun seekRelative(ctx: CliRuntimeContext, deltaMs: Long) {
    val id = ctx.playback.currentEntryId
    if (id < 0) return
    val max = ctx.durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE
    val next = (ctx.positionMs + deltaMs).coerceIn(0L, max)
    ctx.client.seekTo(id, next.toFloat())
}

private fun adjustVolume(ctx: CliRuntimeContext, delta: Float) {
    val next = (ctx.playback.volume + delta).coerceIn(0f, 1f)
    ctx.client.setVolume(next)
}

private fun toggleMute(ctx: CliRuntimeContext) {
    val muted = ctx.playback.volume <= 0.001f
    val next = if (muted) ctx.playback.lastAudibleVolume.coerceIn(0.1f, 1f) else 0f
    ctx.client.setVolume(next)
}

private fun toggleShuffle(ctx: CliRuntimeContext) {
    val cur = ctx.playback.queues.firstOrNull { q ->
        q.entries.any { it.id == ctx.playback.currentEntryId }
    }?.shuffleEnabled == true
    ctx.client.setShuffle(!cur, ctx.playback.currentEntryId)
}

private fun cycleRepeat(ctx: CliRuntimeContext) {
    val curName = ctx.playback.queues.firstOrNull()?.repeatMode
    val cur = RepeatMode.entries.firstOrNull { it.name == curName } ?: RepeatMode.Off
    val next = RepeatMode.entries[(cur.ordinal + 1) % RepeatMode.entries.size]
    ctx.client.setRepeatMode(next)
}

private fun skipAskChapter(ctx: CliRuntimeContext, model: EchoTuiSessionModel) {
    val pos = ctx.positionMs
    val ch = model.chapters.firstOrNull { c ->
        c.skip == SkipBehavior.Ask && pos >= c.startMs && (c.endMs == null || pos < c.endMs!!)
    } ?: return
    val targetEnd = ch.endMs ?: return
    val entryId = ctx.playback.currentEntryId
    if (entryId >= 0) {
        ctx.client.seekTo(entryId, targetEnd.toFloat())
        ctx.statusNotice = "Skipped '${ch.name}'"
    }
}

private fun splitCommandTokens(raw: String): List<String> {
    val out = mutableListOf<String>()
    val cur = StringBuilder()
    var inQuotes = false
    for (ch in raw.trim()) {
        when {
            ch == '"' -> inQuotes = !inQuotes
            ch.isWhitespace() && !inQuotes -> {
                if (cur.isNotEmpty()) {
                    out += cur.toString()
                    cur.clear()
                }
            }
            else -> cur.append(ch)
        }
    }
    if (cur.isNotEmpty()) out += cur.toString()
    return out
}
