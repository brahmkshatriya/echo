package dev.brahmkshatriya.echo.app.ui.extensions

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialShapes.Companion.Circle
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.extensions.AvailableExtension
import dev.brahmkshatriya.echo.app.extensions.ExtensionLoadState
import dev.brahmkshatriya.echo.app.extensions.ExtensionProgressEntry
import dev.brahmkshatriya.echo.app.extensions.LinkOpenerStatus
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.extensions.WasmRuntimeCompileStatus
import dev.brahmkshatriya.echo.app.ui.AppActivityStatusController
import dev.brahmkshatriya.echo.app.ui.components.ExtensionIcon
import dev.brahmkshatriya.echo.app.ui.components.MaterialGroupDefaults
import dev.brahmkshatriya.echo.host.EchoAvailableUpdate
import dev.brahmkshatriya.echo.manifest.EchoAdultContent
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_add
import echo.client.generated.resources.ic_download
import echo.client.generated.resources.ic_drag_indicator
import echo.client.generated.resources.ic_link
import echo.client.generated.resources.ic_open_in_new
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

internal val ExtensionRowMinHeight = 72.dp

@Composable
internal fun ExtensionRowIcon(extension: ManagedExtension) {
    ExtensionIcon(
        extension = extension,
        modifier = Modifier
            .size(44.dp)
            .clip(Circle.toShape()),
        fallbackIconSize = 22.dp,
    )
}

@Composable
internal fun ExtensionRowIcon(
    seedId: String,
    name: String,
    iconPath: String?,
    iconBytes: ByteArray? = null,
    cacheKey: Any? = iconPath,
) {
    ExtensionIcon(
        seedId = seedId,
        name = name,
        iconPath = iconPath,
        modifier = Modifier
            .size(44.dp)
            .clip(Circle.toShape()),
        fallbackIconSize = 22.dp,
        iconBytes = iconBytes,
        cacheKey = cacheKey,
    )
}

@Composable
internal fun ExtensionRowFrame(
    icon: @Composable () -> Unit,
    title: String,
    subtitle: String?,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
    titleColor: Color = Color.Unspecified,
    subtitleColor: Color = colorScheme.onSurfaceVariant,
    titleBadges: @Composable RowScope.() -> Unit = {},
    trailingContent: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        icon()
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = title,
                    style = typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = titleColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                titleBadges()
            }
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
        trailingContent?.invoke()
    }
}

@Composable
private fun ExtensionRowActionButton(
    tooltipTitle: String,
    tooltipDescription: String,
    iconRes: DrawableResource,
    contentDescription: String,
    isLoading: Boolean,
    colors: IconButtonColors,
    onClick: () -> Unit,
) {
    ChipTooltip(
        title = tooltipTitle,
        description = tooltipDescription,
    ) {
        FilledTonalIconButton(
            onClick = onClick,
            enabled = !isLoading,
            shapes = IconButtonDefaults.shapes(),
            colors = colors,
        ) {
            if (isLoading) {
                LoadingIndicator(
                    modifier = Modifier.size(22.dp),
                    color = LocalContentColor.current,
                )
            } else {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = contentDescription,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
internal fun ExtensionInstallingRow(
    item: AppActivityStatusController.ExtensionInstallProgress,
    wasmCompileStatus: WasmRuntimeCompileStatus,
    wasmCompilingExtensionName: String?,
) {
    val activeWasmStage = if (item.isActive) {
        when (wasmCompileStatus) {
            WasmRuntimeCompileStatus.DownloadingRuntime -> "Downloading Wasm runtime…"
            WasmRuntimeCompileStatus.CompilingRuntime -> "Cold-compiling Wasm runtime…"
            WasmRuntimeCompileStatus.CompilingExtension -> {
                if (!wasmCompilingExtensionName.isNullOrBlank()) {
                    "Compiling $wasmCompilingExtensionName…"
                } else {
                    "Cold-compiling Wasm…"
                }
            }
            WasmRuntimeCompileStatus.Idle,
            WasmRuntimeCompileStatus.Completed,
            -> null
        }
    } else {
        null
    }
    val subtitleText = activeWasmStage ?: item.stage
    val subtitleColor = if (item.isActive) colorScheme.primary else colorScheme.onSurfaceVariant

    Column(
        modifier = Modifier.heightIn(min = ExtensionRowMinHeight),
    ) {
        ExtensionRowFrame(
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 12.dp),
            icon = {
                ExtensionRowIcon(
                    seedId = item.label,
                    name = item.label,
                    iconPath = null,
                )
            },
            title = item.label,
            subtitle = subtitleText,
            subtitleColor = subtitleColor,
            trailingContent = if (item.isActive) {
                {
                    LoadingIndicator(
                        modifier = Modifier.size(20.dp),
                        color = colorScheme.primary,
                    )
                }
            } else {
                null
            },
        )
        if (item.isActive) {
            val fraction = item.progressFraction
            if (fraction == null) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp),
                )
            } else {
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp),
                )
            }
        }
    }
}

@Composable
internal fun ExtensionUpdateRow(
    extension: ManagedExtension,
    update: EchoAvailableUpdate,
    isUpdating: Boolean,
    showAdultBadge: Boolean = false,
    onClick: () -> Unit,
    onUpdate: () -> Unit,
) {
    ExtensionRowFrame(
        modifier = Modifier.clickable(onClick = onClick),
        icon = { ExtensionRowIcon(extension) },
        title = extension.name,
        subtitle = "v${update.currentVersion} → v${update.latestVersion} · ${update.provider.label}",
        titleBadges = {
            if (showAdultBadge && extension.adultContent == EchoAdultContent.Yes) {
                AdultExtensionBadge()
            }
        },
        trailingContent = {
            ExtensionRowActionButton(
                tooltipTitle = "Update",
                tooltipDescription = "Update ${extension.name} to v${update.latestVersion}",
                iconRes = Res.drawable.ic_download,
                contentDescription = "Update ${extension.name}",
                isLoading = isUpdating,
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = colorScheme.tertiaryContainer,
                    contentColor = colorScheme.onTertiaryContainer,
                    disabledContainerColor = colorScheme.tertiaryContainer.copy(alpha = 0.6f),
                    disabledContentColor = colorScheme.onTertiaryContainer.copy(alpha = 0.8f),
                ),
                onClick = onUpdate,
            )
        },
    )
}

@Composable
internal fun AvailableExtensionRow(
    extension: AvailableExtension,
    isInstalling: Boolean,
    showAdultBadge: Boolean = false,
    onInstall: () -> Unit,
) {
    ExtensionRowFrame(
        icon = {
            ExtensionRowIcon(
                seedId = extension.id,
                name = extension.name,
                iconPath = extension.iconPath,
                cacheKey = extension.packageId to extension.versionCode,
            )
        },
        title = extension.name,
        subtitle = "v${extension.version} · ${extension.repositoryName}",
        titleBadges = {
            if (showAdultBadge && extension.adultContent == EchoAdultContent.Yes) {
                AdultExtensionBadge()
            }
        },
        trailingContent = {
            ExtensionRowActionButton(
                tooltipTitle = "Install",
                tooltipDescription = "Install ${extension.name}",
                iconRes = Res.drawable.ic_add,
                contentDescription = "Install ${extension.name}",
                isLoading = isInstalling,
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    disabledContainerColor = colorScheme.secondaryContainer.copy(alpha = 0.6f),
                    disabledContentColor = colorScheme.onSecondaryContainer.copy(alpha = 0.8f),
                ),
                onClick = onInstall,
            )
        },
    )
}

@Composable
internal fun ExtensionListRow(
    extension: ManagedExtension,
    reorderEnabled: Boolean,
    listCoordinates: () -> LayoutCoordinates?,
    minHeight: Dp = ExtensionRowMinHeight,
    onHeightMeasured: ((Int) -> Unit)? = null,
    showAdultBadge: Boolean = false,
    onClick: () -> Unit,
    onOpen: (() -> Unit)? = null,
    onDragStart: () -> Unit,
    onDrag: (Float, Float?) -> Unit,
    onDragEnd: () -> Unit,
) {
    val activeProgress = LocalExtensionComponent.current.activeExtensionProgress[extension.id]?.firstOrNull()
    val subtitleColor = when {
        extension.state is ExtensionLoadState.Error -> colorScheme.error
        activeProgress != null -> colorScheme.primary
        else -> colorScheme.onSurfaceVariant
    }
    val subtitleText = activeProgress?.let(::formatProgressRowSubtitle) ?: extensionSubtitle(extension)
    val sizeModifier = if (onHeightMeasured != null) {
        Modifier.onSizeChanged { onHeightMeasured(it.height) }
    } else {
        Modifier
    }

    Column(
        modifier = Modifier
            .heightIn(min = minHeight)
            .then(sizeModifier)
            .clickable(onClick = onClick),
    ) {
        ExtensionRowFrame(
            contentPadding = PaddingValues(start = 14.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
            icon = { ExtensionRowIcon(extension) },
            title = extension.name,
            subtitle = subtitleText,
            subtitleColor = subtitleColor,
            titleBadges = {
                if (showAdultBadge && extension.adultContent == EchoAdultContent.Yes) {
                    AdultExtensionBadge()
                }
            },
            trailingContent = if (onOpen != null || reorderEnabled) {
                {
                    ExtensionListRowTrailing(
                        extension = extension,
                        reorderEnabled = reorderEnabled,
                        listCoordinates = listCoordinates,
                        onOpen = onOpen,
                        onDragStart = onDragStart,
                        onDrag = onDrag,
                        onDragEnd = onDragEnd,
                    )
                }
            } else {
                null
            },
        )
        if (activeProgress != null) {
            val fraction = activeProgress.fraction
            if (fraction == null) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp),
                )
            } else {
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp),
                )
            }
        }
    }
}

private fun formatProgressRowSubtitle(entry: ExtensionProgressEntry): String {
    val total = entry.total ?: return entry.label
    return "${entry.label} · ${entry.completed}/$total"
}

@Composable
private fun ExtensionListRowTrailing(
    extension: ManagedExtension,
    reorderEnabled: Boolean,
    listCoordinates: () -> LayoutCoordinates?,
    onOpen: (() -> Unit)?,
    onDragStart: () -> Unit,
    onDrag: (Float, Float?) -> Unit,
    onDragEnd: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (onOpen != null) {
            ChipTooltip(
                title = "Open",
                description = "Open ${extension.name}",
            ) {
                IconButton(
                    onClick = onOpen,
                    shapes = IconButtonDefaults.shapes(),
                ) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_open_in_new),
                        contentDescription = "Open ${extension.name}",
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
        if (reorderEnabled) {
            ExtensionDragHandle(
                extensionId = extension.id,
                extensionName = extension.name,
                listCoordinates = listCoordinates,
                onDragStart = onDragStart,
                onDrag = onDrag,
                onDragEnd = onDragEnd,
            )
        }
    }
}

@Composable
private fun ExtensionDragHandle(
    extensionId: String,
    extensionName: String,
    listCoordinates: () -> LayoutCoordinates?,
    onDragStart: () -> Unit,
    onDrag: (Float, Float?) -> Unit,
    onDragEnd: () -> Unit,
) {
    val latestDragStart by rememberUpdatedState(onDragStart)
    val latestDrag by rememberUpdatedState(onDrag)
    val latestDragEnd by rememberUpdatedState(onDragEnd)
    val latestListCoordinates by rememberUpdatedState(listCoordinates)
    val handleCoordinates = remember { ExtensionListCoordinates() }

    val resolvePointerY: (Offset) -> Float? = { position ->
        val list = latestListCoordinates()
        val handle = handleCoordinates.value
        if (list?.isAttached == true && handle?.isAttached == true) {
            list.localPositionOf(handle, position).y
        } else {
            null
        }
    }

    Box(
        modifier = Modifier
            .height(48.dp)
            .width(36.dp)
            .semantics { contentDescription = "Drag to reorder $extensionName" }
            .onGloballyPositioned { handleCoordinates.value = it }
            .pointerInput(extensionId) {
                detectDragGestures(
                    orientationLock = null,
                    shouldAwaitTouchSlop = { false },
                    onDragStart = { _, _, _ -> latestDragStart() },
                    onDragEnd = { latestDragEnd() },
                    onDragCancel = { latestDragEnd() },
                    onDrag = { change, amount ->
                        change.consume()
                        latestDrag(amount.y, resolvePointerY(change.position))
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(Res.drawable.ic_drag_indicator),
            contentDescription = null,
            tint = colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
        )
    }
}

internal fun extensionSubtitle(extension: ManagedExtension): String =
    when (extension.state) {
        is ExtensionLoadState.Error -> "Failed to load"
        ExtensionLoadState.Disabled -> "v${extension.version} · Disabled"
        ExtensionLoadState.Loading -> "v${extension.version} · Loading…"
        ExtensionLoadState.Unloaded -> "v${extension.version} · ${extension.source.label}"
        ExtensionLoadState.Loaded -> "v${extension.version} · ${extension.source.label}"
    }

@Composable
internal fun AdultExtensionBadge(
    label: String = "18+",
    confirmed: Boolean = true,
) {
    Surface(
        shape = CircleShape,
        color = if (confirmed) colorScheme.errorContainer else colorScheme.surfaceContainerHighest,
    ) {
        Text(
            text = label,
            style = typography.labelSmall,
            color = if (confirmed) colorScheme.onErrorContainer else colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
        )
    }
}

@Composable
internal fun EchoLinkOpenerBanner(
    status: LinkOpenerStatus,
    isBuilding: Boolean,
    onInstallOrUpdate: () -> Unit,
) {
    val summaryParts = buildList {
        if (status.httpHosts.isNotEmpty()) add("${status.httpHosts.size} web host(s)")
        if (status.customSchemes.isNotEmpty()) add("${status.customSchemes.size} custom protocol(s)")
    }
    val subtitleText = if (summaryParts.isNotEmpty()) {
        "Sync ${summaryParts.joinToString(" · ")}"
    } else {
        "Extension link rules changed"
    }

    Surface(
        shape = CircleShape,
        color = colorScheme.secondaryContainer,
        contentColor = colorScheme.onSecondaryContainer,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MaterialGroupDefaults.HorizontalPadding)
            .padding(bottom = 12.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_link),
                contentDescription = null,
                modifier = Modifier.size(22.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (status.installed) "Update Echo Link Opener" else "Install Echo Link Opener",
                    style = typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitleText,
                    style = typography.bodySmall,
                    color = colorScheme.onSecondaryContainer.copy(alpha = 0.85f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Button(
                onClick = onInstallOrUpdate,
                enabled = !isBuilding,
                shapes = ButtonDefaults.shapes(),
                colors = ButtonDefaults.buttonColors(
                    disabledContainerColor = colorScheme.onSecondaryContainer.copy(alpha = 0.14f),
                    disabledContentColor = colorScheme.onSecondaryContainer.copy(alpha = 0.8f),
                ),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            ) {
                if (isBuilding) {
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
                }
                Spacer(Modifier.width(6.dp))
                Text(if (status.installed) "Update" else "Install")
            }
        }
    }
}
