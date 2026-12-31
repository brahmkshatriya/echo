package dev.brahmkshatriya.echo.app.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CardElevation
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kmpalette.palette.graphics.Palette
import dev.brahmkshatriya.echo.app.extensions.PickedExtensionFile
import dev.brahmkshatriya.echo.app.extensions.rememberImageFilePicker
import dev.brahmkshatriya.echo.app.settings.AppSettingsSnapshot
import dev.brahmkshatriya.echo.app.settings.AppSettingsStore
import dev.brahmkshatriya.echo.app.settings.AppThemeGenerator
import dev.brahmkshatriya.echo.app.settings.AppThemeMode
import dev.brahmkshatriya.echo.app.settings.AppThemeSeedSource
import dev.brahmkshatriya.echo.app.settings.DynamicPageColorMode
import dev.brahmkshatriya.echo.app.settings.LocalAppSettings
import dev.brahmkshatriya.echo.app.settings.LocalNativeTitleBarSupported
import dev.brahmkshatriya.echo.app.settings.LocalTrayIconSupported
import dev.brahmkshatriya.echo.app.settings.MAX_UI_ZOOM_PERCENT
import dev.brahmkshatriya.echo.app.settings.MIN_UI_ZOOM_PERCENT
import dev.brahmkshatriya.echo.app.settings.TrayIconColor
import dev.brahmkshatriya.echo.app.settings.UI_ZOOM_PERCENT_STEP
import dev.brahmkshatriya.echo.app.settings.customSeedColor
import dev.brahmkshatriya.echo.app.ui.LocalPlaybackComponent
import dev.brahmkshatriya.echo.app.ui.components.EchoSliderSettingRow
import dev.brahmkshatriya.echo.app.ui.components.EchoSwitchSettingRow
import dev.brahmkshatriya.echo.app.ui.components.LocalSnackbarHostState
import dev.brahmkshatriya.echo.app.ui.components.MaterialGroupDefaults
import dev.brahmkshatriya.echo.app.ui.components.materialGroup
import dev.brahmkshatriya.echo.app.ui.components.stickyHeaderEdgeMask
import dev.brahmkshatriya.echo.app.ui.feed.rememberDecodedImageBitmap
import dev.brahmkshatriya.echo.app.ui.player.LocalMotionEffects
import dev.brahmkshatriya.echo.app.ui.player.MotionEffectsSettings
import dev.brahmkshatriya.echo.app.ui.player.artwork.rememberPlayerArtwork
import dev.brahmkshatriya.echo.app.ui.theme.LocalAppTargetColorScheme
import dev.brahmkshatriya.echo.app.ui.theme.LocalColorSourceTargetColorScheme
import dev.brahmkshatriya.echo.app.ui.theme.LocalIsDarkTheme
import dev.brahmkshatriya.echo.app.ui.theme.LocalPlatformSystemTheme
import dev.brahmkshatriya.echo.app.ui.theme.PlatformSystemTheme
import dev.brahmkshatriya.echo.app.ui.theme.PlayerColorSource
import dev.brahmkshatriya.echo.app.ui.theme.SongItemTheme
import dev.brahmkshatriya.echo.app.ui.theme.toPaletteOrNull
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_app_logo
import echo.client.generated.resources.ic_brightness_auto
import echo.client.generated.resources.ic_dark_mode
import echo.client.generated.resources.ic_light_mode
import echo.client.generated.resources.ic_palette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

@Composable
internal fun SettingsLookPage(
    targetKey: String? = null,
    modifier: Modifier = Modifier,
) {
    val settingsStore = LocalAppSettings.current
    val settings = settingsStore?.snapshot ?: AppSettingsSnapshot()
    val systemTheme = LocalPlatformSystemTheme.current
    val isDark = LocalIsDarkTheme.current
    val appTargetScheme = LocalAppTargetColorScheme.current ?: colorScheme
    val colorSourceTargetScheme = LocalColorSourceTargetColorScheme.current ?: appTargetScheme
    val motionEffects = LocalMotionEffects.current
    val nativeTitleBarSupported = LocalNativeTitleBarSupported.current
    val trayIconSupported = LocalTrayIconSupported.current
    val playback = LocalPlaybackComponent.current
    val snackbarHostState = LocalSnackbarHostState.current
    val scope = rememberCoroutineScope()

    var colorPickerOpen by remember { mutableStateOf(false) }
    var imageProcessingJob by remember { mutableStateOf<Job?>(null) }
    val imageProcessing = imageProcessingJob != null

    val currentArtworkUri = playback.session.currentMedia?.artworkUri
    val preparedPlayerArtwork = rememberPlayerArtwork(
        model = currentArtworkUri,
        generateTheme = true,
        prepareFluidBackground = settings.songItemTheme == SongItemTheme.Shader,
    )
    val currentFluidArtwork = if (isDark) {
        preparedPlayerArtwork?.fluidBitmap
    } else {
        preparedPlayerArtwork?.lightFluidBitmap
    }

    val showMessage: (String) -> Unit = remember(scope, snackbarHostState) {
        { msg ->
            scope.launch { snackbarHostState?.showSnackbar(msg) }
        }
    }

    val imagePicker = rememberImageFilePicker { result ->
        if (result == null || imageProcessingJob != null) return@rememberImageFilePicker
        val picked = result.getOrElse { err ->
            showMessage(err.message ?: "Could not open image")
            return@rememberImageFilePicker
        }
        val launched = scope.launch(start = CoroutineStart.LAZY) {
            try {
                applyPickedSeedImage(settingsStore, picked)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                showMessage(t.message ?: "Failed to read image")
            } finally {
                if (imageProcessingJob === coroutineContext[Job]) {
                    imageProcessingJob = null
                }
            }
        }
        imageProcessingJob = launched
        launched.start()
    }
    val launchImagePicker: () -> Unit = remember(imagePicker) {
        {
            if (imageProcessingJob == null) {
                imagePicker()
            }
        }
    }

    val seedImageBytes = settingsStore?.seedImageBytes
    val seedImageCacheKey = remember(settings.seedImageName, seedImageBytes) {
        seedImageBytes?.takeIf { it.isNotEmpty() }?.let { bytes ->
            listOf("seed-image", settings.seedImageName, bytes.size, bytes.contentHashCode())
        }
    }
    val seedImageBitmap = rememberDecodedImageBitmap(cacheKey = seedImageCacheKey) { seedImageBytes }

    val imagePalette = remember(settings.seedImageSwatches) {
        settings.seedImageSwatches.toPaletteOrNull()
    }
    val imageSeedHash = remember(settings.seedImageSwatches) {
        settings.seedImageSwatches.hashCode()
    }
    val customThemeActive = settings.useCustomTheme || systemTheme == null

    LaunchedEffect(settings.customSeedArgb, imagePalette, imageSeedHash, systemTheme, isDark) {
        prewarmPalettePreviewSources(
            customSeedColor = settings.customSeedColor,
            imagePalette = imagePalette,
            imageSeedHash = imageSeedHash,
            systemTheme = systemTheme,
            isDark = isDark,
        )
    }

    val onSelectThemeMode: (AppThemeMode) -> Unit = remember(settingsStore) {
        { mode -> settingsStore?.update { it.copy(themeMode = mode) } }
    }
    val onToggleCustomTheme: (Boolean) -> Unit = remember(settingsStore) {
        { enabled -> settingsStore?.update { it.copy(useCustomTheme = enabled) } }
    }
    val onSelectSeedSource: (AppThemeSeedSource) -> Unit = remember(settingsStore, launchImagePicker) {
        { source ->
            val snapshot = settingsStore?.snapshot
            val currentSwatchesEmpty = snapshot?.seedImageSwatches.isNullOrEmpty()
            if (source == AppThemeSeedSource.Image && currentSwatchesEmpty) {
                launchImagePicker()
            } else if (snapshot?.themeSeedSource != source) {
                settingsStore?.update { it.copy(themeSeedSource = source) }
            }
        }
    }
    val onSelectSeedColor: (Long) -> Unit = remember(settingsStore) {
        { argb ->
            settingsStore?.update { it.copy(themeSeedSource = AppThemeSeedSource.Color, customSeedArgb = argb) }
        }
    }
    val onOpenColorPicker: () -> Unit = remember { { colorPickerOpen = true } }
    val onClearImage: () -> Unit = remember(settingsStore) { { settingsStore?.clearSeedImage() } }
    val onSelectDynamicPageColorMode: (DynamicPageColorMode) -> Unit = remember(settingsStore) {
        { mode -> settingsStore?.update { it.copy(dynamicPageColorMode = mode) } }
    }
    val onToggleDynamicPlayerColors: (Boolean) -> Unit = remember(settingsStore) {
        { enabled ->
            val nextSource = if (enabled) PlayerColorSource.CoverArt else PlayerColorSource.AppColors
            settingsStore?.update { it.copy(playerColorSource = nextSource) }
        }
    }
    val onSelectGenerator: (AppThemeGenerator) -> Unit = remember(settingsStore) {
        { generator -> settingsStore?.update { it.copy(themeGenerator = generator) } }
    }
    val onToggleAmoled: (Boolean) -> Unit = remember(settingsStore) {
        { enabled -> settingsStore?.update { it.copy(amoledEnabled = enabled) } }
    }
    val onToggleNativeTitleBar: (Boolean) -> Unit = remember(settingsStore) {
        { enabled -> settingsStore?.update { it.copy(nativeTitleBar = enabled) } }
    }
    val onToggleSystemTray: (Boolean) -> Unit = remember(settingsStore) {
        { enabled -> settingsStore?.update { it.copy(systemTrayEnabled = enabled) } }
    }
    val onSelectTrayIconColor: (TrayIconColor) -> Unit = remember(settingsStore) {
        { color -> settingsStore?.update { it.copy(trayIconColor = color) } }
    }
    val onSelectPlayerStyle: (SongItemTheme) -> Unit = remember(settingsStore) {
        { style -> settingsStore?.update { it.copy(songItemTheme = style) } }
    }
    val onToggleWavyTimeline: (Boolean) -> Unit = remember(settingsStore) {
        { enabled -> settingsStore?.update { it.copy(wavyTimelineEnabled = enabled) } }
    }
    val onToggleKineticShapes: (Boolean) -> Unit = remember(settingsStore) {
        { enabled -> settingsStore?.update { it.copy(kineticShapesEnabled = enabled) } }
    }
    val onToggleBouncyAnimations: (Boolean) -> Unit = remember(settingsStore) {
        { enabled -> settingsStore?.update { it.copy(bouncyAnimationsEnabled = enabled) } }
    }
    val onCommitUiZoomPercent: (Int) -> Unit = remember(settingsStore) {
        { percent ->
            val clamped = percent.coerceIn(MIN_UI_ZOOM_PERCENT, MAX_UI_ZOOM_PERCENT)
            settingsStore?.update { it.copy(uiZoomPercent = clamped) }
        }
    }

    val cardElevation = CardDefaults.cardElevation(defaultElevation = 0.dp)

    SettingsSubPageScaffold(
        section = AppSettingsSection.LookAndFeel,
        icon = Res.drawable.ic_palette,
        targetKey = targetKey,
        modifier = modifier,
    ) { listState ->
        lookColorsGroup(
            listState = listState,
            settings = settings,
            systemTheme = systemTheme,
            customThemeActive = customThemeActive,
            appTargetScheme = colorSourceTargetScheme,
            imagePalette = imagePalette,
            imageSeedHash = imageSeedHash,
            seedImageBitmap = seedImageBitmap,
            imageProcessing = imageProcessing,
            currentArtworkUri = currentArtworkUri,
            currentPlayerBitmap = preparedPlayerArtwork?.bitmap,
            currentArtworkPalette = preparedPlayerArtwork?.palette,
            isDark = isDark,
            cardElevation = cardElevation,
            onSelectThemeMode = onSelectThemeMode,
            onToggleCustomTheme = onToggleCustomTheme,
            onSelectSeedSource = onSelectSeedSource,
            onSelectSeedColor = onSelectSeedColor,
            onOpenColorPicker = onOpenColorPicker,
            onPickImage = launchImagePicker,
            onClearImage = onClearImage,
            onSelectDynamicPageColorMode = onSelectDynamicPageColorMode,
            onToggleDynamicPlayerColors = onToggleDynamicPlayerColors,
            onSelectGenerator = onSelectGenerator,
            onToggleAmoled = onToggleAmoled,
        )
        lookPlayerGroup(
            listState = listState,
            settings = settings,
            isDark = isDark,
            appTargetScheme = appTargetScheme,
            currentArtworkUri = currentArtworkUri,
            currentFluidArtwork = currentFluidArtwork,
            currentArtworkPalette = preparedPlayerArtwork?.palette,
            onSelectPlayerStyle = onSelectPlayerStyle,
            onToggleWavyTimeline = onToggleWavyTimeline,
        )
        lookVisualsGroup(
            listState = listState,
            settings = settings,
            motionEffects = motionEffects,
            cardElevation = cardElevation,
            onToggleKineticShapes = onToggleKineticShapes,
            onToggleBouncyAnimations = onToggleBouncyAnimations,
        )
        lookDisplayGroup(
            listState = listState,
            settings = settings,
            cardElevation = cardElevation,
            onCommitUiZoomPercent = onCommitUiZoomPercent,
        )
        if (nativeTitleBarSupported || trayIconSupported) {
            lookDesktopGroup(
                listState = listState,
                settings = settings,
                nativeTitleBarSupported = nativeTitleBarSupported,
                trayIconSupported = trayIconSupported,
                cardElevation = cardElevation,
                onToggleNativeTitleBar = onToggleNativeTitleBar,
                onToggleSystemTray = onToggleSystemTray,
                onSelectTrayIconColor = onSelectTrayIconColor,
            )
        }
    }

    if (colorPickerOpen) {
        SeedColorPickerSheet(
            initialColor = settings.customSeedColor,
            generator = settings.themeGenerator,
            isDark = isDark,
            onDismiss = { colorPickerOpen = false },
            onApply = { chosen ->
                val argb = chosen.toArgb().toLong() and 0xFFFFFFFFL
                settingsStore?.update {
                    it.copy(
                        useCustomTheme = true,
                        themeSeedSource = AppThemeSeedSource.Color,
                        customSeedArgb = argb,
                    )
                }
            },
        )
    }
}

private suspend fun applyPickedSeedImage(
    settingsStore: AppSettingsStore?,
    picked: PickedExtensionFile,
) {
    val store = settingsStore ?: return
    store.runDetached {
        val processed = extractSeedImagePalette(picked.bytes)
        withContext(Dispatchers.Main.immediate) {
            store.setSeedImage(
                fileName = picked.fileName,
                thumbnailBytes = processed.first,
                swatches = processed.second,
            )
        }
    }
}

private fun LazyListScope.lookColorsGroup(
    listState: LazyListState,
    settings: AppSettingsSnapshot,
    systemTheme: PlatformSystemTheme?,
    customThemeActive: Boolean,
    appTargetScheme: ColorScheme,
    imagePalette: Palette?,
    imageSeedHash: Int,
    seedImageBitmap: ImageBitmap?,
    imageProcessing: Boolean,
    currentArtworkUri: String?,
    currentPlayerBitmap: ImageBitmap?,
    currentArtworkPalette: Palette?,
    isDark: Boolean,
    cardElevation: CardElevation,
    onSelectThemeMode: (AppThemeMode) -> Unit,
    onToggleCustomTheme: (Boolean) -> Unit,
    onSelectSeedSource: (AppThemeSeedSource) -> Unit,
    onSelectSeedColor: (Long) -> Unit,
    onOpenColorPicker: () -> Unit,
    onPickImage: () -> Unit,
    onClearImage: () -> Unit,
    onSelectDynamicPageColorMode: (DynamicPageColorMode) -> Unit,
    onToggleDynamicPlayerColors: (Boolean) -> Unit,
    onSelectGenerator: (AppThemeGenerator) -> Unit,
    onToggleAmoled: (Boolean) -> Unit,
) {
    val cardModifier = Modifier.padding(horizontal = MaterialGroupDefaults.HorizontalPadding)
    val showPaletteStyle = customThemeActive ||
        settings.dynamicPageColorMode != DynamicPageColorMode.ColorSource
    val dynamicPlayerColors = settings.playerColorSource == PlayerColorSource.CoverArt
    settingsSectionHeading(listState, "look-colors-header", "Colors", topSpace = false)
    materialGroup(
        lazyListState = listState,
        roundedCornerRadius = MaterialGroupDefaults.OuterRadius,
        gap = MaterialGroupDefaults.CardGap,
        defaultCardColors = { MaterialGroupDefaults.surfaceCardColors() },
    ) {
        card(
            key = "look-theme-mode",
            contentType = "settings-theme-mode",
            elevation = cardElevation,
            modifier = cardModifier,
        ) {
            ThemeModeIconRow(
                selected = settings.themeMode,
                onSelect = onSelectThemeMode,
            )
        }
        card(
            key = "look-amoled",
            contentType = "settings-switch",
            elevation = cardElevation,
            modifier = cardModifier,
        ) {
            EchoSwitchSettingRow(
                title = "Amoled",
                summary = "Pitch black dark, flashbang light",
                checked = settings.amoledEnabled,
                onCheckedChange = onToggleAmoled,
            )
        }
        card(
            key = "look-custom-theme-toggle",
            contentType = "settings-custom-theme",
            elevation = cardElevation,
            modifier = cardModifier,
        ) {
            CustomThemeExpandableCard(
                settings = settings,
                systemTheme = systemTheme,
                customThemeActive = customThemeActive,
                seedImageBitmap = seedImageBitmap,
                imageProcessing = imageProcessing,
                onToggleCustomTheme = onToggleCustomTheme,
                onSelectSeedSource = onSelectSeedSource,
                onSelectSeedColor = onSelectSeedColor,
                onOpenColorPicker = onOpenColorPicker,
                onPickImage = onPickImage,
                onClearImage = onClearImage,
            )
        }
        card(
            key = "look-dynamic-page-colors",
            contentType = "settings-dynamic-page-palette",
            elevation = cardElevation,
            modifier = cardModifier,
        ) {
            DynamicPageColorsAndPaletteCard(
                settings = settings,
                systemTheme = systemTheme,
                customThemeActive = customThemeActive,
                showPaletteStyle = showPaletteStyle,
                appTargetScheme = appTargetScheme,
                imagePalette = imagePalette,
                imageSeedHash = imageSeedHash,
                currentArtworkUri = currentArtworkUri,
                currentPlayerBitmap = currentPlayerBitmap,
                currentArtworkPalette = currentArtworkPalette,
                isDark = isDark,
                onSelectDynamicPageColorMode = onSelectDynamicPageColorMode,
                onSelectGenerator = onSelectGenerator,
            )
        }
        card(
            key = "look-dynamic-player-colors",
            contentType = "settings-switch",
            elevation = cardElevation,
            modifier = cardModifier,
        ) {
            EchoSwitchSettingRow(
                title = "Dynamic player colors",
                summary = "Match player to cover art",
                checked = dynamicPlayerColors,
                onCheckedChange = onToggleDynamicPlayerColors,
            )
        }
    }
}

@Composable
private fun CustomThemeExpandableCard(
    settings: AppSettingsSnapshot,
    systemTheme: PlatformSystemTheme?,
    customThemeActive: Boolean,
    seedImageBitmap: ImageBitmap?,
    imageProcessing: Boolean,
    onToggleCustomTheme: (Boolean) -> Unit,
    onSelectSeedSource: (AppThemeSeedSource) -> Unit,
    onSelectSeedColor: (Long) -> Unit,
    onOpenColorPicker: () -> Unit,
    onPickImage: () -> Unit,
    onClearImage: () -> Unit,
) {
    val enterTransition = fadeIn(motionScheme.defaultEffectsSpec()) +
        expandVertically(motionScheme.defaultSpatialSpec())
    val exitTransition = fadeOut(motionScheme.fastEffectsSpec()) +
        shrinkVertically(motionScheme.defaultSpatialSpec())

    Column(modifier = Modifier.fillMaxWidth()) {
        if (systemTheme != null) {
            EchoSwitchSettingRow(
                title = "Custom theme",
                summary = if (settings.useCustomTheme) null else "Following system colors",
                checked = settings.useCustomTheme,
                onCheckedChange = onToggleCustomTheme,
            )
        }
        AnimatedVisibility(
            visible = customThemeActive,
            enter = enterTransition,
            exit = exitTransition,
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (systemTheme != null) {
                    HorizontalDivider(
                        color = colorScheme.outlineVariant.copy(alpha = 0.4f),
                    )
                }
                CustomColorSourceCard(
                    settings = settings,
                    systemTheme = systemTheme,
                    seedImageBitmap = seedImageBitmap,
                    imageProcessing = imageProcessing,
                    onSelectSeedSource = onSelectSeedSource,
                    onSelectSeedColor = onSelectSeedColor,
                    onOpenColorPicker = onOpenColorPicker,
                    onPickImage = onPickImage,
                    onClearImage = onClearImage,
                )
            }
        }
    }
}

private fun LazyListScope.lookPlayerGroup(
    listState: LazyListState,
    settings: AppSettingsSnapshot,
    isDark: Boolean,
    appTargetScheme: ColorScheme,
    currentArtworkUri: String?,
    currentFluidArtwork: ImageBitmap?,
    currentArtworkPalette: Palette?,
    onSelectPlayerStyle: (SongItemTheme) -> Unit,
    onToggleWavyTimeline: (Boolean) -> Unit,
) {
    val dynamicPlayerColors = settings.playerColorSource == PlayerColorSource.CoverArt
    settingsSectionHeading(listState, "look-player-header", "Player Style", topSpace = true)
    item(
        key = "look-player-style",
        contentType = "settings-player-style-previews",
    ) {
        PlayerStylePreviewRow(
            selected = settings.songItemTheme,
            dynamicColors = dynamicPlayerColors,
            amoledEnabled = settings.amoledEnabled,
            isDark = isDark,
            appTargetScheme = appTargetScheme,
            artworkSeed = currentArtworkUri.hashCode(),
            fluidArtwork = currentFluidArtwork,
            artworkPalette = currentArtworkPalette,
            onSelect = onSelectPlayerStyle,
            modifier = Modifier
                .fillMaxWidth()
                .stickyHeaderEdgeMask(
                    state = listState,
                    key = "look-player-style",
                    clipAfterContentPadding = true,
                )
                .padding(horizontal = 16.dp),
        )
    }
    settingsSectionHeading(listState, "look-timeline-header", "Timeline Style", topSpace = true)
    item(
        key = "look-timeline-style",
        contentType = "settings-timeline-style-previews",
    ) {
        TimelineStyleSelector(
            wavyEnabled = settings.wavyTimelineEnabled,
            onSelect = onToggleWavyTimeline,
            modifier = Modifier
                .fillMaxWidth()
                .stickyHeaderEdgeMask(
                    state = listState,
                    key = "look-timeline-style",
                    clipAfterContentPadding = true,
                )
                .padding(horizontal = 16.dp),
        )
    }
}

private fun LazyListScope.lookVisualsGroup(
    listState: LazyListState,
    settings: AppSettingsSnapshot,
    motionEffects: MotionEffectsSettings,
    cardElevation: CardElevation,
    onToggleKineticShapes: (Boolean) -> Unit,
    onToggleBouncyAnimations: (Boolean) -> Unit,
) {
    val cardModifier = Modifier.padding(horizontal = MaterialGroupDefaults.HorizontalPadding)
    settingsSectionHeading(listState, "look-visuals-header", "Visuals & Motion", topSpace = true)
    materialGroup(
        lazyListState = listState,
        roundedCornerRadius = MaterialGroupDefaults.OuterRadius,
        gap = MaterialGroupDefaults.CardGap,
        defaultCardColors = { MaterialGroupDefaults.surfaceCardColors() },
    ) {
        card(
            key = "look-abstract-shapes",
            contentType = "settings-switch",
            elevation = cardElevation,
            modifier = cardModifier,
        ) {
            EchoSwitchSettingRow(
                title = "Abstract Shapes",
                summary = "Funky blobs in headers & player",
                checked = settings.kineticShapesEnabled,
                onCheckedChange = onToggleKineticShapes,
            )
        }
        card(
            key = "look-bouncy-animations",
            contentType = "settings-switch",
            elevation = cardElevation,
            modifier = cardModifier,
        ) {
            EchoSwitchSettingRow(
                title = "Bouncy Animations",
                summary = "Boingy spring physics",
                checked = settings.bouncyAnimationsEnabled,
                onCheckedChange = onToggleBouncyAnimations,
            )
        }
        if (motionEffects.supported) {
            card(
                key = "look-motion-effects",
                contentType = "settings-switch",
                elevation = cardElevation,
                modifier = cardModifier,
            ) {
                EchoSwitchSettingRow(
                    title = "Device motion",
                    summary = motionEffects.explanation ?: "Player reacts when you tilt",
                    checked = settings.motionEffectsEnabled,
                    onCheckedChange = { enabled -> motionEffects.setEnabled(enabled) },
                )
            }
        }
    }
}

private fun LazyListScope.lookDisplayGroup(
    listState: LazyListState,
    settings: AppSettingsSnapshot,
    cardElevation: CardElevation,
    onCommitUiZoomPercent: (Int) -> Unit,
) {
    val cardModifier = Modifier.padding(horizontal = MaterialGroupDefaults.HorizontalPadding)
    settingsSectionHeading(listState, "look-display-header", "Display", topSpace = true)
    materialGroup(
        lazyListState = listState,
        roundedCornerRadius = MaterialGroupDefaults.OuterRadius,
        gap = MaterialGroupDefaults.CardGap,
        defaultCardColors = { MaterialGroupDefaults.surfaceCardColors() },
    ) {
        card(
            key = "look-ui-zoom",
            contentType = "settings-slider",
            elevation = cardElevation,
            modifier = cardModifier,
        ) {
            EchoSliderSettingRow(
                title = "Zoom (DPI)",
                summary = "Make stuff bigger or smol",
                value = settings.uiZoomPercent.coerceIn(MIN_UI_ZOOM_PERCENT, MAX_UI_ZOOM_PERCENT),
                min = MIN_UI_ZOOM_PERCENT,
                max = MAX_UI_ZOOM_PERCENT,
                step = UI_ZOOM_PERCENT_STEP,
                stateKey = "look-ui-zoom",
                valueLabel = { percent -> "$percent%" },
                onValueCommit = onCommitUiZoomPercent,
            )
        }
    }
}

private fun LazyListScope.lookDesktopGroup(
    listState: LazyListState,
    settings: AppSettingsSnapshot,
    nativeTitleBarSupported: Boolean,
    trayIconSupported: Boolean,
    cardElevation: CardElevation,
    onToggleNativeTitleBar: (Boolean) -> Unit,
    onToggleSystemTray: (Boolean) -> Unit,
    onSelectTrayIconColor: (TrayIconColor) -> Unit,
) {
    val cardModifier = Modifier.padding(horizontal = MaterialGroupDefaults.HorizontalPadding)
    settingsSectionHeading(listState, "look-desktop-header", "Desktop", topSpace = true)
    materialGroup(
        lazyListState = listState,
        roundedCornerRadius = MaterialGroupDefaults.OuterRadius,
        gap = MaterialGroupDefaults.CardGap,
        defaultCardColors = { MaterialGroupDefaults.surfaceCardColors() },
    ) {
        if (nativeTitleBarSupported) {
            card(
                key = "look-native-titlebar",
                contentType = "settings-switch",
                elevation = cardElevation,
                modifier = cardModifier,
            ) {
                EchoSwitchSettingRow(
                    title = "Native titlebar",
                    summary = "Use OS window bar",
                    checked = settings.nativeTitleBar,
                    onCheckedChange = onToggleNativeTitleBar,
                )
            }
        }
        if (trayIconSupported) {
            card(
                key = "look-system-tray",
                contentType = "settings-switch",
                elevation = cardElevation,
                modifier = cardModifier,
            ) {
                EchoSwitchSettingRow(
                    title = "System tray",
                    summary = "Hide in tray on close",
                    checked = settings.systemTrayEnabled,
                    onCheckedChange = onToggleSystemTray,
                )
            }
            if (settings.systemTrayEnabled) {
                card(
                    key = "look-tray-icon-color",
                    contentType = "settings-tray-icon-color",
                    elevation = cardElevation,
                    modifier = cardModifier,
                ) {
                    TrayIconColorSettingRow(
                        selected = settings.trayIconColor,
                        onSelect = onSelectTrayIconColor,
                    )
                }
            }
        }
    }
}

@Composable
private fun ThemeModeIconRow(
    selected: AppThemeMode,
    onSelect: (AppThemeMode) -> Unit,
) {
    val modes = remember { AppThemeMode.entries }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = "Theme",
                style = typography.titleSmall,
                fontWeight = FontWeight.Medium,
                color = colorScheme.onSurface,
            )
            Text(
                text = selected.label,
                style = typography.bodySmall,
                color = colorScheme.primary,
            )
        }
        LookSegmentedToggleRow(
            options = modes,
            selected = selected,
            onSelect = onSelect,
            allowReselect = false,
            contentPadding = PaddingValues(0.dp),
            buttonModifier = { mode ->
                Modifier
                    .size(width = 46.dp, height = 40.dp)
                    .semantics { contentDescription = mode.label }
            },
        ) { mode ->
            Icon(
                painter = painterResource(mode.iconResource()),
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

private fun AppThemeMode.iconResource(): DrawableResource = when (this) {
    AppThemeMode.System -> Res.drawable.ic_brightness_auto
    AppThemeMode.Light -> Res.drawable.ic_light_mode
    AppThemeMode.Dark -> Res.drawable.ic_dark_mode
}

@Composable
private fun TrayIconColorSettingRow(
    selected: TrayIconColor,
    onSelect: (TrayIconColor) -> Unit,
) {
    val options = remember { TrayIconColor.entries }
    val logoPainter = painterResource(Res.drawable.ic_app_logo)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "Tray icon color",
            style = typography.titleSmall,
            fontWeight = FontWeight.Medium,
            color = colorScheme.onSurface,
        )
        LookSegmentedToggleRow(
            options = options,
            selected = selected,
            onSelect = onSelect,
            allowReselect = false,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            modifier = Modifier.fillMaxWidth(),
            buttonModifier = {
                Modifier
                    .weight(1f)
                    .height(48.dp)
            },
        ) { option ->
            TrayIconColorPreview(option = option, logoPainter = logoPainter)
            Spacer(Modifier.width(8.dp))
            Text(
                text = option.label,
                style = typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun TrayIconColorPreview(
    option: TrayIconColor,
    logoPainter: Painter,
) {
    val backgroundColor = when (option) {
        TrayIconColor.Colored -> Color(0xFF111111)
        TrayIconColor.White -> Color(0xFF1F2229)
        TrayIconColor.Black -> Color(0xFFF3F4F6)
    }
    val borderColor = when (option) {
        TrayIconColor.Colored -> Color.White.copy(alpha = 0.22f)
        TrayIconColor.White -> Color.White.copy(alpha = 0.22f)
        TrayIconColor.Black -> Color.Black.copy(alpha = 0.16f)
    }
    val colorFilter = when (option) {
        TrayIconColor.Colored -> null
        TrayIconColor.White -> ColorFilter.tint(Color.White)
        TrayIconColor.Black -> ColorFilter.tint(Color.Black)
    }
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(backgroundColor)
            .border(0.75.dp, borderColor, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = logoPainter,
            contentDescription = null,
            colorFilter = colorFilter,
            modifier = Modifier.size(24.dp),
        )
    }
}
