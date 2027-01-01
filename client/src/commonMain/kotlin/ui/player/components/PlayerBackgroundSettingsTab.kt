package dev.brahmkshatriya.echo.app.ui.player.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.extensions.ExtensionBackgroundCandidate
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.extensions.TrackCanvasBackgroundCandidate
import dev.brahmkshatriya.echo.app.storage.PersistedTrackBackgroundChoice
import dev.brahmkshatriya.echo.app.ui.components.CustomShaderBackground
import dev.brahmkshatriya.echo.app.ui.components.ExtensionIcon
import dev.brahmkshatriya.echo.app.ui.components.MaterialGroupDefaults
import dev.brahmkshatriya.echo.app.ui.feed.EchoImageSource
import dev.brahmkshatriya.echo.app.ui.feed.SheetGroupOuterRadius
import dev.brahmkshatriya.echo.app.ui.player.artwork.LocalPlayerArtwork
import dev.brahmkshatriya.echo.app.ui.player.artwork.MAX_PLAYER_ARTWORK_SIZE
import dev.brahmkshatriya.echo.app.ui.player.artwork.rememberPlayerArtwork
import dev.brahmkshatriya.echo.app.ui.player.song.TrackBackgroundController
import dev.brahmkshatriya.echo.app.ui.theme.LocalAppColorScheme
import dev.brahmkshatriya.echo.app.ui.theme.LocalIsDarkTheme
import dev.brahmkshatriya.echo.app.ui.theme.LocalPlayerColorSource
import dev.brahmkshatriya.echo.app.ui.theme.PlayerColorSource
import dev.brahmkshatriya.echo.app.ui.theme.ShaderBG
import dev.brahmkshatriya.echo.app.ui.theme.SongItemTheme
import dev.brahmkshatriya.echo.models.BackgroundMedia
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_app_logo
import echo.client.generated.resources.ic_check
import echo.client.generated.resources.ic_image
import echo.client.generated.resources.ic_music
import echo.client.generated.resources.ic_play_circle
import echo.client.generated.resources.ic_visibility_off
import org.jetbrains.compose.resources.painterResource

private val BuiltInStylesOrder = listOf(
    SongItemTheme.Colorful,
    SongItemTheme.Surface,
    SongItemTheme.Shader,
)

private sealed interface VisualSourceBadge {
    data object BuiltIn : VisualSourceBadge
    data object Track : VisualSourceBadge
    data class Extension(val extension: ManagedExtension?) : VisualSourceBadge
}

@Composable
internal fun PlayerBackgroundTabContent(
    controller: TrackBackgroundController?,
    mediaArtworkUri: String?,
    isKineticMode: Boolean,
    fallbackBuiltInTheme: SongItemTheme,
    onFallbackBuiltInSelected: (SongItemTheme) -> Unit,
) {
    val windowSize = LocalWindowInfo.current.containerDpSize
    val windowRatio = remember(windowSize) {
        if (windowSize.height > 0.dp && windowSize.width > 0.dp) {
            (windowSize.width / windowSize.height).coerceIn(0.45f, 1.85f)
        } else {
            0.56f
        }
    }
    val cardHeight = if (windowRatio >= 1f) 92.dp else 132.dp
    val cardWidth = (cardHeight * windowRatio).coerceIn(68.dp, 168.dp)

    val isDark = LocalIsDarkTheme.current
    val useArtworkColors = LocalPlayerColorSource.current.value == PlayerColorSource.CoverArt
    val appSurfaceColor = LocalAppColorScheme.current?.surface ?: colorScheme.surface.copy(alpha = 1f)
    val preparedFluid = rememberPlayerArtwork(
        model = mediaArtworkUri,
        maxSize = MAX_PLAYER_ARTWORK_SIZE.dp,
        generateTheme = false,
        prepareFluidBackground = true,
    )
    val fluidArtwork = if (isDark) preparedFluid?.fluidBitmap else preparedFluid?.lightFluidBitmap

    val effectiveBackdropChoice = controller?.effectiveBackdropChoice
        ?: PersistedTrackBackgroundChoice.BuiltIn(fallbackBuiltInTheme)
    val selectedCanvasChoice = controller?.selectedCanvasChoice

    val shaderExtBackgrounds = controller?.shaderExtensionBackgrounds.orEmpty()
    val trackCanvases = controller?.trackCanvases.orEmpty()
    val canvasExtBackgrounds = controller?.canvasExtensionBackgrounds.orEmpty()
    val extensionComponent = LocalExtensionComponent.current

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        BackgroundSectionHeader(title = "Backdrop")
        BackdropCardsRow(
            cardWidth = cardWidth,
            cardHeight = cardHeight,
            effectiveBackdropChoice = effectiveBackdropChoice,
            shaderExtBackgrounds = shaderExtBackgrounds,
            appSurfaceColor = appSurfaceColor,
            fluidArtwork = fluidArtwork,
            useArtworkColors = useArtworkColors,
            controller = controller,
            onFallbackBuiltInSelected = onFallbackBuiltInSelected,
            extensionLookup = { id -> extensionComponent.get(id) },
            extensionRegistryKey = extensionComponent.extensions,
        )

        if (controller != null && (trackCanvases.isNotEmpty() || canvasExtBackgrounds.isNotEmpty())) {
            BackgroundSectionHeader(title = "Canvas")
            CanvasCardsRow(
                cardWidth = cardWidth,
                cardHeight = cardHeight,
                selectedCanvasChoice = selectedCanvasChoice,
                trackCanvases = trackCanvases,
                canvasExtBackgrounds = canvasExtBackgrounds,
                controller = controller,
                extensionLookup = { id -> extensionComponent.get(id) },
                extensionRegistryKey = extensionComponent.extensions,
            )
        }

        if (controller?.isLoadingCandidates == true && trackCanvases.isEmpty() && canvasExtBackgrounds.isEmpty() && shaderExtBackgrounds.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                LoadingIndicator(modifier = Modifier.size(18.dp))
            }
        }

        if (controller != null && isKineticMode) {
            BackgroundOverlayToggles(controller = controller)
        }
    }
}

@Composable
private fun BackdropCardsRow(
    cardWidth: Dp,
    cardHeight: Dp,
    effectiveBackdropChoice: PersistedTrackBackgroundChoice,
    shaderExtBackgrounds: List<ExtensionBackgroundCandidate>,
    appSurfaceColor: Color,
    fluidArtwork: ImageBitmap?,
    useArtworkColors: Boolean,
    controller: TrackBackgroundController?,
    onFallbackBuiltInSelected: (SongItemTheme) -> Unit,
    extensionLookup: (String) -> ManagedExtension?,
    extensionRegistryKey: Any,
) {
    LazyRow(
        modifier = Modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(horizontal = 2.dp),
    ) {
        items(
            items = BuiltInStylesOrder,
            key = { "builtin:${it.name}" },
        ) { style ->
            val isSelected = effectiveBackdropChoice is PersistedTrackBackgroundChoice.BuiltIn &&
                effectiveBackdropChoice.theme == style
            BackgroundPreviewCard(
                title = style.backgroundPickerLabel(),
                width = cardWidth,
                height = cardHeight,
                selected = isSelected,
                loading = false,
                sourceBadge = VisualSourceBadge.BuiltIn,
                onClick = {
                    controller?.selectBuiltInBackdrop(style) ?: onFallbackBuiltInSelected(style)
                },
            ) {
                BuiltInStyleCardVisual(
                    style = style,
                    scheme = colorScheme,
                    appSurfaceColor = appSurfaceColor,
                    fluidArtwork = fluidArtwork,
                    useArtworkColors = useArtworkColors,
                )
            }
        }
        items(
            items = shaderExtBackgrounds,
            key = { "shader:${it.providerExtensionId}:${it.background.id}" },
        ) { item ->
            val isSelected = effectiveBackdropChoice is PersistedTrackBackgroundChoice.Extension &&
                effectiveBackdropChoice.providerExtensionId == item.providerExtensionId &&
                effectiveBackdropChoice.backgroundId == item.background.id
            val providerExt = remember(item.providerExtensionId, extensionRegistryKey) {
                extensionLookup(item.providerExtensionId)
            }
            BackgroundPreviewCard(
                title = item.background.title,
                width = cardWidth,
                height = cardHeight,
                selected = isSelected,
                loading = isSelected && controller?.isResolvingBackdrop == true,
                sourceBadge = VisualSourceBadge.Extension(providerExt),
                onClick = { controller?.selectExtensionBackdrop(item) },
            ) {
                ExtensionBackgroundCardVisual(candidate = item)
            }
        }
    }
}

@Composable
private fun CanvasCardsRow(
    cardWidth: Dp,
    cardHeight: Dp,
    selectedCanvasChoice: PersistedTrackBackgroundChoice?,
    trackCanvases: List<TrackCanvasBackgroundCandidate>,
    canvasExtBackgrounds: List<ExtensionBackgroundCandidate>,
    controller: TrackBackgroundController,
    extensionLookup: (String) -> ManagedExtension?,
    extensionRegistryKey: Any,
) {
    LazyRow(
        modifier = Modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(horizontal = 2.dp),
    ) {
        item(key = "canvas:off") {
            BackgroundPreviewCard(
                title = "Off",
                width = cardWidth,
                height = cardHeight,
                selected = selectedCanvasChoice == null,
                loading = false,
                sourceBadge = null,
                onClick = { controller.disableCanvas() },
            ) {
                CanvasOffCardVisual()
            }
        }
        items(
            items = trackCanvases,
            key = { "canvas:${it.streamable.id}" },
        ) { canvas ->
            val isSelected = selectedCanvasChoice is PersistedTrackBackgroundChoice.TrackCanvas &&
                selectedCanvasChoice.streamableId == canvas.streamable.id
            BackgroundPreviewCard(
                title = canvas.title,
                width = cardWidth,
                height = cardHeight,
                selected = isSelected,
                loading = isSelected && controller.isResolvingCanvas,
                sourceBadge = VisualSourceBadge.Track,
                onClick = { controller.selectTrackCanvas(canvas) },
            ) {
                TrackCanvasCardVisual(canvas = canvas)
            }
        }
        items(
            items = canvasExtBackgrounds,
            key = { "extcanvas:${it.providerExtensionId}:${it.background.id}" },
        ) { item ->
            val isSelected = selectedCanvasChoice is PersistedTrackBackgroundChoice.Extension &&
                selectedCanvasChoice.providerExtensionId == item.providerExtensionId &&
                selectedCanvasChoice.backgroundId == item.background.id
            val providerExt = remember(item.providerExtensionId, extensionRegistryKey) {
                extensionLookup(item.providerExtensionId)
            }
            BackgroundPreviewCard(
                title = item.background.title,
                width = cardWidth,
                height = cardHeight,
                selected = isSelected,
                loading = isSelected && controller.isResolvingCanvas,
                sourceBadge = VisualSourceBadge.Extension(providerExt),
                onClick = { controller.selectExtensionCanvas(item) },
            ) {
                ExtensionBackgroundCardVisual(candidate = item)
            }
        }
    }
}

@Composable
private fun CanvasOffCardVisual() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(Res.drawable.ic_visibility_off),
            contentDescription = null,
            tint = colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
private fun BackgroundSectionHeader(title: String) {
    Text(
        text = title,
        style = typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
        color = colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(horizontal = 2.dp),
    )
}

@Composable
private fun BackgroundPreviewCard(
    title: String,
    width: Dp,
    height: Dp,
    selected: Boolean,
    loading: Boolean,
    sourceBadge: VisualSourceBadge?,
    onClick: () -> Unit,
    previewContent: @Composable () -> Unit,
) {
    val cardShape = RoundedCornerShape(14.dp)
    val border = if (selected) {
        BorderStroke(2.dp, colorScheme.primary)
    } else {
        BorderStroke(1.dp, colorScheme.outlineVariant.copy(alpha = 0.55f))
    }
    Column(
        modifier = Modifier
            .width(width)
            .clip(RoundedCornerShape(14.dp))
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics(mergeDescendants = true) {
                this.selected = selected
            },
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Surface(
            modifier = Modifier.size(width = width, height = height),
            shape = cardShape,
            border = border,
            color = colorScheme.surfaceContainerHigh,
        ) {
            Box(Modifier.fillMaxSize()) {
                previewContent()
                BackgroundPreviewCardOverlay(
                    sourceBadge = sourceBadge,
                    selected = selected,
                    loading = loading,
                )
            }
        }
        Text(
            text = title,
            style = typography.labelMedium.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            ),
            color = if (selected) colorScheme.primary else colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun BuiltInStyleCardVisual(
    style: SongItemTheme,
    scheme: ColorScheme,
    appSurfaceColor: Color,
    fluidArtwork: ImageBitmap?,
    useArtworkColors: Boolean,
) {
    when (style) {
        SongItemTheme.Colorful -> Box(
            modifier = Modifier
                .fillMaxSize()
                .background(scheme.primaryContainer),
        )

        SongItemTheme.Surface -> Box(
            modifier = Modifier
                .fillMaxSize()
                .background(appSurfaceColor),
        )

        SongItemTheme.Shader -> Box(modifier = Modifier.fillMaxSize()) {
            ShaderBG(
                colorScheme = scheme,
                artwork = fluidArtwork,
                useArtworkColors = useArtworkColors,
            )
        }
    }
}

@Composable
private fun TrackCanvasCardVisual(canvas: TrackCanvasBackgroundCandidate) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val preview = canvas.preview
        if (preview != null) {
            EchoImageSource(
                source = preview,
                contentDescription = canvas.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(Modifier.fillMaxSize().background(colorScheme.tertiaryContainer))
        }
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.45f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_play_circle),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun ExtensionBackgroundCardVisual(
    candidate: ExtensionBackgroundCandidate,
) {
    val bg = candidate.background
    val artwork = LocalPlayerArtwork.current
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when (val media = bg.media) {
            is BackgroundMedia.Shader -> {
                CustomShaderBackground(
                    sksl = media.sksl,
                    scheme = colorScheme,
                    artwork = artwork,
                    animate = true,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            is BackgroundMedia.Image -> {
                EchoImageSource(
                    source = bg.preview ?: media.source,
                    contentDescription = bg.title,
                    extensionPackageId = candidate.providerPackageId,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            is BackgroundMedia.Video -> {
                val preview = bg.preview
                if (preview != null) {
                    EchoImageSource(
                        source = preview,
                        contentDescription = bg.title,
                        extensionPackageId = candidate.providerPackageId,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Box(Modifier.fillMaxSize().background(colorScheme.secondaryContainer))
                }
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.45f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_play_circle),
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            null -> {
                val preview = bg.preview
                if (preview != null) {
                    EchoImageSource(
                        source = preview,
                        contentDescription = bg.title,
                        extensionPackageId = candidate.providerPackageId,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Box(Modifier.fillMaxSize().background(colorScheme.secondaryContainer))
                    Icon(
                        painter = painterResource(Res.drawable.ic_image),
                        contentDescription = null,
                        tint = colorScheme.onSecondaryContainer.copy(alpha = 0.85f),
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun BackgroundOverlayToggles(controller: TrackBackgroundController) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(MaterialGroupDefaults.CardGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BackgroundOverlayToggleButton(
            label = "Kinetic lyrics",
            checked = controller.effectiveShowKineticLyrics,
            onCheckedChange = controller::setShowKineticLyrics,
            shape = RoundedCornerShape(
                topStart = SheetGroupOuterRadius,
                bottomStart = SheetGroupOuterRadius,
                topEnd = 6.dp,
                bottomEnd = 6.dp,
            ),
            modifier = Modifier.weight(1f),
        )
        BackgroundOverlayToggleButton(
            label = "Abstract shapes",
            checked = controller.effectiveShowAbstractShapes,
            onCheckedChange = controller::setShowAbstractShapes,
            shape = RoundedCornerShape(
                topStart = 6.dp,
                bottomStart = 6.dp,
                topEnd = SheetGroupOuterRadius,
                bottomEnd = SheetGroupOuterRadius,
            ),
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun BackgroundOverlayToggleButton(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    shape: RoundedCornerShape,
    modifier: Modifier = Modifier,
) {
    val containerColor by animateColorAsState(
        targetValue = if (checked) colorScheme.secondaryContainer else colorScheme.surfaceContainerLow,
        animationSpec = motionScheme.fastEffectsSpec(),
        label = "BackgroundToggleContainer",
    )
    val contentColor by animateColorAsState(
        targetValue = if (checked) colorScheme.onSecondaryContainer else colorScheme.onSurfaceVariant,
        animationSpec = motionScheme.fastEffectsSpec(),
        label = "BackgroundToggleContent",
    )
    Surface(
        shape = shape,
        color = containerColor,
        contentColor = contentColor,
        modifier = modifier
            .height(48.dp)
            .clip(shape)
            .toggleable(
                value = checked,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        ) {
            AnimatedVisibility(visible = checked) {
                Icon(
                    painter = painterResource(Res.drawable.ic_check),
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
            }
            Text(
                text = label,
                style = typography.labelLarge.copy(
                    fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Medium,
                ),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

internal fun SongItemTheme.backgroundPickerLabel(): String = when (this) {
    SongItemTheme.Colorful -> "Colorful"
    SongItemTheme.Surface -> "Surface"
    SongItemTheme.Shader -> "Fluid"
}

@Composable
private fun BoxScope.BackgroundPreviewCardOverlay(
    sourceBadge: VisualSourceBadge?,
    selected: Boolean,
    loading: Boolean,
) {
    if (sourceBadge != null) {
        VisualSourceIconBadge(
            badge = sourceBadge,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(6.dp),
        )
    }
    if (loading) {
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.5f))
                .padding(6.dp),
        ) {
            LoadingIndicator(
                modifier = Modifier.size(18.dp),
                color = Color.White,
            )
        }
    } else if (selected) {
        Surface(
            shape = CircleShape,
            color = colorScheme.primary,
            contentColor = colorScheme.onPrimary,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(6.dp)
                .size(20.dp),
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(
                    painter = painterResource(Res.drawable.ic_check),
                    contentDescription = null,
                    modifier = Modifier.size(13.dp),
                )
            }
        }
    }
}

@Composable
private fun VisualSourceIconBadge(
    badge: VisualSourceBadge,
    modifier: Modifier = Modifier,
) {
    when (badge) {
        VisualSourceBadge.BuiltIn -> Box(
            modifier = modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.42f))
                .padding(3.dp),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painterResource(Res.drawable.ic_app_logo),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
            )
        }

        VisualSourceBadge.Track -> Box(
            modifier = modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.55f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_music),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(13.dp),
            )
        }

        is VisualSourceBadge.Extension -> Box(
            modifier = modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.48f))
                .padding(2.dp),
            contentAlignment = Alignment.Center,
        ) {
            val ext = badge.extension
            if (ext != null) {
                ExtensionIcon(
                    extension = ext,
                    modifier = Modifier.fillMaxSize().clip(CircleShape),
                    fallbackIconSize = 13.dp,
                )
            } else {
                Icon(
                    painter = painterResource(Res.drawable.ic_image),
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(13.dp),
                )
            }
        }
    }
}
