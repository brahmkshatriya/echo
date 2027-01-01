package dev.brahmkshatriya.echo.app.ui.extensions

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.ui.components.EchoAlertDialog
import dev.brahmkshatriya.echo.manifest.EchoAdultContent
import dev.brahmkshatriya.echo.models.Capability
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_delete
import echo.client.generated.resources.ic_keyboard_arrow_down
import echo.client.generated.resources.ic_restart_alt
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

@Composable
internal fun CollapsibleDetailCard(
    icon: DrawableResource,
    title: String,
    count: Int?,
    expanded: Boolean,
    onToggle: () -> Unit,
    subtitle: String? = null,
    subtitleColor: Color = colorScheme.onSurfaceVariant,
    iconTint: Color = colorScheme.onSurfaceVariant,
    countContainerColor: Color = colorScheme.surfaceContainerHighest,
    countContentColor: Color = colorScheme.onSurfaceVariant,
    expandable: Boolean = true,
    showTopDivider: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 14.dp),
    content: @Composable () -> Unit,
) {
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = motionScheme.defaultSpatialSpec(),
        label = "$title detail chevron",
    )
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .then(if (expandable) Modifier.clickable(onClick = onToggle) else Modifier)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(20.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    color = colorScheme.onSurface,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = typography.bodySmall,
                        color = subtitleColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (count != null) {
                Box(
                    modifier = Modifier
                        .height(22.dp)
                        .widthIn(min = 24.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(countContainerColor)
                        .padding(horizontal = 7.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = count.toString(),
                        style = typography.labelSmall,
                        color = countContentColor,
                    )
                }
            }
            if (expandable) {
                Icon(
                    painter = painterResource(Res.drawable.ic_keyboard_arrow_down),
                    contentDescription = if (expanded) "Collapse $title" else "Expand $title",
                    tint = colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .size(20.dp)
                        .graphicsLayer { rotationZ = chevronRotation },
                )
            }
        }
        if (expandable) {
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(animationSpec = motionScheme.defaultSpatialSpec()) +
                    fadeIn(animationSpec = motionScheme.defaultEffectsSpec()),
                exit = shrinkVertically(animationSpec = motionScheme.defaultSpatialSpec()) +
                    fadeOut(animationSpec = motionScheme.defaultEffectsSpec()),
            ) {
                CollapsibleDetailCardBody(
                    showTopDivider = showTopDivider,
                    contentPadding = contentPadding,
                    content = content,
                )
            }
        }
    }
}

@Composable
private fun CollapsibleDetailCardBody(
    showTopDivider: Boolean,
    contentPadding: PaddingValues,
    content: @Composable () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        if (showTopDivider) {
            HorizontalDivider(color = colorScheme.outlineVariant.copy(alpha = 0.5f))
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(contentPadding),
        ) {
            content()
        }
    }
}

@Composable
internal fun ExtensionCapabilitiesContent(capabilities: Set<Capability>) {
    val ordered = remember(capabilities) {
        Capability.entries.filter { it in capabilities }
    }
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ordered.forEach { capability ->
                CapabilityBadge(capabilityDisplayInfo(capability))
            }
        }
    }
}

@Composable
private fun CapabilityBadge(info: CapabilityDisplayInfo) {
    ChipTooltip(
        title = info.label,
        description = info.description,
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(colorScheme.surfaceContainerHigh)
                .padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
            Text(
                text = info.label,
                style = typography.labelMedium,
                color = colorScheme.onSurface,
            )
        }
    }
}

@Composable
internal fun ExtensionPackageInfoContent(
    extension: ManagedExtension,
    allowAdultContent: Boolean,
    onOpenUrl: (String) -> Unit,
    onCopyValue: (label: String, value: String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        PackageInfoRow(
            label = "Extension ID",
            value = extension.id,
            monospace = true,
            onClick = { onCopyValue("Extension ID", extension.id) },
        )
        PackageInfoRow(
            label = "Package ID",
            value = extension.packageId,
            monospace = true,
            onClick = { onCopyValue("Package ID", extension.packageId) },
        )
        PackageInfoRow(
            label = "Version",
            value = "v${extension.version} (code ${extension.versionCode})",
        )
        PackageInfoRow(
            label = "Runtime",
            value = buildString {
                append("Wasm (sandboxed)")
                extension.format?.let { append(" · ${it.dotExtension}") }
            },
        )
        PackageInfoRow(
            label = "Install source",
            value = extension.source.label,
        )
        if (extension.links.isNotEmpty()) {
            val formattedLinks = extension.links.joinToString("\n") { rule ->
                buildString {
                    append(rule.scheme)
                    append("://")
                    if (rule.host != null) append(rule.host)
                    if (rule.pathPrefix != null) append(rule.pathPrefix)
                }
            }
            PackageInfoRow(
                label = "Supported links",
                value = formattedLinks,
                monospace = true,
                onClick = { onCopyValue("Supported links", formattedLinks) },
            )
        }
        if (allowAdultContent) {
            PackageInfoRow(
                label = "18+ content",
                value = when (extension.adultContent) {
                    EchoAdultContent.No -> "No"
                    EchoAdultContent.Maybe -> "Maybe"
                    EchoAdultContent.Yes -> "Yes (18+)"
                },
            )
        }
        extension.manifest.license?.takeIf { it.isNotBlank() }?.let { license ->
            PackageInfoRow(
                label = "License",
                value = license,
            )
        }
        extension.manifest.repoUrl?.takeIf { it.isNotBlank() }?.let { repo ->
            val safeRepoUrl = sanitizeHttpUrl(repo)
            PackageInfoRow(
                label = "Repository",
                value = repo,
                isLink = safeRepoUrl != null,
                onClick = if (safeRepoUrl != null) {
                    { onOpenUrl(safeRepoUrl) }
                } else {
                    { onCopyValue("Repository", repo) }
                },
            )
        }
        extension.sourceLocation?.takeIf { it.isNotBlank() }?.let { location ->
            PackageInfoRow(
                label = "Location",
                value = location,
                monospace = true,
                onClick = { onCopyValue("Location", location) },
            )
        }
    }
}

@Composable
private fun PackageInfoRow(
    label: String,
    value: String,
    monospace: Boolean = false,
    isLink: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) {
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onClick)
                        .padding(vertical = 2.dp)
                } else {
                    Modifier
                },
            ),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = label,
            style = typography.labelSmall,
            color = colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = if (monospace) {
                typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
            } else {
                typography.bodySmall
            },
            color = if (isLink) colorScheme.primary else colorScheme.onSurface,
            textDecoration = if (isLink) TextDecoration.Underline else TextDecoration.None,
        )
    }
}

@Composable
internal fun UninstallExtensionDialog(
    extension: ManagedExtension,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    EchoAlertDialog(
        title = "Uninstall ${extension.name}?",
        onDismiss = onDismiss,
        dismissEnabled = !isBusy,
    ) {
        Text(
            text = "This removes the extension package (${extension.packageId}) from Echo.",
            style = typography.bodyMedium,
            color = colorScheme.onSurfaceVariant,
        )
        UninstallDialogActions(
            isBusy = isBusy,
            onDismiss = onDismiss,
            onConfirm = onConfirm,
        )
    }
}

@Composable
private fun UninstallDialogActions(
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    EchoTwoActionButtonGroup(
        height = 52.dp,
        secondaryEnabled = !isBusy,
        primaryEnabled = !isBusy,
        primaryColors = ButtonDefaults.buttonColors(
            containerColor = colorScheme.error,
            contentColor = colorScheme.onError,
            disabledContainerColor = colorScheme.errorContainer,
            disabledContentColor = colorScheme.onErrorContainer,
        ),
        onSecondaryClick = onDismiss,
        onPrimaryClick = onConfirm,
        secondaryContent = { Text("Cancel") },
        primaryContent = { UninstallConfirmButtonLabel(isBusy = isBusy) },
    )
}

@Composable
private fun UninstallConfirmButtonLabel(isBusy: Boolean) {
    if (isBusy) {
        LoadingIndicator(
            modifier = Modifier.size(22.dp),
            color = LocalContentColor.current,
        )
        return
    }
    Icon(
        painter = painterResource(Res.drawable.ic_delete),
        contentDescription = null,
        modifier = Modifier.size(18.dp),
    )
    Spacer(Modifier.width(6.dp))
    Text("Uninstall")
}

@Composable
internal fun ResetExtensionDataDialog(
    extension: ManagedExtension,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val details = if (extension.accounts.isNotEmpty()) {
        "Clears all settings, saved data, accounts, and cache for ${extension.name}."
    } else {
        "Clears all settings, saved data, and cache for ${extension.name}."
    }
    EchoAlertDialog(
        title = "Reset ${extension.name}?",
        onDismiss = onDismiss,
        dismissEnabled = !isBusy,
    ) {
        Text(
            text = details,
            style = typography.bodyMedium,
            color = colorScheme.onSurfaceVariant,
        )
        EchoTwoActionButtonGroup(
            height = 52.dp,
            secondaryEnabled = !isBusy,
            primaryEnabled = !isBusy,
            primaryColors = ButtonDefaults.buttonColors(
                containerColor = colorScheme.error,
                contentColor = colorScheme.onError,
                disabledContainerColor = colorScheme.errorContainer,
                disabledContentColor = colorScheme.onErrorContainer,
            ),
            onSecondaryClick = onDismiss,
            onPrimaryClick = onConfirm,
            secondaryContent = { Text("Cancel") },
            primaryContent = {
                if (isBusy) {
                    LoadingIndicator(
                        modifier = Modifier.size(22.dp),
                        color = LocalContentColor.current,
                    )
                } else {
                    Icon(
                        painter = painterResource(Res.drawable.ic_restart_alt),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Reset")
                }
            },
        )
    }
}

private data class CapabilityDisplayInfo(
    val label: String,
    val description: String,
)

private fun capabilityDisplayInfo(capability: Capability): CapabilityDisplayInfo = when (capability) {
    Capability.HomeFeed -> CapabilityDisplayInfo("Home feed", "Provides Home tab shelves and recommendations")
    Capability.LibraryFeed -> CapabilityDisplayInfo("Library", "Shows saved library shelves and collections")
    Capability.SearchFeed -> CapabilityDisplayInfo("Search", "Supports full catalog search")
    Capability.QuickSearch -> CapabilityDisplayInfo("Quick search", "Provides search-as-you-type suggestions")
    Capability.DynamicFeeds -> CapabilityDisplayInfo("Dynamic feeds", "Supports paginated 'See more' sections")
    Capability.TrackLoad -> CapabilityDisplayInfo("Tracks", "Resolves full track metadata")
    Capability.TrackStream -> CapabilityDisplayInfo("Streaming", "Resolves playable audio streams")
    Capability.TrackChapters -> CapabilityDisplayInfo("Chapters", "Provides track chapters or segment markers")
    Capability.TrackFeed -> CapabilityDisplayInfo("Track feed", "Shows related content on track screens")
    Capability.AlbumLoad -> CapabilityDisplayInfo("Albums", "Loads album details and artwork")
    Capability.AlbumTracks -> CapabilityDisplayInfo("Album tracks", "Loads album track listings")
    Capability.AlbumFeed -> CapabilityDisplayInfo("Album feed", "Shows related sections on album screens")
    Capability.ArtistLoad -> CapabilityDisplayInfo("Artists", "Loads artist profiles and bios")
    Capability.ArtistFeed -> CapabilityDisplayInfo("Artist feed", "Shows artist discography and related sections")
    Capability.PlaylistLoad -> CapabilityDisplayInfo("Playlists", "Loads playlist metadata")
    Capability.PlaylistTracks -> CapabilityDisplayInfo("Playlist tracks", "Loads paginated playlist tracks")
    Capability.PlaylistFeed -> CapabilityDisplayInfo("Playlist feed", "Shows related sections on playlist screens")
    Capability.PlaylistEdit -> CapabilityDisplayInfo("Playlist editing", "Creates, edits, or reorders playlists")
    Capability.PlaylistEditCover -> CapabilityDisplayInfo("Playlist covers", "Uploads custom playlist artwork")
    Capability.PlaylistEditPrivacy -> CapabilityDisplayInfo("Playlist privacy", "Toggles playlist visibility")
    Capability.Radio -> CapabilityDisplayInfo("Radio", "Generates endless radio stations")
    Capability.Like -> CapabilityDisplayInfo("Like", "Likes and unlikes items")
    Capability.Save -> CapabilityDisplayInfo("Save", "Saves and removes items from library")
    Capability.Follow -> CapabilityDisplayInfo("Follow", "Follows and unfollows artists")
    Capability.Hide -> CapabilityDisplayInfo("Hide", "Hides unwanted items or recommendations")
    Capability.Share -> CapabilityDisplayInfo("Share", "Provides canonical share links")
    Capability.CustomActions -> CapabilityDisplayInfo("Custom actions", "Adds custom overflow menu actions")
    Capability.Auth -> CapabilityDisplayInfo("Auth / Login", "Supports account sign-in")
    Capability.LyricsForTrack -> CapabilityDisplayInfo("Track lyrics", "Matches lyrics for playing tracks")
    Capability.LyricsSearch -> CapabilityDisplayInfo("Lyrics search", "Supports free-text lyrics search")
    Capability.Tracker -> CapabilityDisplayInfo("Tracker", "Observes playback progress for tracking")
    Capability.TrackerMark -> CapabilityDisplayInfo("Scrobbling", "Submits track play marks / scrobbles")
    Capability.Background -> CapabilityDisplayInfo("Backgrounds", "Supplies custom player backgrounds, canvases, or shaders")
    Capability.BackgroundEvents -> CapabilityDisplayInfo(
        "Background events",
        "Keeps extension active in background for live events",
    )
    Capability.DeepLink -> CapabilityDisplayInfo("Open links", "Resolves supported web and custom protocol links")
    Capability.CustomImage -> CapabilityDisplayInfo("Custom images", "Lazily resolves dynamic or cached artwork on demand")
    Capability.PlayerEngine -> CapabilityDisplayInfo("Player engine", "Provides a playback engine")
    Capability.Cli -> CapabilityDisplayInfo("CLI commands", "Provides interactive commands for Echo CLI")
}
