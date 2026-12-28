package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes.Companion.Circle
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.ui.Main
import dev.brahmkshatriya.echo.app.ui.feed.EchoImageSource
import dev.brahmkshatriya.echo.app.ui.feed.HeaderBackdropLayout
import dev.brahmkshatriya.echo.app.ui.feed.HeaderShapesBackdrop
import dev.brahmkshatriya.echo.app.ui.feed.HeaderTextBounds
import dev.brahmkshatriya.echo.app.ui.feed.bytesCacheKey
import dev.brahmkshatriya.echo.app.ui.feed.rememberCoverColorExtractPlugins
import dev.brahmkshatriya.echo.app.ui.feed.rememberDecodedImageBitmap
import dev.brahmkshatriya.echo.app.ui.feed.rememberExtractedBytesPalette
import dev.brahmkshatriya.echo.app.ui.feed.rememberExtractedCoverPalette
import dev.brahmkshatriya.echo.app.ui.feed.rememberHeaderShapeColors
import dev.brahmkshatriya.echo.app.ui.main.MainRoute
import dev.brahmkshatriya.echo.app.ui.player.artwork.categoryCardPalette
import dev.brahmkshatriya.echo.app.ui.player.artwork.seededCategorySeed
import dev.brahmkshatriya.echo.app.ui.theme.LocalSurfaceColor
import dev.brahmkshatriya.echo.models.Account
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.ImageSource
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_account_circle
import echo.client.generated.resources.ic_extension
import echo.client.generated.resources.ic_incognito
import org.jetbrains.compose.resources.painterResource

@Composable
fun ExtensionIcon(
    extension: ManagedExtension,
    modifier: Modifier = Modifier,
    fallbackIconSize: Dp = 20.dp,
) {
    val iconBytesHash = remember(extension.iconBytes) {
        extension.iconBytes?.contentHashCode()
    }
    ExtensionIcon(
        seedId = extension.id,
        name = extension.name,
        iconPath = extension.iconPath,
        modifier = modifier,
        fallbackIconSize = fallbackIconSize,
        iconBytes = extension.iconBytes,
        cacheKey = Triple(extension.id, extension.versionCode, iconBytesHash),
    )
}

@Composable
fun ExtensionIcon(
    seedId: String,
    name: String,
    iconPath: String?,
    modifier: Modifier = Modifier,
    fallbackIconSize: Dp = 20.dp,
    iconBytes: ByteArray? = null,
    cacheKey: Any? = iconPath,
) {
    val surfaceColor = LocalSurfaceColor.current
    val isDark = (if (surfaceColor != Color.Unspecified) surfaceColor else colorScheme.surface)
        .luminance() < 0.5f
    val fallbackPalette = remember(seedId, isDark) {
        seededCategorySeed(seedId.hashCode()).categoryCardPalette(isDark)
    }
    val decodedCacheKey = remember(cacheKey, iconBytes) {
        when {
            iconBytes == null -> null
            cacheKey != null -> cacheKey
            else -> bytesCacheKey(iconBytes)
        }
    }
    val decodedBitmap = rememberDecodedImageBitmap(
        cacheKey = decodedCacheKey,
    ) { iconBytes }
    val fallback: @Composable () -> Unit = {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(fallbackPalette.containerColor),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_extension),
                contentDescription = name,
                tint = fallbackPalette.contentColor,
                modifier = Modifier.size(fallbackIconSize),
            )
        }
    }
    val isHttpIcon = iconPath?.let { it.startsWith("http://") || it.startsWith("https://") } == true
    when {
        decodedBitmap != null -> {
            Image(
                bitmap = decodedBitmap,
                contentDescription = name,
                contentScale = ContentScale.Crop,
                filterQuality = FilterQuality.Medium,
                modifier = modifier,
            )
        }
        isHttpIcon -> {
            val extractPlugins = rememberCoverColorExtractPlugins("full" to iconPath)
            BetterImage(
                model = { iconPath },
                contentDescription = name,
                modifier = modifier,
                plugins = extractPlugins,
                content = fallback,
            )
        }
        else -> {
            Box(modifier = modifier, contentAlignment = Alignment.Center) {
                fallback()
            }
        }
    }
}

@Composable
fun AccountAvatar(
    account: Account?,
    incognito: Boolean,
    size: Dp,
) {
    EchoImageSource(
        source = account?.avatar,
        contentDescription = account?.name,
        modifier = Modifier.size(size).clip(Circle.toShape()),
        fallbackIcon = if (incognito) Res.drawable.ic_incognito else Res.drawable.ic_account_circle,
        fallbackIconFraction = 0.52f,
        fallbackIconTint = colorScheme.onSurfaceVariant,
    )
}

@Composable
fun rememberExtensionHeaderShapeColors(
    extension: ManagedExtension?,
    fallbackSeed: Int,
): List<Color> {
    val httpIconUrl = extension?.iconPath?.takeIf {
        it.startsWith("http://") || it.startsWith("https://")
    }
    val iconBytesHash = remember(extension?.iconBytes) {
        extension?.iconBytes?.contentHashCode()
    }
    val bytesCacheKey = remember(extension?.id, extension?.versionCode, iconBytesHash) {
        extension?.let { "ext-icon:${it.id}:${it.versionCode}:${iconBytesHash ?: 0}" } ?: "ext-icon:none"
    }
    val bytesPalette = rememberExtractedBytesPalette(
        cacheKey = bytesCacheKey,
        bytes = extension?.iconBytes,
    )
    val remoteSource = remember(httpIconUrl) {
        httpIconUrl?.let { ImageSource.Url(it) }
    }
    val remotePalette = rememberExtractedCoverPalette(
        source = remoteSource,
        extensionPackageId = extension?.packageId,
    ).second
    val hasIcon = extension != null && (extension.iconBytes != null || httpIconUrl != null)
    return rememberHeaderShapeColors(
        source = remoteSource,
        palette = bytesPalette ?: remotePalette,
        seededFallbackKey = if (extension != null && !hasIcon) extension.id.hashCode() else null,
        mediaSeed = extension?.id?.hashCode() ?: fallbackSeed,
    )
}

@Composable
internal fun ExtensionHeaderBackdropBox(
    seed: Int,
    colors: List<Color>,
    scrollBehavior: TopAppBarScrollBehavior,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.(HeaderTextBounds) -> Unit,
) {
    var expandedHeightPx by remember { mutableFloatStateOf(0f) }
    val textBounds = remember { HeaderTextBounds() }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clipToBounds()
            .onSizeChanged { size ->
                if (scrollBehavior.effectiveCollapsedFraction <= 0.01f && size.height > 0) {
                    expandedHeightPx = size.height.toFloat()
                }
            },
    ) {
        HeaderShapesBackdrop(
            seed = seed,
            colors = colors,
            expandedHeightPx = expandedHeightPx,
            collapseFraction = { scrollBehavior.effectiveCollapsedFraction },
            layout = HeaderBackdropLayout.TopBarBanner,
            textBoundsPx = { textBounds.rects },
            modifier = Modifier.matchParentSize(),
        )
        content(textBounds)
    }
}

fun ManagedExtension.defaultMainRoute(): MainRoute =
    when {
        Capability.HomeFeed in capabilities -> MainRoute.Home
        Capability.LibraryFeed in capabilities -> MainRoute.Library
        Capability.SearchFeed in capabilities -> MainRoute.Search
        else -> MainRoute.Home
    }

fun NavBackStack<NavKey>.popToMain(route: MainRoute) {
    val target = Main(route)
    val mainIndex = indexOfLast { it is Main }
    if (mainIndex >= 0) {
        this[mainIndex] = target
        while (lastIndex > mainIndex) {
            removeLastOrNull()
        }
    } else if (lastOrNull() != target) {
        add(target)
    }
}
