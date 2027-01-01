package dev.brahmkshatriya.echo.app.ui.player.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionComponent
import dev.brahmkshatriya.echo.app.playback.MediaQuality
import dev.brahmkshatriya.echo.app.playback.PlayableMedia
import dev.brahmkshatriya.echo.app.playback.PlayableSource
import dev.brahmkshatriya.echo.app.playback.PlayerAudioStreamInfo
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.playback.ResolvedAudioQualityInfo
import dev.brahmkshatriya.echo.app.playback.resolveAudioQualityInfo
import dev.brahmkshatriya.echo.app.ui.components.EchoModalBottomSheet
import dev.brahmkshatriya.echo.app.ui.components.EchoSelectableOptionRow
import dev.brahmkshatriya.echo.app.ui.components.MaterialGroupDefaults
import dev.brahmkshatriya.echo.app.ui.components.outlinedGroupItemShape
import dev.brahmkshatriya.echo.app.ui.components.rememberEchoSheetDismiss
import dev.brahmkshatriya.echo.app.ui.feed.EchoImageSource
import dev.brahmkshatriya.echo.app.ui.feed.ItemMoreSheetCloseButton
import dev.brahmkshatriya.echo.app.ui.feed.MediaCoverCornerRadius
import dev.brahmkshatriya.echo.app.ui.feed.MediaCoverOutlineWidth
import dev.brahmkshatriya.echo.app.ui.feed.MediaCoverShape
import dev.brahmkshatriya.echo.app.ui.feed.SheetGroupOuterRadius
import dev.brahmkshatriya.echo.app.ui.feed.SheetHorizontalPadding
import dev.brahmkshatriya.echo.app.ui.player.LocalPlayerPresentation
import dev.brahmkshatriya.echo.app.ui.player.PlayerAudioSettingsTab
import dev.brahmkshatriya.echo.app.ui.player.PlayerPresentationMode
import dev.brahmkshatriya.echo.app.ui.player.PlayerPresentationState
import dev.brahmkshatriya.echo.app.ui.player.artwork.grayCoverOutline
import dev.brahmkshatriya.echo.app.ui.player.song.LocalTrackBackgroundController
import dev.brahmkshatriya.echo.app.ui.player.song.TrackBackgroundController
import dev.brahmkshatriya.echo.app.ui.theme.LocalSongItemTheme
import dev.brahmkshatriya.echo.app.ui.theme.SongItemTheme
import dev.brahmkshatriya.echo.app.ui.theme.googleSansFont
import dev.brahmkshatriya.echo.app.ui.theme.playerItemContentColor
import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.kaudiooutput.AudioOutputDevice
import dev.brahmkshatriya.kaudiooutput.AudioOutputKind
import dev.brahmkshatriya.kaudiooutput.AudioOutputSelection
import dev.brahmkshatriya.kaudiooutput.AudioOutputState
import dev.brahmkshatriya.kaudiooutput.AudioOutputs
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_error
import echo.client.generated.resources.ic_graphic_eq
import echo.client.generated.resources.ic_headphones
import echo.client.generated.resources.ic_info
import echo.client.generated.resources.ic_sensors
import echo.client.generated.resources.ic_tune
import echo.client.generated.resources.ic_volume_up
import echo.client.generated.resources.ic_wallpaper
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

/** Optional UI content supplied by a host that requires a system route picker. */
val LocalAudioOutputPicker =
    staticCompositionLocalOf<(@Composable (AudioOutputs) -> Unit)?> { null }

internal val PlayerAudioSettingsButtonHeight = 32.dp
private val AudioSheetHeaderVisualSize = 72.dp
private val AudioSheetModeSwitcherTabHeight = 56.dp
private val AudioSheetLandscapeModeSwitcherTabHeight = 44.dp
private val AudioSheetModeSwitcherTrackPadding = 4.dp

@Composable
fun PlayerAudioSettings(
    media: PlayableMedia,
    quality: MediaQuality,
    outputs: AudioOutputs,
    modifier: Modifier = Modifier,
    liveAudioInfo: PlayerAudioStreamInfo? = null,
) {
    val presentation = LocalPlayerPresentation.current
    val hasSelectedStream = media.isStreamResolved || quality.isResolved || liveAudioInfo != null
    val resolvedQuality = remember(quality, liveAudioInfo) {
        resolveAudioQualityInfo(quality = quality, liveInfo = liveAudioInfo)
    }
    val pillLabel = if (hasSelectedStream) resolvedQuality.pillLabel() else null
    val outputState by outputs.state.collectAsState()
    val activeOutputIcon = remember(outputState) {
        resolveActiveOutputDevice(outputState)?.kind?.icon() ?: Res.drawable.ic_headphones
    }
    val backgroundController = LocalTrackBackgroundController.current
    val globalThemeState = LocalSongItemTheme.current
    val visualsSummary = backgroundController?.headerSummary
        ?: globalThemeState.value.backgroundPickerLabel()

    Row(
        modifier = modifier
            .height(PlayerAudioSettingsButtonHeight)
            .clip(RoundedCornerShape(100))
            .background(playerItemContentColor.copy(alpha = 0.1f)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AudioSettingsPillSegment(
            icon = Res.drawable.ic_wallpaper,
            iconSize = 18.dp,
            label = null,
            clickLabel = "Choose player visuals",
            contentDescription = "Visuals, $visualsSummary",
            padding = PaddingValues(start = 11.dp, end = 9.dp),
            onClick = { presentation.openAudioSettingsTab = PlayerAudioSettingsTab.Visuals },
        )
        AudioSettingsPillDivider()
        AudioSettingsPillSegment(
            icon = Res.drawable.ic_graphic_eq,
            iconSize = 18.dp,
            label = pillLabel,
            clickLabel = "Choose audio quality",
            contentDescription = pillLabel?.let { "Audio quality, $it" } ?: "Audio quality",
            padding = PaddingValues(horizontal = 10.dp),
            onClick = { presentation.openAudioSettingsTab = PlayerAudioSettingsTab.Quality },
        )
        AudioSettingsPillDivider()
        AudioSettingsPillSegment(
            icon = activeOutputIcon,
            iconSize = 18.dp,
            label = null,
            clickLabel = "Choose audio output",
            contentDescription = "Audio output",
            padding = PaddingValues(start = 9.dp, end = 11.dp),
            onClick = { presentation.openAudioSettingsTab = PlayerAudioSettingsTab.Output },
        )
    }
}

/**
 * Player-root host for the Visuals / Quality / Output modal sheet so all tabs update reactively
 * when playback advances to the next track while the sheet remains open.
 */
@Composable
internal fun PlayerAudioSettingsSheetHost(
    session: PlayerSession,
    presentation: PlayerPresentationState,
    backgroundController: TrackBackgroundController?,
    onSheetVisibilityChanged: (Boolean) -> Unit = {},
) {
    val sheet = presentation.openAudioSettingsTab ?: return
    val entryId = session.currentEntryId
    val media = session.mediaFor(entryId) ?: return
    val quality = session.qualityFor(entryId) ?: return
    val liveAudioInfo = session.audioInfoFor(entryId)
    val resolvedQuality = remember(quality, liveAudioInfo) {
        resolveAudioQualityInfo(quality = quality, liveInfo = liveAudioInfo)
    }
    val globalThemeState = LocalSongItemTheme.current

    PlayerAudioSettingsModalSheet(
        sheet = sheet,
        media = media,
        quality = quality,
        resolvedQuality = resolvedQuality,
        liveAudioInfo = liveAudioInfo,
        isAutoQualityActive = session.isAutoQualityActiveFor(entryId),
        autoQualityStatus = session.autoQualityStatusLabel,
        outputs = session.audioOutputs,
        backgroundController = backgroundController,
        fallbackBuiltInTheme = globalThemeState.value,
        onFallbackBuiltInSelected = { globalThemeState.value = it },
        onSheetChange = { presentation.openAudioSettingsTab = it },
        onQualitySelected = { id -> session.selectQuality(entryId, id) },
        onAutoQualitySelected = { session.selectAutoQuality(entryId) },
        onOutputSelected = session::selectAudioOutput,
        onDismiss = { presentation.openAudioSettingsTab = null },
        onSheetVisibilityChanged = onSheetVisibilityChanged,
    )
}

@Composable
private fun AudioSettingsPillDivider() {
    Box(
        modifier = Modifier
            .width(1.dp)
            .height(14.dp)
            .background(playerItemContentColor.copy(alpha = 0.18f)),
    )
}

@Composable
private fun AudioSettingsPillSegment(
    icon: DrawableResource,
    iconSize: Dp,
    label: String?,
    clickLabel: String,
    contentDescription: String,
    padding: PaddingValues,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .height(PlayerAudioSettingsButtonHeight)
            .clickable(role = Role.Button, onClickLabel = clickLabel, onClick = onClick)
            .semantics(mergeDescendants = true) {
                this.contentDescription = contentDescription
            }
            .padding(padding),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), null, Modifier.size(iconSize))
        if (label != null) {
            Text(
                text = label,
                style = typography.labelLarge,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

private data class PendingOutputSwitch(
    val targetDeviceId: String?,
)

@Composable
private fun PlayerAudioSettingsModalSheet(
    sheet: PlayerAudioSettingsTab,
    media: PlayableMedia,
    quality: MediaQuality,
    resolvedQuality: ResolvedAudioQualityInfo,
    liveAudioInfo: PlayerAudioStreamInfo?,
    isAutoQualityActive: Boolean,
    autoQualityStatus: String?,
    outputs: AudioOutputs,
    backgroundController: TrackBackgroundController?,
    fallbackBuiltInTheme: SongItemTheme,
    onFallbackBuiltInSelected: (SongItemTheme) -> Unit,
    onSheetChange: (PlayerAudioSettingsTab) -> Unit,
    onQualitySelected: (String) -> Unit,
    onAutoQualitySelected: (() -> Unit)?,
    onOutputSelected: (String?) -> Unit,
    onDismiss: () -> Unit,
    onSheetVisibilityChanged: (Boolean) -> Unit,
) {
    val notifySheetVisibility by rememberUpdatedState(onSheetVisibilityChanged)
    DisposableEffect(Unit) {
        notifySheetVisibility(true)
        onDispose { notifySheetVisibility(false) }
    }
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val dismissAnimated = rememberEchoSheetDismiss(sheetState, onDismiss)
    val extensionComponent = LocalExtensionComponent.current
    val extensionPackageId = remember(media.extensionId, extensionComponent.extensions) {
        media.extensionId?.let { extensionComponent.get(it)?.packageId }
    }
    val outputState by outputs.state.collectAsState()
    var pendingOutputSwitch by remember { mutableStateOf<PendingOutputSwitch?>(null) }

    LaunchedEffect(outputState, pendingOutputSwitch) {
        val pending = pendingOutputSwitch ?: return@LaunchedEffect
        if (!outputState.error.isNullOrBlank()) {
            // Keep the sheet open so AudioSettingsErrorBanner is visible to the user.
            pendingOutputSwitch = null
            return@LaunchedEffect
        }
        if (outputState.selectedDeviceId == pending.targetDeviceId) {
            pendingOutputSwitch = null
            dismissAnimated()
        }
    }

    EchoModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        AudioSettingsSheetContent(
            sheet = sheet,
            media = media,
            extensionPackageId = extensionPackageId,
            quality = quality,
            resolvedQuality = resolvedQuality,
            liveAudioInfo = liveAudioInfo,
            isAutoQualityActive = isAutoQualityActive,
            autoQualityStatus = autoQualityStatus,
            outputs = outputs,
            outputState = outputState,
            backgroundController = backgroundController,
            fallbackBuiltInTheme = fallbackBuiltInTheme,
            onFallbackBuiltInSelected = onFallbackBuiltInSelected,
            onSheetChange = onSheetChange,
            onQualitySelected = { id ->
                onQualitySelected(id)
                dismissAnimated()
            },
            onAutoQualitySelected = onAutoQualitySelected?.let { callback ->
                {
                    callback()
                    dismissAnimated()
                }
            },
            onOutputSelected = { id ->
                if (id == outputState.selectedDeviceId && outputState.error.isNullOrBlank()) {
                    dismissAnimated()
                } else {
                    pendingOutputSwitch = PendingOutputSwitch(targetDeviceId = id)
                    onOutputSelected(id)
                }
            },
            onDismiss = dismissAnimated,
        )
    }
}

@Composable
private fun AudioSettingsSheetContent(
    sheet: PlayerAudioSettingsTab,
    media: PlayableMedia,
    extensionPackageId: String?,
    quality: MediaQuality,
    resolvedQuality: ResolvedAudioQualityInfo,
    liveAudioInfo: PlayerAudioStreamInfo?,
    isAutoQualityActive: Boolean,
    autoQualityStatus: String?,
    outputs: AudioOutputs,
    outputState: AudioOutputState,
    backgroundController: TrackBackgroundController?,
    fallbackBuiltInTheme: SongItemTheme,
    onFallbackBuiltInSelected: (SongItemTheme) -> Unit,
    onSheetChange: (PlayerAudioSettingsTab) -> Unit,
    onQualitySelected: (String) -> Unit,
    onAutoQualitySelected: (() -> Unit)?,
    onOutputSelected: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val spatialSizeSpec = motionScheme.defaultSpatialSpec<IntSize>()
    val windowSize = LocalWindowInfo.current.containerDpSize

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val effectiveHeight = if (constraints.hasBoundedHeight) maxHeight else windowSize.height
        val effectiveWidth = if (constraints.hasBoundedWidth) maxWidth else windowSize.width
        val isCompactHeight = effectiveHeight < 480.dp
        val isLandscapeSheet = isCompactHeight && effectiveWidth >= 500.dp

        if (isLandscapeSheet) {
            AudioSettingsLandscapeBody(
                sheet = sheet,
                media = media,
                extensionPackageId = extensionPackageId,
                quality = quality,
                resolvedQuality = resolvedQuality,
                liveAudioInfo = liveAudioInfo,
                isAutoQualityActive = isAutoQualityActive,
                autoQualityStatus = autoQualityStatus,
                outputs = outputs,
                outputState = outputState,
                backgroundController = backgroundController,
                fallbackBuiltInTheme = fallbackBuiltInTheme,
                onFallbackBuiltInSelected = onFallbackBuiltInSelected,
                spatialSizeSpec = spatialSizeSpec,
                onSheetChange = onSheetChange,
                onQualitySelected = onQualitySelected,
                onAutoQualitySelected = onAutoQualitySelected,
                onOutputSelected = onOutputSelected,
                onDismiss = onDismiss,
            )
            return@BoxWithConstraints
        }

        Column(modifier = Modifier.fillMaxWidth()) {
            if (isCompactHeight) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                ) {
                    AudioSettingsSheetHeader(
                        sheet = sheet,
                        media = media,
                        extensionPackageId = extensionPackageId,
                        resolvedQuality = resolvedQuality,
                        isAutoQualityActive = isAutoQualityActive,
                        autoQualityStatus = autoQualityStatus,
                        outputState = outputState,
                        backgroundController = backgroundController,
                        fallbackBuiltInTheme = fallbackBuiltInTheme,
                        onClose = onDismiss,
                    )
                    AudioSettingsAnimatedTabBody(
                        sheet = sheet,
                        media = media,
                        quality = quality,
                        resolvedQuality = resolvedQuality,
                        liveAudioInfo = liveAudioInfo,
                        isAutoQualityActive = isAutoQualityActive,
                        outputs = outputs,
                        outputState = outputState,
                        backgroundController = backgroundController,
                        fallbackBuiltInTheme = fallbackBuiltInTheme,
                        onFallbackBuiltInSelected = onFallbackBuiltInSelected,
                        spatialSizeSpec = spatialSizeSpec,
                        scrollable = false,
                        horizontalPadding = PaddingValues(horizontal = SheetHorizontalPadding),
                        onQualitySelected = onQualitySelected,
                        onAutoQualitySelected = onAutoQualitySelected,
                        onOutputSelected = onOutputSelected,
                    )
                }
            } else {
                AudioSettingsSheetHeader(
                    sheet = sheet,
                    media = media,
                    extensionPackageId = extensionPackageId,
                    resolvedQuality = resolvedQuality,
                    isAutoQualityActive = isAutoQualityActive,
                    autoQualityStatus = autoQualityStatus,
                    outputState = outputState,
                    backgroundController = backgroundController,
                    fallbackBuiltInTheme = fallbackBuiltInTheme,
                    onClose = onDismiss,
                )
                AudioSettingsAnimatedTabBody(
                    sheet = sheet,
                    media = media,
                    quality = quality,
                    resolvedQuality = resolvedQuality,
                    liveAudioInfo = liveAudioInfo,
                    isAutoQualityActive = isAutoQualityActive,
                    outputs = outputs,
                    outputState = outputState,
                    backgroundController = backgroundController,
                    fallbackBuiltInTheme = fallbackBuiltInTheme,
                    onFallbackBuiltInSelected = onFallbackBuiltInSelected,
                    spatialSizeSpec = spatialSizeSpec,
                    scrollable = true,
                    horizontalPadding = PaddingValues(horizontal = SheetHorizontalPadding),
                    onQualitySelected = onQualitySelected,
                    onAutoQualitySelected = onAutoQualitySelected,
                    onOutputSelected = onOutputSelected,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false),
                )
            }

            AudioSettingsModeSwitcher(
                sheet = sheet,
                onSelect = onSheetChange,
                modifier = Modifier.padding(top = 8.dp, bottom = 16.dp),
            )
        }
    }
}

@Composable
private fun AudioSettingsLandscapeBody(
    sheet: PlayerAudioSettingsTab,
    media: PlayableMedia,
    extensionPackageId: String?,
    quality: MediaQuality,
    resolvedQuality: ResolvedAudioQualityInfo,
    liveAudioInfo: PlayerAudioStreamInfo?,
    isAutoQualityActive: Boolean,
    autoQualityStatus: String?,
    outputs: AudioOutputs,
    outputState: AudioOutputState,
    backgroundController: TrackBackgroundController?,
    fallbackBuiltInTheme: SongItemTheme,
    onFallbackBuiltInSelected: (SongItemTheme) -> Unit,
    spatialSizeSpec: FiniteAnimationSpec<IntSize>,
    onSheetChange: (PlayerAudioSettingsTab) -> Unit,
    onQualitySelected: (String) -> Unit,
    onAutoQualitySelected: (() -> Unit)?,
    onOutputSelected: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.Top,
    ) {
        AudioSettingsLandscapeHeader(
            sheet = sheet,
            media = media,
            extensionPackageId = extensionPackageId,
            resolvedQuality = resolvedQuality,
            isAutoQualityActive = isAutoQualityActive,
            autoQualityStatus = autoQualityStatus,
            outputState = outputState,
            backgroundController = backgroundController,
            fallbackBuiltInTheme = fallbackBuiltInTheme,
            modifier = Modifier
                .weight(0.35f)
                .verticalScroll(rememberScrollState()),
        )
        Column(
            modifier = Modifier
                .weight(0.65f)
                .padding(top = 16.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = SheetHorizontalPadding - 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AudioSettingsModeSwitcher(
                    sheet = sheet,
                    onSelect = onSheetChange,
                    horizontalPadding = 0.dp,
                    compact = true,
                    modifier = Modifier.weight(1f),
                )
                ItemMoreSheetCloseButton(
                    onClose = onDismiss,
                    size = 40.dp,
                    iconSize = 22.dp,
                )
            }
            AudioSettingsAnimatedTabBody(
                sheet = sheet,
                media = media,
                quality = quality,
                resolvedQuality = resolvedQuality,
                liveAudioInfo = liveAudioInfo,
                isAutoQualityActive = isAutoQualityActive,
                outputs = outputs,
                outputState = outputState,
                backgroundController = backgroundController,
                fallbackBuiltInTheme = fallbackBuiltInTheme,
                onFallbackBuiltInSelected = onFallbackBuiltInSelected,
                spatialSizeSpec = spatialSizeSpec,
                scrollable = true,
                horizontalPadding = PaddingValues(end = SheetHorizontalPadding),
                onQualitySelected = onQualitySelected,
                onAutoQualitySelected = onAutoQualitySelected,
                onOutputSelected = onOutputSelected,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false),
            )
        }
    }
}

@Composable
private fun rememberAudioSettingsTitleStyle(
    fontSize: TextUnit,
    lineHeight: TextUnit,
): TextStyle {
    val titleFont = googleSansFont(
        weight = FontWeight.Bold,
        variationSettings = FontVariation.Settings(
            FontVariation.Setting("wght", 750f),
            FontVariation.Setting("ROND", 100f),
        ),
    )
    return typography.titleLarge.copy(
        fontFamily = remember(titleFont) { FontFamily(titleFont) },
        fontWeight = FontWeight.Bold,
        fontSize = fontSize,
        lineHeight = lineHeight,
    )
}

@Composable
private fun AudioSettingsHeaderDetails(
    title: String,
    subtitle: String,
    badges: List<String>,
    titleStyle: TextStyle,
    maxLines: Int,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = title,
            style = titleStyle,
            color = colorScheme.onSurface,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = subtitle,
            style = typography.bodyMedium,
            color = colorScheme.onSurfaceVariant,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
        if (badges.isNotEmpty()) {
            AudioSettingsMicroBadges(badges = badges)
        }
    }
}

@Composable
private fun AudioSettingsSheetHeader(
    sheet: PlayerAudioSettingsTab,
    media: PlayableMedia,
    extensionPackageId: String?,
    resolvedQuality: ResolvedAudioQualityInfo,
    isAutoQualityActive: Boolean,
    autoQualityStatus: String?,
    outputState: AudioOutputState,
    backgroundController: TrackBackgroundController?,
    fallbackBuiltInTheme: SongItemTheme,
    onClose: () -> Unit,
) {
    val titleStyle = rememberAudioSettingsTitleStyle(fontSize = 21.sp, lineHeight = 26.sp)
    val activeDevice = resolveActiveOutputDevice(outputState)
    val title = resolveHeaderTitle(sheet)
    val subtitle = resolveHeaderSubtitle(sheet, media, activeDevice, backgroundController, fallbackBuiltInTheme)
    val badges = resolveHeaderBadges(
        sheet = sheet,
        media = media,
        resolvedQuality = resolvedQuality,
        isAutoQualityActive = isAutoQualityActive,
        autoQualityStatus = autoQualityStatus,
        outputState = outputState,
        activeDevice = activeDevice,
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = SheetHorizontalPadding,
                end = SheetHorizontalPadding - 4.dp,
                top = 16.dp,
                bottom = 12.dp,
            ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            AudioSettingsHeaderVisual(
                sheet = sheet,
                media = media,
                extensionPackageId = extensionPackageId,
                activeDevice = activeDevice,
            )
            AudioSettingsHeaderDetails(
                title = title,
                subtitle = subtitle,
                badges = badges,
                titleStyle = titleStyle,
                maxLines = 1,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 36.dp),
            )
        }
        ItemMoreSheetCloseButton(
            onClose = onClose,
            modifier = Modifier.align(Alignment.TopEnd),
        )
    }
}

@Composable
private fun AudioSettingsLandscapeHeader(
    sheet: PlayerAudioSettingsTab,
    media: PlayableMedia,
    extensionPackageId: String?,
    resolvedQuality: ResolvedAudioQualityInfo,
    isAutoQualityActive: Boolean,
    autoQualityStatus: String?,
    outputState: AudioOutputState,
    backgroundController: TrackBackgroundController?,
    fallbackBuiltInTheme: SongItemTheme,
    modifier: Modifier = Modifier,
) {
    val titleStyle = rememberAudioSettingsTitleStyle(fontSize = 19.sp, lineHeight = 24.sp)
    val activeDevice = resolveActiveOutputDevice(outputState)
    val title = resolveHeaderTitle(sheet)
    val subtitle = resolveHeaderSubtitle(sheet, media, activeDevice, backgroundController, fallbackBuiltInTheme)
    val badges = resolveHeaderBadges(
        sheet = sheet,
        media = media,
        resolvedQuality = resolvedQuality,
        isAutoQualityActive = isAutoQualityActive,
        autoQualityStatus = autoQualityStatus,
        outputState = outputState,
        activeDevice = activeDevice,
    )

    Column(
        modifier = modifier.padding(
            start = SheetHorizontalPadding,
            top = 16.dp,
            bottom = 16.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AudioSettingsHeaderVisual(
            sheet = sheet,
            media = media,
            extensionPackageId = extensionPackageId,
            activeDevice = activeDevice,
        )
        AudioSettingsHeaderDetails(
            title = title,
            subtitle = subtitle,
            badges = badges,
            titleStyle = titleStyle,
            maxLines = 2,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun AudioSettingsHeaderVisual(
    sheet: PlayerAudioSettingsTab,
    media: PlayableMedia,
    extensionPackageId: String?,
    activeDevice: AudioOutputDevice?,
) {
    val coverSource = remember(media.sourceTrack?.cover, media.artworkUri) {
        media.sourceTrack?.cover ?: media.artworkUri?.takeIf { it.isNotBlank() }?.let(ImageSource::Uri)
    }
    if (sheet == PlayerAudioSettingsTab.Quality && coverSource != null) {
        Box(
            modifier = Modifier
                .size(AudioSheetHeaderVisualSize)
                .clip(MediaCoverShape)
                .grayCoverOutline(Color.Gray, MediaCoverOutlineWidth, MediaCoverCornerRadius),
        ) {
            EchoImageSource(
                source = coverSource,
                contentDescription = media.title,
                modifier = Modifier.fillMaxSize(),
                extensionPackageId = extensionPackageId,
                contentScale = ContentScale.Crop,
                fallbackIcon = Res.drawable.ic_graphic_eq,
            )
        }
        return
    }
    val containerColor = when (sheet) {
        PlayerAudioSettingsTab.Visuals -> colorScheme.tertiaryContainer
        PlayerAudioSettingsTab.Quality -> colorScheme.primaryContainer
        PlayerAudioSettingsTab.Output -> colorScheme.secondaryContainer
    }
    val contentColor = when (sheet) {
        PlayerAudioSettingsTab.Visuals -> colorScheme.onTertiaryContainer
        PlayerAudioSettingsTab.Quality -> colorScheme.onPrimaryContainer
        PlayerAudioSettingsTab.Output -> colorScheme.onSecondaryContainer
    }
    val icon = when (sheet) {
        PlayerAudioSettingsTab.Visuals -> Res.drawable.ic_wallpaper
        PlayerAudioSettingsTab.Quality -> Res.drawable.ic_graphic_eq
        PlayerAudioSettingsTab.Output -> activeDevice?.kind?.icon() ?: Res.drawable.ic_headphones
    }
    Box(
        modifier = Modifier
            .size(AudioSheetHeaderVisualSize)
            .clip(MaterialShapes.Cookie6Sided.toShape())
            .background(containerColor),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(32.dp),
        )
    }
}

@Composable
private fun AudioSettingsMicroBadges(badges: List<String>) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        badges.forEach { badge ->
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = colorScheme.surfaceContainerHigh,
                contentColor = colorScheme.onSurfaceVariant,
            ) {
                Text(
                    text = badge,
                    style = typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun AudioSettingsAnimatedTabBody(
    sheet: PlayerAudioSettingsTab,
    media: PlayableMedia,
    quality: MediaQuality,
    resolvedQuality: ResolvedAudioQualityInfo,
    liveAudioInfo: PlayerAudioStreamInfo?,
    isAutoQualityActive: Boolean,
    outputs: AudioOutputs,
    outputState: AudioOutputState,
    backgroundController: TrackBackgroundController?,
    fallbackBuiltInTheme: SongItemTheme,
    onFallbackBuiltInSelected: (SongItemTheme) -> Unit,
    spatialSizeSpec: FiniteAnimationSpec<IntSize>,
    scrollable: Boolean,
    horizontalPadding: PaddingValues,
    onQualitySelected: (String) -> Unit,
    onAutoQualitySelected: (() -> Unit)?,
    onOutputSelected: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val fadeSpec = motionScheme.fastEffectsSpec<Float>()
    AnimatedContent(
        targetState = sheet,
        transitionSpec = {
            (fadeIn(fadeSpec) togetherWith fadeOut(fadeSpec)).using(
                SizeTransform(clip = true) { _, _ -> spatialSizeSpec },
            )
        },
        modifier = modifier,
        label = "AudioSettingsSheetTab",
    ) { targetSheet ->
        val scrollModifier = if (scrollable) {
            Modifier.verticalScroll(rememberScrollState())
        } else {
            Modifier
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(scrollModifier)
                .padding(horizontalPadding)
                .padding(top = 2.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (targetSheet) {
                PlayerAudioSettingsTab.Visuals -> PlayerBackgroundTabContent(
                    controller = backgroundController,
                    mediaArtworkUri = media.artworkUri,
                    isKineticMode = LocalPlayerPresentation.current.mode == PlayerPresentationMode.Kinetic,
                    fallbackBuiltInTheme = fallbackBuiltInTheme,
                    onFallbackBuiltInSelected = onFallbackBuiltInSelected,
                )
                PlayerAudioSettingsTab.Quality -> AudioQualityTabContent(
                    media = media,
                    quality = quality,
                    resolvedQuality = resolvedQuality,
                    liveAudioInfo = liveAudioInfo,
                    isAutoQualityActive = isAutoQualityActive,
                    onQualitySelected = onQualitySelected,
                    onAutoQualitySelected = onAutoQualitySelected,
                )
                PlayerAudioSettingsTab.Output -> AudioOutputTabContent(
                    outputs = outputs,
                    outputState = outputState,
                    onOutputSelected = onOutputSelected,
                )
            }
        }
    }
}

@Composable
private fun AudioQualityTabContent(
    media: PlayableMedia,
    quality: MediaQuality,
    resolvedQuality: ResolvedAudioQualityInfo,
    liveAudioInfo: PlayerAudioStreamInfo?,
    isAutoQualityActive: Boolean,
    onQualitySelected: (String) -> Unit,
    onAutoQualitySelected: (() -> Unit)?,
) {
    val options = if (!media.isStreamResolved && media.qualities.isEmpty()) {
        emptyList()
    } else {
        media.availableQualities
    }
    if (options.isEmpty()) {
        val message = if (!media.isStreamResolved) {
            "Audio qualities will appear once the stream loads."
        } else {
            "No selectable audio qualities are available for this track."
        }
        AudioSettingsInfoCard(message)
        return
    }
    val showAutoOption = options.size > 1 && onAutoQualitySelected != null
    val totalCount = options.size + if (showAutoOption) 1 else 0
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(MaterialGroupDefaults.CardGap),
    ) {
        if (showAutoOption) {
            val activeOption = options.firstOrNull { it.id == quality.id } ?: quality
            val activeQualityTitle = formatQualityOptionTitle(activeOption, resolvedQuality)
            val autoSubtitle = buildAutoQualitySubtitle(
                isAutoQualityActive = isAutoQualityActive,
                activeQualityTitle = activeQualityTitle,
                resolvedQuality = resolvedQuality,
            )
            AudioSettingsOptionCard(
                title = "Auto",
                subtitle = autoSubtitle,
                selected = isAutoQualityActive,
                shape = audioGroupItemShape(index = 0, count = totalCount),
                onClick = onAutoQualitySelected,
            )
        }
        options.forEachIndexed { index, option ->
            key(option.id) {
                val cardIndex = index + if (showAutoOption) 1 else 0
                val isActiveStream = option.id == quality.id
                val optionInfo = remember(option, isActiveStream, liveAudioInfo) {
                    resolveAudioQualityInfo(
                        quality = option,
                        liveInfo = if (isActiveStream) liveAudioInfo else null,
                    )
                }
                val title = formatQualityOptionTitle(option, optionInfo)
                val subtitle = formatQualityOptionSubtitle(
                    option = option,
                    optionInfo = optionInfo,
                    title = title,
                    isPlayingViaAuto = isAutoQualityActive && isActiveStream,
                )
                AudioSettingsOptionCard(
                    title = title,
                    subtitle = subtitle,
                    selected = !isAutoQualityActive && isActiveStream,
                    shape = audioGroupItemShape(index = cardIndex, count = totalCount),
                    onClick = { onQualitySelected(option.id) },
                )
            }
        }
    }
    if (options.size == 1) {
        AudioSettingsInfoCard("This song's source provides one quality.")
    }
}

@Composable
private fun AudioOutputTabContent(
    outputs: AudioOutputs,
    outputState: AudioOutputState,
    onOutputSelected: (String?) -> Unit,
) {
    when (outputState.selection) {
        AudioOutputSelection.Direct -> DirectAudioOutputList(outputState, onOutputSelected)
        AudioOutputSelection.SystemPicker -> SystemPickerAudioOutputSection(outputs, outputState)
        else -> AudioSettingsInfoCard("Choose an audio output in your device's sound settings.")
    }

    outputState.error?.takeIf { it.isNotBlank() }?.let { err ->
        AudioSettingsErrorBanner(err)
    }
}

@Composable
private fun DirectAudioOutputList(
    outputState: AudioOutputState,
    onOutputSelected: (String?) -> Unit,
) {
    val totalCount = outputState.devices.size + 1
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(MaterialGroupDefaults.CardGap),
    ) {
        AudioSettingsOptionCard(
            title = "System default",
            subtitle = "Automatically follows your device's output",
            icon = Res.drawable.ic_volume_up,
            selected = outputState.selectedDeviceId == null,
            shape = audioGroupItemShape(index = 0, count = totalCount),
            onClick = { onOutputSelected(null) },
        )
        outputState.devices.forEachIndexed { index, output ->
            key(output.id) {
                AudioSettingsOptionCard(
                    title = output.name,
                    subtitle = output.kind.description(),
                    icon = output.kind.icon(),
                    selected = output.id == outputState.selectedDeviceId,
                    shape = audioGroupItemShape(index = index + 1, count = totalCount),
                    onClick = { onOutputSelected(output.id) },
                )
            }
        }
    }
    if (outputState.devices.isEmpty()) {
        AudioSettingsInfoCard(
            "Connect headphones, a Bluetooth speaker, or a USB audio device to see it here.",
        )
    }
}

@Composable
private fun SystemPickerAudioOutputSection(
    outputs: AudioOutputs,
    outputState: AudioOutputState,
) {
    if (outputState.devices.isNotEmpty()) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(MaterialGroupDefaults.CardGap),
        ) {
            outputState.devices.forEachIndexed { index, output ->
                AudioSettingsStaticDeviceCard(
                    device = output,
                    shape = audioGroupItemShape(index = index, count = outputState.devices.size),
                )
            }
        }
    }
    val picker = LocalAudioOutputPicker.current
    if (picker != null) {
        Surface(
            shape = RoundedCornerShape(SheetGroupOuterRadius),
            color = colorScheme.surfaceContainerHigh,
            contentColor = colorScheme.onSurface,
            modifier = Modifier.fillMaxWidth(),
        ) {
            picker(outputs)
        }
    } else {
        AudioSettingsInfoCard("Choose an audio output in your device's sound settings.")
    }
}

private fun audioGroupItemShape(index: Int, count: Int) = outlinedGroupItemShape(
    index = index,
    count = count,
    outerRadius = SheetGroupOuterRadius,
    gap = MaterialGroupDefaults.CardGap,
)

@Composable
private fun AudioSettingsOptionCard(
    title: String,
    subtitle: String?,
    selected: Boolean,
    shape: RoundedCornerShape,
    onClick: () -> Unit,
    icon: DrawableResource? = null,
) {
    val leadingContent: (@Composable () -> Unit)? = icon?.let { drawable ->
        {
            val badgeBg = if (selected) {
                colorScheme.onSecondaryContainer.copy(alpha = 0.14f)
            } else {
                colorScheme.surfaceContainerHighest
            }
            val badgeFg = if (selected) {
                colorScheme.onSecondaryContainer
            } else {
                colorScheme.onSurfaceVariant
            }
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(badgeBg),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(drawable),
                    contentDescription = null,
                    tint = badgeFg,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
    EchoSelectableOptionRow(
        title = title,
        subtitle = subtitle,
        subtitleMaxLines = 1,
        selected = selected,
        shape = shape,
        minHeight = 60.dp,
        leadingContent = leadingContent,
        onClick = onClick,
    )
}

@Composable
private fun AudioSettingsStaticDeviceCard(
    device: AudioOutputDevice,
    shape: RoundedCornerShape,
) {
    Surface(
        shape = shape,
        color = colorScheme.surfaceContainerHigh,
        contentColor = colorScheme.onSurface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 60.dp)
                .padding(start = 12.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(colorScheme.surfaceContainerHighest),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(device.kind.icon()),
                    contentDescription = null,
                    tint = colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = device.name,
                    style = typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = device.kind.description(),
                    style = typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun AudioSettingsInfoCard(text: String) {
    AudioSettingsBannerCard(
        icon = Res.drawable.ic_info,
        text = text,
        containerColor = colorScheme.surfaceContainerHigh,
        contentColor = colorScheme.onSurfaceVariant,
        textStyle = typography.bodySmall,
        verticalPadding = 12.dp,
    )
}

@Composable
private fun AudioSettingsErrorBanner(message: String) {
    AudioSettingsBannerCard(
        icon = Res.drawable.ic_error,
        text = message,
        containerColor = colorScheme.errorContainer,
        contentColor = colorScheme.onErrorContainer,
        textStyle = typography.labelLarge.copy(fontWeight = FontWeight.Medium),
        verticalPadding = 10.dp,
    )
}

@Composable
private fun AudioSettingsBannerCard(
    icon: DrawableResource,
    text: String,
    containerColor: Color,
    contentColor: Color,
    textStyle: TextStyle,
    verticalPadding: Dp,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = containerColor,
        contentColor = contentColor,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = verticalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = text,
                style = textStyle,
                color = contentColor,
            )
        }
    }
}

@Composable
private fun AudioSettingsModeSwitcher(
    sheet: PlayerAudioSettingsTab,
    onSelect: (PlayerAudioSettingsTab) -> Unit,
    modifier: Modifier = Modifier,
    horizontalPadding: Dp = SheetHorizontalPadding,
    compact: Boolean = false,
) {
    val targetIndex = when (sheet) {
        PlayerAudioSettingsTab.Visuals -> 0f
        PlayerAudioSettingsTab.Quality -> 1f
        PlayerAudioSettingsTab.Output -> 2f
    }
    val fraction = animateFloatAsState(
        targetValue = targetIndex,
        animationSpec = motionScheme.fastSpatialSpec(),
        label = "AudioModeIndicatorSlide",
    )
    val trackPadding = PaddingValues(AudioSheetModeSwitcherTrackPadding)
    val tabHeight = if (compact) AudioSheetLandscapeModeSwitcherTabHeight else AudioSheetModeSwitcherTabHeight

    Surface(
        shape = RoundedCornerShape(100),
        color = colorScheme.surfaceContainerHigh,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding),
    ) {
        Layout(
            modifier = Modifier
                .fillMaxWidth()
                .padding(trackPadding)
                .height(tabHeight),
            content = {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(100))
                        .background(colorScheme.tertiary),
                )
                AudioModeSegmentTab(
                    label = "Visuals",
                    icon = Res.drawable.ic_wallpaper,
                    selected = sheet == PlayerAudioSettingsTab.Visuals,
                    onClick = { onSelect(PlayerAudioSettingsTab.Visuals) },
                )
                AudioModeSegmentTab(
                    label = "Quality",
                    icon = Res.drawable.ic_graphic_eq,
                    selected = sheet == PlayerAudioSettingsTab.Quality,
                    onClick = { onSelect(PlayerAudioSettingsTab.Quality) },
                )
                AudioModeSegmentTab(
                    label = "Output",
                    icon = Res.drawable.ic_headphones,
                    selected = sheet == PlayerAudioSettingsTab.Output,
                    onClick = { onSelect(PlayerAudioSettingsTab.Output) },
                )
            },
        ) { measurables, constraints ->
            val totalWidth = constraints.maxWidth
            val totalHeight = constraints.maxHeight
            val tabWidth = (totalWidth / 3).coerceAtLeast(1)
            val lastTabWidth = (totalWidth - tabWidth * 2).coerceAtLeast(1)
            val tabConstraints = Constraints.fixed(tabWidth, totalHeight)
            val indicatorPlaceable = measurables[0].measure(tabConstraints)
            val backgroundPlaceable = measurables[1].measure(tabConstraints)
            val qualityPlaceable = measurables[2].measure(tabConstraints)
            val outputPlaceable = measurables[3].measure(Constraints.fixed(lastTabWidth, totalHeight))
            layout(totalWidth, totalHeight) {
                val indicatorX = (fraction.value * tabWidth).roundToInt()
                indicatorPlaceable.placeRelative(indicatorX, 0)
                backgroundPlaceable.placeRelative(0, 0)
                qualityPlaceable.placeRelative(tabWidth, 0)
                outputPlaceable.placeRelative(tabWidth * 2, 0)
            }
        }
    }
}

@Composable
private fun AudioModeSegmentTab(
    label: String,
    icon: DrawableResource,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val fg by animateColorAsState(
        targetValue = if (selected) colorScheme.onTertiary else colorScheme.onSurfaceVariant,
        animationSpec = motionScheme.fastEffectsSpec(),
        label = "AudioModeTabFg",
    )
    Row(
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(100))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp)
            .semantics {
                role = Role.Tab
                this.selected = selected
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = fg,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = label,
            style = typography.labelLarge.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            ),
            color = fg,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun resolveActiveOutputDevice(outputState: AudioOutputState): AudioOutputDevice? {
    val explicit = outputState.selectedDeviceId?.let { id ->
        outputState.devices.firstOrNull { it.id == id }
    }
    if (explicit != null) return explicit
    return if (outputState.selection == AudioOutputSelection.SystemPicker) {
        outputState.devices.firstOrNull()
    } else {
        null
    }
}

private fun resolveHeaderTitle(sheet: PlayerAudioSettingsTab): String = when (sheet) {
    PlayerAudioSettingsTab.Visuals -> "Visuals"
    PlayerAudioSettingsTab.Quality -> "Audio quality"
    PlayerAudioSettingsTab.Output -> "Audio output"
}

private fun resolveHeaderSubtitle(
    sheet: PlayerAudioSettingsTab,
    media: PlayableMedia,
    activeDevice: AudioOutputDevice?,
    backgroundController: TrackBackgroundController?,
    fallbackBuiltInTheme: SongItemTheme,
): String = when (sheet) {
    PlayerAudioSettingsTab.Visuals -> backgroundController?.headerSummary
        ?: fallbackBuiltInTheme.backgroundPickerLabel()
    PlayerAudioSettingsTab.Quality -> listOf(media.title, media.artist)
        .filter { it.isNotBlank() }
        .joinToString(" • ")
    PlayerAudioSettingsTab.Output -> activeDevice?.name ?: "System default"
}

private const val DEFAULT_AUTO_QUALITY_SUBTITLE = "Adjusts to network speed"

private fun resolveHeaderBadges(
    sheet: PlayerAudioSettingsTab,
    media: PlayableMedia,
    resolvedQuality: ResolvedAudioQualityInfo,
    isAutoQualityActive: Boolean,
    autoQualityStatus: String?,
    outputState: AudioOutputState,
    activeDevice: AudioOutputDevice?,
): List<String> = when (sheet) {
    PlayerAudioSettingsTab.Visuals -> emptyList()
    PlayerAudioSettingsTab.Quality -> resolveQualityHeaderBadges(
        media = media,
        resolvedQuality = resolvedQuality,
        isAutoQualityActive = isAutoQualityActive,
        autoQualityStatus = autoQualityStatus,
    )
    PlayerAudioSettingsTab.Output -> buildList {
        add(activeDevice?.kind?.description() ?: "Automatic")
        if (outputState.devices.size > 1) {
            add("${outputState.devices.size} devices")
        }
    }
}

internal fun resolveQualityHeaderBadges(
    media: PlayableMedia,
    resolvedQuality: ResolvedAudioQualityInfo,
    isAutoQualityActive: Boolean,
    autoQualityStatus: String?,
): List<String> = buildList {
    addAll(resolvedQuality.headerBadges(isAutoManaged = isAutoQualityActive))
    if (!isLocalMedia(media)) {
        val networkBadge = autoQualityStatus
            ?.trim()
            ?.takeIf { it.isNotEmpty() && !it.equals(DEFAULT_AUTO_QUALITY_SUBTITLE, ignoreCase = true) }
        if (networkBadge != null) {
            add(networkBadge)
        }
    }
}

private fun isLocalMedia(media: PlayableMedia): Boolean {
    if (media.source is PlayableSource.LocalFile) return true
    if (media.qualities.isNotEmpty() && media.qualities.all { it.source is PlayableSource.LocalFile }) return true
    val uri = media.uri.trim()
    return uri.startsWith("file://", ignoreCase = true) ||
        uri.startsWith("content://", ignoreCase = true) ||
        uri.startsWith("/")
}

internal fun buildAutoQualitySubtitle(
    isAutoQualityActive: Boolean,
    activeQualityTitle: String?,
    resolvedQuality: ResolvedAudioQualityInfo,
): String {
    if (!isAutoQualityActive) return DEFAULT_AUTO_QUALITY_SUBTITLE
    val picked = activeQualityTitle?.takeIf { it.isNotBlank() }
        ?: resolvedQuality.pillLabel().takeIf { it.isNotBlank() }
        ?: return DEFAULT_AUTO_QUALITY_SUBTITLE
    val pill = resolvedQuality.pillLabel()
    val showPillSuffix = pill.isNotBlank() &&
        !picked.contains(pill, ignoreCase = true) &&
        picked.none { it.isDigit() }
    return if (showPillSuffix) {
        "Using $picked · $pill"
    } else {
        "Using $picked"
    }
}

private fun formatQualityOptionTitle(
    option: MediaQuality,
    info: ResolvedAudioQualityInfo,
): String {
    val rawLabel = option.label.trim()
    val isGeneric = rawLabel.isBlank() ||
        rawLabel.equals("Original", ignoreCase = true) ||
        rawLabel.equals("Local Audio", ignoreCase = true) ||
        rawLabel.equals("Audio", ignoreCase = true)
    if (!isGeneric) return rawLabel
    val primary = listOfNotNull(
        info.codec.takeIf { it.isNotBlank() && it != "Audio" },
        info.bitrateLabel,
    ).joinToString(" · ")
    return primary.ifBlank { rawLabel.ifBlank { "Audio" } }
}

private fun formatQualityOptionSubtitle(
    option: MediaQuality,
    optionInfo: ResolvedAudioQualityInfo,
    title: String,
    isPlayingViaAuto: Boolean,
): String? {
    val details = optionInfo.optionSubtitle()
    val base = when {
        details.isNotBlank() && !details.equals(title, ignoreCase = true) -> details
        option.id == "original" -> "Source stream"
        else -> null
    }
    return when {
        isPlayingViaAuto && base != null -> "Playing · $base"
        isPlayingViaAuto -> "Playing"
        else -> base
    }
}

private fun AudioOutputKind.icon(): DrawableResource = when (this) {
    AudioOutputKind.Speaker -> Res.drawable.ic_volume_up
    AudioOutputKind.Headphones -> Res.drawable.ic_headphones
    AudioOutputKind.Bluetooth, AudioOutputKind.AirPlay -> Res.drawable.ic_sensors
    AudioOutputKind.Usb, AudioOutputKind.Hdmi, AudioOutputKind.Virtual -> Res.drawable.ic_tune
    AudioOutputKind.Other -> Res.drawable.ic_volume_up
}

private fun AudioOutputKind.description(): String =
    when (this) {
        AudioOutputKind.Speaker -> "Speaker"
        AudioOutputKind.Headphones -> "Headphones"
        AudioOutputKind.Bluetooth -> "Bluetooth audio"
        AudioOutputKind.Usb -> "USB audio"
        AudioOutputKind.Hdmi -> "HDMI audio"
        AudioOutputKind.AirPlay -> "AirPlay"
        AudioOutputKind.Virtual -> "Virtual output"
        AudioOutputKind.Other -> "Audio output"
    }
