package dev.brahmkshatriya.echo.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardColors
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CardElevation
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.extensions.ExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.platform.getPlatform
import dev.brahmkshatriya.echo.app.settings.AppSettingsSnapshot
import dev.brahmkshatriya.echo.app.settings.AppSettingsStore
import dev.brahmkshatriya.echo.app.settings.LocalAppSettings
import dev.brahmkshatriya.echo.app.settings.ReplayGainMode
import dev.brahmkshatriya.echo.app.settings.StreamQualityPreference
import dev.brahmkshatriya.echo.app.ui.BlockDesktopUnmountEffect
import dev.brahmkshatriya.echo.app.ui.Extensions
import dev.brahmkshatriya.echo.app.ui.LocalPlaybackComponent
import dev.brahmkshatriya.echo.app.ui.components.EchoSettingRow
import dev.brahmkshatriya.echo.app.ui.components.EchoSliderSettingRow
import dev.brahmkshatriya.echo.app.ui.components.EchoSwitchSettingRow
import dev.brahmkshatriya.echo.app.ui.components.ExtensionIcon
import dev.brahmkshatriya.echo.app.ui.components.LocalCurrentNavKey
import dev.brahmkshatriya.echo.app.ui.components.LocalMainBackStack
import dev.brahmkshatriya.echo.app.ui.components.LocalSnackbarHostState
import dev.brahmkshatriya.echo.app.ui.components.MaterialGroupDefaults
import dev.brahmkshatriya.echo.app.ui.components.materialGroup
import dev.brahmkshatriya.echo.app.ui.components.navigateFrom
import dev.brahmkshatriya.echo.app.ui.isSameAppDestination
import echo.client.generated.resources.ic_chevron_right
import dev.brahmkshatriya.echo.app.ui.extensions.ExtensionSettingsOverlays
import dev.brahmkshatriya.echo.app.ui.extensions.inlineExtensionSettingsSections
import dev.brahmkshatriya.echo.app.ui.extensions.rememberExtensionSettingsHostState
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.kaudiooutput.AudioOutputSelection
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_play_circle
import org.jetbrains.compose.resources.painterResource

@Composable
internal fun SettingsPlayerPage(
    targetKey: String? = null,
    modifier: Modifier = Modifier,
) {
    val settingsStore = LocalAppSettings.current
    val settings = settingsStore?.snapshot ?: AppSettingsSnapshot()
    val extensionComponent = LocalExtensionComponent.current
    val playback = LocalPlaybackComponent.current
    val snackbarHostState = LocalSnackbarHostState.current
    val backStack = LocalMainBackStack.current
    val currentNavKey = LocalCurrentNavKey.current
    val outputState by playback.session.audioOutputs.state.collectAsState()
    val extensionSettingsHost = rememberExtensionSettingsHostState(extensionComponent)
    var playerEngineSheetOpen by remember { mutableStateOf(false) }
    var enablingPlayerExtensionId by remember { mutableStateOf<String?>(null) }
    var qualitySheetOpen by remember { mutableStateOf(false) }
    var replayGainSheetOpen by remember { mutableStateOf(false) }
    var outputSheetOpen by remember { mutableStateOf(false) }
    BlockDesktopUnmountEffect(blocked = enablingPlayerExtensionId != null)

    val openExtensions: () -> Unit = remember(backStack, currentNavKey) {
        {
            backStack?.navigateFrom(
                sourceKey = currentNavKey ?: backStack.lastOrNull(),
                target = Extensions,
                isSameDestination = ::isSameAppDestination,
            )
        }
    }

    val installedPlayerExtensions = remember(extensionComponent.extensions) {
        extensionComponent.extensions.filter { Capability.PlayerEngine in it.capabilities }
    }
    val loadedPlayerExtensions = remember(installedPlayerExtensions) {
        installedPlayerExtensions.filter { it.isLoaded && it.playerEngine != null }
    }
    val activePlayerExtension = remember(
        loadedPlayerExtensions,
        settings.preferredPlayerExtensionId,
    ) {
        val preferredId = settings.preferredPlayerExtensionId
        if (!preferredId.isNullOrBlank()) {
            loadedPlayerExtensions.firstOrNull { it.id == preferredId }
                ?: loadedPlayerExtensions.firstOrNull()
        } else {
            loadedPlayerExtensions.firstOrNull()
        }
    }

    LaunchedEffect(activePlayerExtension?.id) {
        extensionSettingsHost.clearActiveModals()
    }

    val showMessage: (String) -> Unit = remember(extensionComponent, snackbarHostState) {
        { message ->
            extensionComponent.launchOnUiScope {
                snackbarHostState?.currentSnackbarData?.dismiss()
                snackbarHostState?.showSnackbar(message)
            }
        }
    }

    val cardColors = MaterialGroupDefaults.surfaceCardColors()
    val cardElevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    val cardModifier = Modifier.padding(horizontal = MaterialGroupDefaults.HorizontalPadding)
    val isAndroid = remember { getPlatform().name.startsWith("Android") }

    SettingsSubPageScaffold(
        section = AppSettingsSection.Player,
        icon = Res.drawable.ic_play_circle,
        targetKey = targetKey,
        modifier = modifier,
    ) { listState ->
        settingsSectionHeading(listState, "player-engine-header", "Player engine", topSpace = false)
        materialGroup(
            lazyListState = listState,
            roundedCornerRadius = MaterialGroupDefaults.OuterRadius,
            gap = MaterialGroupDefaults.CardGap,
        ) {
            card(
                key = "player-current-engine",
                contentType = "settings-player-engine",
                colors = cardColors,
                elevation = cardElevation,
                modifier = cardModifier,
            ) {
                val enablingName = enablingPlayerExtensionId?.let { id ->
                    installedPlayerExtensions.firstOrNull { it.id == id }?.name
                }
                CurrentPlayerEngineRow(
                    activeExtension = activePlayerExtension,
                    availableCount = installedPlayerExtensions.size,
                    isEnabling = enablingPlayerExtensionId != null,
                    enablingName = enablingName,
                    onClick = { playerEngineSheetOpen = true },
                    onInstallPlayerClick = openExtensions,
                )
            }
        }

        if (activePlayerExtension != null) {
            inlineExtensionSettingsSections(
                listState = listState,
                cardColors = cardColors,
                extension = activePlayerExtension,
                hostState = extensionSettingsHost,
                keyPrefix = "player-engine-ext",
                onMessage = showMessage,
            )
        }

        settingsSectionHeading(listState, "player-playback-header", "Playback", topSpace = true)
        materialGroup(
            lazyListState = listState,
            roundedCornerRadius = MaterialGroupDefaults.OuterRadius,
            gap = MaterialGroupDefaults.CardGap,
        ) {
            card(
                key = "player-stream-quality",
                contentType = "settings-choice",
                colors = cardColors,
                elevation = cardElevation,
                modifier = cardModifier,
            ) {
                EchoSettingRow(
                    title = "Stream quality",
                    value = settings.streamQuality.label,
                    summary = settings.streamQuality.summary,
                    onClick = { qualitySheetOpen = true },
                )
            }
            card(
                key = "player-audio-fade",
                contentType = "settings-slider",
                colors = cardColors,
                elevation = cardElevation,
                modifier = cardModifier,
            ) {
                EchoSliderSettingRow(
                    title = "Audio fade",
                    summary = "Crossfade between tracks",
                    value = settings.audioFadeSeconds.coerceIn(0, 10),
                    min = 0,
                    max = 10,
                    valueLabel = { seconds -> if (seconds <= 0) "Off" else "${seconds}s" },
                    onValueCommit = { seconds ->
                        settingsStore?.update { it.copy(audioFadeSeconds = seconds.coerceIn(0, 10)) }
                    },
                )
            }
        }

        if (outputState.selection == AudioOutputSelection.Direct) {
            settingsSectionHeading(listState, "player-audio-header", "Audio", topSpace = true)
            val selectedOutputName = outputState.devices
                .firstOrNull { it.id == outputState.selectedDeviceId }
                ?.name ?: "System default"
            materialGroup(
                lazyListState = listState,
                roundedCornerRadius = MaterialGroupDefaults.OuterRadius,
            ) {
                card(
                    key = "player-audio-output",
                    contentType = "settings-choice",
                    colors = cardColors,
                    elevation = cardElevation,
                    modifier = cardModifier,
                ) {
                    EchoSettingRow(
                        title = "Audio output",
                        value = selectedOutputName,
                        onClick = { outputSheetOpen = true },
                    )
                }
            }
        }

        settingsPlayerBehaviorGroup(
            listState = listState,
            settings = settings,
            isAndroid = isAndroid,
            cardColors = cardColors,
            cardElevation = cardElevation,
            onKeepQueueChange = { enabled ->
                settingsStore?.update { it.copy(keepPlayerQueue = enabled) }
            },
            onStopPlayerChange = { enabled ->
                settingsStore?.update { it.copy(stopPlayerOnTaskRemoved = enabled) }
            },
            onAutoRadioChange = { enabled ->
                settingsStore?.update { it.copy(autoStartRadio = enabled) }
            },
            onAutoSkipUnplayableChange = { enabled ->
                settingsStore?.update { it.copy(autoSkipUnplayableTracks = enabled) }
            },
        )

        settingsPlayerReplayGainGroup(
            listState = listState,
            settings = settings,
            cardColors = cardColors,
            cardElevation = cardElevation,
            onOpenModeSheet = { replayGainSheetOpen = true },
            onPreampCommit = { db ->
                settingsStore?.update { it.copy(replayGainPreampDb = db.coerceIn(-12, 12)) }
            },
            onFallbackPreampCommit = { db ->
                settingsStore?.update { it.copy(replayGainFallbackPreampDb = db.coerceIn(-12, 12)) }
            },
            onPreventClippingChange = { enabled ->
                settingsStore?.update { it.copy(replayGainPreventClipping = enabled) }
            },
        )
    }

    val clearEnablingId: (String) -> Unit = { id ->
        if (enablingPlayerExtensionId == id) enablingPlayerExtensionId = null
    }
    val handleSelectPlayerExtension: (ManagedExtension) -> Unit = remember(
        settingsStore,
        extensionComponent,
        showMessage,
    ) {
        select@{ chosen ->
            if (enablingPlayerExtensionId != null) return@select
            if (chosen.enabled) {
                settingsStore?.update { it.copy(preferredPlayerExtensionId = chosen.id) }
                return@select
            }
            enablingPlayerExtensionId = chosen.id
            extensionComponent.launchOnUiScope {
                enableAndSelectPlayerExtension(
                    extensionComponent = extensionComponent,
                    settingsStore = settingsStore,
                    chosen = chosen,
                    showMessage = showMessage,
                    onFinished = { clearEnablingId(chosen.id) },
                )
            }
        }
    }

    if (playerEngineSheetOpen) {
        val playerOptions = remember(installedPlayerExtensions) {
            installedPlayerExtensions.map(::toPlayerChoiceOption)
        }
        SettingsChoiceSheet(
            title = "Current player",
            options = playerOptions,
            selected = activePlayerExtension?.id,
            emptyMessage = "No player extensions installed.",
            emptyActionLabel = "Browse extensions",
            onEmptyAction = openExtensions,
            rowMinHeight = 64.dp,
            onDismiss = { playerEngineSheetOpen = false },
            onSelect = { chosenId ->
                val chosen = installedPlayerExtensions.firstOrNull { it.id == chosenId } ?: return@SettingsChoiceSheet
                handleSelectPlayerExtension(chosen)
            },
        )
    }

    ExtensionSettingsOverlays(
        extension = activePlayerExtension,
        hostState = extensionSettingsHost,
        onMessage = showMessage,
    )

    if (qualitySheetOpen) {
        val options = remember {
            StreamQualityPreference.entries.map { pref ->
                SettingsChoiceOption(
                    value = pref,
                    title = pref.label,
                    subtitle = pref.summary,
                )
            }
        }
        SettingsChoiceSheet(
            title = "Stream quality",
            options = options,
            selected = settings.streamQuality,
            onDismiss = { qualitySheetOpen = false },
            onSelect = { pref ->
                settingsStore?.update { it.copy(streamQuality = pref) }
            },
        )
    }

    if (replayGainSheetOpen) {
        val options = remember {
            ReplayGainMode.entries.map { mode ->
                SettingsChoiceOption(
                    value = mode,
                    title = mode.label,
                    subtitle = mode.summary,
                )
            }
        }
        SettingsChoiceSheet(
            title = "ReplayGain",
            options = options,
            selected = settings.replayGainMode,
            onDismiss = { replayGainSheetOpen = false },
            onSelect = { mode ->
                settingsStore?.update { it.copy(replayGainMode = mode) }
            },
        )
    }

    if (outputSheetOpen) {
        val options = buildList {
            add(
                SettingsChoiceOption<String?>(
                    value = null,
                    title = "System default",
                    subtitle = "Follows system output",
                ),
            )
            outputState.devices.forEach { device ->
                add(
                    SettingsChoiceOption<String?>(
                        value = device.id,
                        title = device.name,
                        subtitle = null,
                    ),
                )
            }
        }
        SettingsChoiceSheet(
            title = "Audio output",
            options = options,
            selected = outputState.selectedDeviceId,
            onDismiss = { outputSheetOpen = false },
            onSelect = { id -> playback.session.selectAudioOutput(id) },
        )
    }
}

private fun LazyListScope.settingsPlayerBehaviorGroup(
    listState: LazyListState,
    settings: AppSettingsSnapshot,
    isAndroid: Boolean,
    cardColors: CardColors,
    cardElevation: CardElevation,
    onKeepQueueChange: (Boolean) -> Unit,
    onStopPlayerChange: (Boolean) -> Unit,
    onAutoRadioChange: (Boolean) -> Unit,
    onAutoSkipUnplayableChange: (Boolean) -> Unit,
) {
    val cardModifier = Modifier.padding(horizontal = MaterialGroupDefaults.HorizontalPadding)
    settingsSectionHeading(listState, "player-behavior-header", "Behavior", topSpace = true)
    materialGroup(
        lazyListState = listState,
        roundedCornerRadius = MaterialGroupDefaults.OuterRadius,
        gap = MaterialGroupDefaults.CardGap,
    ) {
        card(
            key = "player-keep-queue",
            contentType = "settings-switch",
            colors = cardColors,
            elevation = cardElevation,
            modifier = cardModifier,
        ) {
            EchoSwitchSettingRow(
                title = "Keep queue",
                summary = "Remember queue on restart",
                checked = settings.keepPlayerQueue,
                onCheckedChange = onKeepQueueChange,
            )
        }
        if (isAndroid) {
            card(
                key = "player-stop-on-remove",
                contentType = "settings-switch",
                colors = cardColors,
                elevation = cardElevation,
                modifier = cardModifier,
            ) {
                EchoSwitchSettingRow(
                    title = "Stop on swipe",
                    summary = "Kill music when swiped from recents",
                    checked = settings.stopPlayerOnTaskRemoved,
                    onCheckedChange = onStopPlayerChange,
                )
            }
        }
        card(
            key = "player-auto-radio",
            contentType = "settings-switch",
            colors = cardColors,
            elevation = cardElevation,
            modifier = cardModifier,
        ) {
            EchoSwitchSettingRow(
                title = "Auto-radio",
                summary = "Queue more tracks before silence wins",
                checked = settings.autoStartRadio,
                onCheckedChange = onAutoRadioChange,
            )
        }
        card(
            key = "player-auto-skip-unplayable",
            contentType = "settings-switch",
            colors = cardColors,
            elevation = cardElevation,
            modifier = cardModifier,
        ) {
            EchoSwitchSettingRow(
                title = "Auto-skip unplayable songs",
                summary = "Skip up to 2 broken songs in a row",
                checked = settings.autoSkipUnplayableTracks,
                onCheckedChange = onAutoSkipUnplayableChange,
            )
        }
    }
}

private fun LazyListScope.settingsPlayerReplayGainGroup(
    listState: LazyListState,
    settings: AppSettingsSnapshot,
    cardColors: CardColors,
    cardElevation: CardElevation,
    onOpenModeSheet: () -> Unit,
    onPreampCommit: (Int) -> Unit,
    onFallbackPreampCommit: (Int) -> Unit,
    onPreventClippingChange: (Boolean) -> Unit,
) {
    val cardModifier = Modifier.padding(horizontal = MaterialGroupDefaults.HorizontalPadding)
    settingsSectionHeading(listState, "player-loudness-header", "Loudness", topSpace = true)
    materialGroup(
        lazyListState = listState,
        roundedCornerRadius = MaterialGroupDefaults.OuterRadius,
        gap = MaterialGroupDefaults.CardGap,
    ) {
        card(
            key = "player-replay-gain-mode",
            contentType = "settings-choice",
            colors = cardColors,
            elevation = cardElevation,
            modifier = cardModifier,
        ) {
            EchoSettingRow(
                title = "ReplayGain",
                value = settings.replayGainMode.label,
                summary = settings.replayGainMode.summary,
                onClick = onOpenModeSheet,
            )
        }
        if (settings.replayGainMode != ReplayGainMode.Off) {
            card(
                key = "player-replay-gain-preamp",
                contentType = "settings-slider",
                colors = cardColors,
                elevation = cardElevation,
                modifier = cardModifier,
            ) {
                EchoSliderSettingRow(
                    title = "Preamp",
                    summary = "Extra gain for tagged tracks",
                    value = settings.replayGainPreampDb.coerceIn(-12, 12),
                    min = -12,
                    max = 12,
                    valueLabel = ::formatDbLabel,
                    onValueCommit = onPreampCommit,
                )
            }
            card(
                key = "player-replay-gain-fallback-preamp",
                contentType = "settings-slider",
                colors = cardColors,
                elevation = cardElevation,
                modifier = cardModifier,
            ) {
                EchoSliderSettingRow(
                    title = "Untagged preamp",
                    summary = "Gain for tracks without tags",
                    value = settings.replayGainFallbackPreampDb.coerceIn(-12, 12),
                    min = -12,
                    max = 12,
                    valueLabel = ::formatDbLabel,
                    onValueCommit = onFallbackPreampCommit,
                )
            }
            card(
                key = "player-replay-gain-clipping",
                contentType = "settings-switch",
                colors = cardColors,
                elevation = cardElevation,
                modifier = cardModifier,
            ) {
                EchoSwitchSettingRow(
                    title = "Protect speakers",
                    summary = "Caps volume gain. Can distort, keeps speakers safe",
                    checked = settings.replayGainPreventClipping,
                    onCheckedChange = onPreventClippingChange,
                )
            }
        }
    }
}

private fun formatDbLabel(db: Int): String = when {
    db > 0 -> "+$db dB"
    else -> "$db dB"
}

@Composable
private fun CurrentPlayerEngineRow(
    activeExtension: ManagedExtension?,
    availableCount: Int,
    isEnabling: Boolean,
    enablingName: String?,
    onClick: () -> Unit,
    onInstallPlayerClick: () -> Unit,
) {
    val valueText = when {
        isEnabling -> if (!enablingName.isNullOrBlank()) "Enabling $enablingName…" else "Enabling…"
        activeExtension != null -> activeExtension.name
        else -> "None"
    }
    val valueColor = when {
        isEnabling || activeExtension != null -> colorScheme.primary
        else -> colorScheme.error
    }
    val summaryText = when {
        isEnabling -> "Waking it up…"
        activeExtension == null && availableCount == 0 -> "Grab a player extension first"
        activeExtension == null -> "Pick one to start playing"
        else -> activeExtension.description.ifBlank {
            "v${activeExtension.version}"
        }
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        EchoSettingRow(
            title = "Current player",
            value = valueText,
            valueColor = valueColor,
            summary = summaryText,
            clickEnabled = !isEnabling,
            onClick = if (activeExtension == null && availableCount == 0) onInstallPlayerClick else onClick,
            leadingContent = {
                CurrentPlayerEngineIcon(activeExtension = activeExtension)
            },
            trailingContent = {
                if (isEnabling) {
                    LoadingIndicator(
                        modifier = Modifier.size(20.dp),
                        color = colorScheme.primary,
                    )
                } else {
                    Icon(
                        painter = painterResource(Res.drawable.ic_chevron_right),
                        contentDescription = null,
                        tint = colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            },
        )
        if (!isEnabling && activeExtension == null && availableCount == 0) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(
                    onClick = onInstallPlayerClick,
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text("Browse extensions")
                }
            }
        }
    }
}

@Composable
private fun CurrentPlayerEngineIcon(activeExtension: ManagedExtension?) {
    if (activeExtension != null) {
        ExtensionIcon(
            extension = activeExtension,
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape),
            fallbackIconSize = 20.dp,
        )
    } else {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(colorScheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_play_circle),
                contentDescription = null,
                tint = colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

private suspend fun enableAndSelectPlayerExtension(
    extensionComponent: ExtensionComponent,
    settingsStore: AppSettingsStore?,
    chosen: ManagedExtension,
    showMessage: (String) -> Unit,
    onFinished: () -> Unit,
) {
    try {
        val result = extensionComponent.setExtensionEnabled(chosen.id, enabled = true)
        result.onSuccess {
            settingsStore?.update { it.copy(preferredPlayerExtensionId = chosen.id) }
        }.onFailure { err ->
            showMessage(err.message ?: "Could not enable ${chosen.name}")
        }
    } finally {
        onFinished()
    }
}

private fun toPlayerChoiceOption(ext: ManagedExtension): SettingsChoiceOption<String> {
    val subtitle = buildString {
        append("v${ext.version}")
        if (!ext.enabled) append(" · Disabled")
        if (ext.description.isNotBlank()) {
            append(" · ")
            append(ext.description)
        }
    }
    return SettingsChoiceOption(
        value = ext.id,
        title = ext.name,
        subtitle = subtitle,
        leadingContent = {
            ExtensionIcon(
                extension = ext,
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape),
                fallbackIconSize = 19.dp,
            )
        },
    )
}
