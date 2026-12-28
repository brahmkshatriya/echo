package dev.brahmkshatriya.echo.app.ui.extensions

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.extensions.ExtensionLoadState
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.extensions.roleLabel
import dev.brahmkshatriya.echo.app.ui.components.ExpandableMarkdownText
import dev.brahmkshatriya.echo.app.ui.components.MaterialGroupDefaults
import dev.brahmkshatriya.echo.app.ui.components.rememberInAppLinkOpener
import dev.brahmkshatriya.echo.app.ui.errors.formatErrorEnvironmentHeader
import dev.brahmkshatriya.echo.host.EchoAvailableUpdate
import dev.brahmkshatriya.echo.manifest.EchoAdultContent
import dev.brahmkshatriya.echo.manifest.EchoAuthor
import dev.brahmkshatriya.echo.manifest.EchoRuntimeKind
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_check
import echo.client.generated.resources.ic_chevron_right
import echo.client.generated.resources.ic_close_small
import echo.client.generated.resources.ic_content_copy
import echo.client.generated.resources.ic_download
import echo.client.generated.resources.ic_error
import echo.client.generated.resources.ic_open_in_new
import echo.client.generated.resources.ic_refresh
import echo.client.generated.resources.ic_visibility
import org.jetbrains.compose.resources.painterResource

@Composable
internal fun ExtensionOverviewBlock(
    extension: ManagedExtension,
    allowAdultContent: Boolean,
    onOpenUrl: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ExtensionOverviewPillsRow(
                extension = extension,
                allowAdultContent = allowAdultContent,
            )

            if (extension.manifest.authors.isNotEmpty()) {
                ExtensionAuthorsRow(
                    authors = extension.manifest.authors,
                    onOpenUrl = onOpenUrl,
                )
            }
        }

        if (extension.description.isNotBlank()) {
            val onDescriptionLinkClick = rememberInAppLinkOpener(preferredExtensionId = extension.id)
            ExpandableMarkdownText(
                markdown = extension.description,
                onLinkClick = onDescriptionLinkClick,
                resetKey = extension.id,
                collapsedMaxLines = 4,
            )
        }

        val tags = extension.entry.tags.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (tags.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                tags.forEach { tag ->
                    DetailMetaPill(
                        text = "#$tag",
                        containerColor = colorScheme.surface,
                        contentColor = colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun ExtensionOverviewPillsRow(
    extension: ManagedExtension,
    allowAdultContent: Boolean,
) {
    FlowRow(
        modifier = Modifier.animateContentSize(motionScheme.defaultSpatialSpec()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        DetailMetaPill(
            text = extension.roleLabel(),
            containerColor = colorScheme.secondaryContainer,
            contentColor = colorScheme.onSecondaryContainer,
        )
        DetailMetaPill(
            text = if (extension.runtime == EchoRuntimeKind.Wasm) "Wasm" else "Native",
            containerColor = colorScheme.surfaceContainerHighest,
            contentColor = colorScheme.onSurfaceVariant,
        )
        extension.format?.let { format ->
            DetailMetaPill(
                text = format.dotExtension,
                containerColor = colorScheme.surfaceContainerHighest,
                contentColor = colorScheme.onSurfaceVariant,
                monospace = true,
            )
        }
        ExtensionLoadStatusPill(loadState = extension.state)
        if (allowAdultContent && extension.adultContent != EchoAdultContent.No) {
            val isYes = extension.adultContent == EchoAdultContent.Yes
            DetailMetaPill(
                text = if (isYes) "18+" else "May contain 18+",
                containerColor = if (isYes) colorScheme.errorContainer else colorScheme.tertiaryContainer,
                contentColor = if (isYes) colorScheme.onErrorContainer else colorScheme.onTertiaryContainer,
            )
        }
    }
}

@Composable
private fun ExtensionLoadStatusPill(loadState: ExtensionLoadState) {
    val pillMotion = motionScheme
    AnimatedContent(
        targetState = loadState,
        transitionSpec = {
            (fadeIn(pillMotion.defaultEffectsSpec()) +
                scaleIn(pillMotion.fastSpatialSpec(), initialScale = 0.85f)) togetherWith
                (fadeOut(pillMotion.fastEffectsSpec()) +
                    scaleOut(pillMotion.fastSpatialSpec(), targetScale = 0.85f))
        },
        label = "Extension overview status pill",
    ) { state ->
        when (state) {
            is ExtensionLoadState.Error -> DetailMetaPill(
                text = "Failed to load",
                containerColor = colorScheme.errorContainer,
                contentColor = colorScheme.onErrorContainer,
            )
            ExtensionLoadState.Loading -> DetailMetaPill(
                text = "Loading…",
                containerColor = colorScheme.secondaryContainer,
                contentColor = colorScheme.onSecondaryContainer,
            )
            ExtensionLoadState.Disabled -> DetailMetaPill(
                text = "Disabled",
                containerColor = colorScheme.surfaceContainerHighest,
                contentColor = colorScheme.onSurfaceVariant,
            )
            ExtensionLoadState.Loaded,
            ExtensionLoadState.Unloaded -> Unit
        }
    }
}

@Composable
internal fun ExtensionAuthorsRow(
    authors: List<EchoAuthor>,
    onOpenUrl: (String) -> Unit,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "By",
            style = typography.bodySmall,
            color = colorScheme.onSurfaceVariant,
        )
        authors.forEachIndexed { index, author ->
            val url = sanitizeHttpUrl(author.url)
            val suffix = if (index < authors.lastIndex) "," else ""
            if (url != null) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { onOpenUrl(url) }
                        .padding(horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "${author.name}$suffix",
                        style = typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = colorScheme.primary,
                        textDecoration = TextDecoration.Underline,
                    )
                    Icon(
                        painter = painterResource(Res.drawable.ic_open_in_new),
                        contentDescription = "Open ${author.name}",
                        tint = colorScheme.primary,
                        modifier = Modifier.size(12.dp),
                    )
                }
            } else {
                Text(
                    text = "${author.name}$suffix",
                    style = typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = colorScheme.onSurface,
                )
            }
        }
    }
}

@Composable
internal fun DetailMetaPill(
    text: String,
    containerColor: Color,
    contentColor: Color,
    monospace: Boolean = false,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(containerColor)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = if (monospace) {
                typography.labelSmall.copy(fontFamily = FontFamily.Monospace)
            } else {
                typography.labelSmall
            },
            color = contentColor,
            maxLines = 1,
        )
    }
}

@Composable
internal fun ExtensionEnabledToggleCard(
    extension: ManagedExtension,
    isBusy: Boolean,
    cardColor: Color,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isLoading = extension.state is ExtensionLoadState.Loading
    val isUpdating = isLoading || isBusy
    val toggleable = extension.canDisable && !isUpdating
    val targetContainer = when {
        !extension.canDisable -> cardColor
        extension.enabled -> colorScheme.primaryContainer
        else -> colorScheme.surfaceContainerHighest
    }
    val targetContent = when {
        !extension.canDisable -> colorScheme.onSurface
        extension.enabled -> colorScheme.onPrimaryContainer
        else -> colorScheme.onSurface
    }
    val containerColor by animateColorAsState(
        targetValue = targetContainer,
        animationSpec = motionScheme.defaultEffectsSpec(),
        label = "Extension enabled toggle container",
    )
    val contentColor by animateColorAsState(
        targetValue = targetContent,
        animationSpec = motionScheme.defaultEffectsSpec(),
        label = "Extension enabled toggle content",
    )

    Surface(
        shape = CircleShape,
        color = containerColor,
        contentColor = contentColor,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(CircleShape)
            .toggleable(
                value = extension.enabled,
                enabled = toggleable,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .padding(start = 24.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val titleLabel = when {
                isLoading -> "Enabling…"
                isBusy && extension.enabled -> "Disabling…"
                isBusy && !extension.enabled -> "Enabling…"
                extension.enabled -> "Enabled"
                else -> "Disabled"
            }
            val subtitleText = when {
                isLoading -> "Loading extension…"
                !extension.canDisable -> "Built-in · Always enabled"
                else -> null
            }
            val motion = motionScheme
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                AnimatedContent(
                    targetState = titleLabel,
                    transitionSpec = {
                        fadeIn(motion.fastEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec())
                    },
                    label = "Extension toggle title",
                ) { label ->
                    Text(
                        text = label,
                        style = typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                AnimatedVisibility(
                    visible = subtitleText != null,
                    enter = fadeIn(motion.defaultEffectsSpec()) +
                        expandVertically(motion.defaultSpatialSpec()),
                    exit = fadeOut(motion.fastEffectsSpec()) +
                        shrinkVertically(motion.defaultSpatialSpec()),
                ) {
                    Text(
                        text = subtitleText.orEmpty(),
                        style = typography.bodySmall,
                        color = contentColor.copy(alpha = 0.75f),
                    )
                }
            }
            val thumbState = when {
                isUpdating -> 2
                extension.enabled -> 1
                else -> 0
            }
            Switch(
                checked = extension.enabled,
                onCheckedChange = null,
                enabled = toggleable,
                thumbContent = { ExtensionEnabledToggleThumb(thumbState) },
            )
        }
    }
}

@Composable
private fun ExtensionEnabledToggleThumb(thumbState: Int) {
    val thumbMotion = motionScheme
    AnimatedContent(
        targetState = thumbState,
        transitionSpec = {
            (fadeIn(thumbMotion.defaultEffectsSpec()) +
                scaleIn(thumbMotion.fastSpatialSpec(), initialScale = 0.4f)) togetherWith
                (fadeOut(thumbMotion.fastEffectsSpec()) +
                    scaleOut(thumbMotion.fastSpatialSpec(), targetScale = 0.4f))
        },
        label = "Extension toggle thumb",
    ) { state ->
        Box(
            modifier = Modifier.size(20.dp),
            contentAlignment = Alignment.Center,
        ) {
            when (state) {
                2 -> LoadingIndicator(
                    modifier = Modifier.size(20.dp),
                    color = LocalContentColor.current,
                )
                1 -> Icon(
                    painter = painterResource(Res.drawable.ic_check),
                    contentDescription = null,
                    modifier = Modifier.size(SwitchDefaults.IconSize),
                )
                else -> Icon(
                    painter = painterResource(Res.drawable.ic_close_small),
                    contentDescription = null,
                    modifier = Modifier.size(SwitchDefaults.IconSize),
                )
            }
        }
    }
}

internal fun formatExtensionErrorDetails(
    extension: ManagedExtension,
    error: ExtensionLoadState.Error,
): String = buildString {
    appendLine(
        formatErrorEnvironmentHeader(
            extensionId = extension.id,
            extensionName = extension.name,
            extensionVersion = extension.version,
            extensionSdkVersion = extension.sdkVersion,
        ),
    )
    appendLine("Package: ${extension.packageId} v${extension.version} (${extension.versionCode})")
    appendLine("Runtime: ${extension.runtime.name} · Source: ${extension.source.label}")
    if (error.abiIncompatible) appendLine("ABI incompatible: true")
    appendLine()
    append(error.details.ifBlank { error.message.ifBlank { "Unknown extension initialization error" } })
}

private fun summarizeExtensionError(error: ExtensionLoadState.Error): String {
    if (error.abiIncompatible) {
        return "This extension needs an update to match the current Echo version."
    }
    val firstLine = error.message
        .lineSequence()
        .map { it.trim() }
        .firstOrNull { it.isNotEmpty() }
        ?: "Unknown extension initialization error"
    return if (firstLine.length > 140) firstLine.take(137).trimEnd() + "…" else firstLine
}

@Composable
internal fun ExtensionErrorCard(
    error: ExtensionLoadState.Error,
    isReloading: Boolean,
    isCopying: Boolean,
    justCopied: Boolean,
    onRetry: () -> Unit,
    onViewError: () -> Unit,
    onCopy: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onViewError,
        shape = RoundedCornerShape(MaterialGroupDefaults.OuterRadius),
        color = colorScheme.errorContainer,
        contentColor = colorScheme.onErrorContainer,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = MaterialGroupDefaults.HorizontalPadding),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_error),
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                )
                Text(
                    text = "Failed to load",
                    style = typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                if (error.abiIncompatible) {
                    DetailMetaPill(
                        text = "ABI mismatch",
                        containerColor = colorScheme.error,
                        contentColor = colorScheme.onError,
                    )
                }
                Icon(
                    painter = painterResource(Res.drawable.ic_chevron_right),
                    contentDescription = "View full error",
                    modifier = Modifier.size(20.dp),
                )
            }

            Text(
                text = summarizeExtensionError(error),
                style = typography.bodySmall,
                color = colorScheme.onErrorContainer.copy(alpha = 0.88f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            ExtensionErrorCardActions(
                isReloading = isReloading,
                isCopying = isCopying,
                justCopied = justCopied,
                onRetry = onRetry,
                onViewError = onViewError,
                onCopy = onCopy,
            )
        }
    }
}

@Composable
private fun ExtensionErrorCardActions(
    isReloading: Boolean,
    isCopying: Boolean,
    justCopied: Boolean,
    onRetry: () -> Unit,
    onViewError: () -> Unit,
    onCopy: () -> Unit,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Button(
            onClick = onRetry,
            enabled = !isReloading,
            shapes = ButtonDefaults.shapes(),
            colors = ButtonDefaults.buttonColors(
                containerColor = colorScheme.error,
                contentColor = colorScheme.onError,
                disabledContainerColor = colorScheme.onErrorContainer.copy(alpha = 0.14f),
                disabledContentColor = colorScheme.onErrorContainer.copy(alpha = 0.75f),
            ),
        ) {
            if (isReloading) {
                LoadingIndicator(
                    modifier = Modifier.size(20.dp),
                    color = LocalContentColor.current,
                )
            } else {
                Icon(
                    painter = painterResource(Res.drawable.ic_refresh),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(Modifier.width(6.dp))
            Text("Retry")
        }

        FilledTonalButton(
            onClick = onViewError,
            shapes = ButtonDefaults.shapes(),
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = colorScheme.surface.copy(alpha = 0.55f),
                contentColor = colorScheme.onErrorContainer,
            ),
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_visibility),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text("View error")
        }

        OutlinedButton(
            onClick = onCopy,
            enabled = !isCopying,
            shapes = ButtonDefaults.shapes(),
            border = BorderStroke(1.dp, colorScheme.error.copy(alpha = 0.45f)),
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = colorScheme.onErrorContainer,
                disabledContentColor = colorScheme.onErrorContainer.copy(alpha = 0.75f),
            ),
        ) {
            if (isCopying) {
                LoadingIndicator(
                    modifier = Modifier.size(20.dp),
                    color = LocalContentColor.current,
                )
            } else {
                Icon(
                    painter = painterResource(
                        if (justCopied) Res.drawable.ic_check else Res.drawable.ic_content_copy,
                    ),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(Modifier.width(6.dp))
            Text(
                when {
                    isCopying -> "Copying…"
                    justCopied -> "Copied"
                    else -> "Copy error"
                },
            )
        }
    }
}

@Composable
internal fun ExtensionUpdateBannerCard(
    update: EchoAvailableUpdate,
    isUpdating: Boolean,
    onUpdate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = CircleShape,
        color = colorScheme.tertiaryContainer,
        contentColor = colorScheme.onTertiaryContainer,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = MaterialGroupDefaults.HorizontalPadding),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 22.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "Update available",
                    style = typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "v${update.currentVersion} → v${update.latestVersion} · ${update.provider.label}",
                    style = typography.bodySmall,
                    color = colorScheme.onTertiaryContainer.copy(alpha = 0.8f),
                )
            }
            Button(
                onClick = onUpdate,
                enabled = !isUpdating,
                shapes = ButtonDefaults.shapes(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colorScheme.tertiary,
                    contentColor = colorScheme.onTertiary,
                    disabledContainerColor = colorScheme.onTertiaryContainer.copy(alpha = 0.14f),
                    disabledContentColor = colorScheme.onTertiaryContainer.copy(alpha = 0.8f),
                ),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            ) {
                if (isUpdating) {
                    LoadingIndicator(
                        modifier = Modifier.size(20.dp),
                        color = LocalContentColor.current,
                    )
                } else {
                    Icon(
                        painter = painterResource(Res.drawable.ic_download),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Update")
                }
            }
        }
    }
}
