package dev.brahmkshatriya.echo.app.ui.extensions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardColors
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.extensions.AvailableExtension
import dev.brahmkshatriya.echo.app.extensions.LinkOpenerStatus
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.extensions.WasmRuntimeCompileStatus
import dev.brahmkshatriya.echo.app.ui.AppActivityStatusController
import dev.brahmkshatriya.echo.app.ui.components.CompactListHeaders
import dev.brahmkshatriya.echo.app.ui.components.EchoPullToRefreshBox
import dev.brahmkshatriya.echo.app.ui.components.EchoPullToRefreshState
import dev.brahmkshatriya.echo.app.ui.components.EchoSectionHeader
import dev.brahmkshatriya.echo.app.ui.components.LazyListFastScrollbar
import dev.brahmkshatriya.echo.app.ui.components.MaterialGroupDefaults
import dev.brahmkshatriya.echo.app.ui.components.listHeader
import dev.brahmkshatriya.echo.app.ui.components.materialGroup
import dev.brahmkshatriya.echo.app.ui.components.stickyHeaderEdgeMask
import dev.brahmkshatriya.echo.host.EchoAvailableUpdate
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_info
import org.jetbrains.compose.resources.painterResource

@Composable
internal fun ExtensionsPageList(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    pullToRefreshState: EchoPullToRefreshState,
    listState: LazyListState,
    canPull: () -> Boolean,
    dragController: ExtensionDragController,
    headerPinning: CompactListHeaders?,
    headerOffset: ((LazyListItemInfo) -> Int)?,
    pinHeaders: Boolean,
    listCoordinates: ExtensionListCoordinates,
    currentListCoordinates: () -> LayoutCoordinates?,
    showLinkOpenerBanner: Boolean,
    linkOpenerStatus: LinkOpenerStatus,
    isBuildingLinkOpener: Boolean,
    onInstallOrUpdateLinkOpener: () -> Unit,
    activeExtensionInstalls: List<AppActivityStatusController.ExtensionInstallProgress>,
    wasmCompileStatus: WasmRuntimeCompileStatus,
    wasmCompilingExtensionName: String?,
    updatableExtensions: List<Pair<ManagedExtension, EchoAvailableUpdate>>,
    updatingPackageIds: Set<String>,
    installedTotalCount: Int,
    allExtensions: List<ManagedExtension>,
    extensionIds: List<String>,
    selectedCategory: ExtensionListCategory?,
    categoryCounts: Map<ExtensionListCategory, Int>,
    allExtensionsStartIndex: Int,
    allNotInstalledCount: Int,
    notInstalledExtensions: List<AvailableExtension>,
    selectedNotInstalledCategory: ExtensionListCategory?,
    notInstalledCategoryCounts: Map<ExtensionListCategory, Int>,
    installingPackageIds: Set<String>,
    showAdultExtensions: Boolean,
    rowMinHeight: Dp,
    onRowHeightMeasured: (Int) -> Unit,
    activeDetailExtensionId: String?,
    cardColor: Color,
    cardColors: CardColors,
    detailSelectedCardColor: Color,
    detailSelectedCardColors: CardColors,
    onUpdateAll: () -> Unit,
    onUpdatePackage: (String) -> Unit,
    onSelectInstalledCategory: (ExtensionListCategory?) -> Unit,
    onSelectNotInstalledCategory: (ExtensionListCategory?) -> Unit,
    onOpenExtension: (ManagedExtension) -> Unit,
    onOpenContentExtension: (ManagedExtension) -> Unit,
    onInstallAvailable: (AvailableExtension) -> Unit,
    modifier: Modifier = Modifier,
) {
    val hasUpdatesGroup = updatableExtensions.isNotEmpty()
    val allGroupKeys = remember(extensionIds) {
        extensionIds.mapTo(mutableSetOf()) { "ext-all-$it" }
    }
    val firstAllKey = extensionIds.firstOrNull()?.let { "ext-all-$it" } ?: ""
    val lastAllKey = extensionIds.lastOrNull()?.let { "ext-all-$it" } ?: ""

    EchoPullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        state = pullToRefreshState,
        listState = listState,
        enabled = !dragController.isDragging,
        canPull = canPull,
        modifier = modifier,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .onGloballyPositioned { listCoordinates.value = it }
                    .then(headerPinning?.scrollModifier ?: Modifier),
                userScrollEnabled = !dragController.isDragging,
            ) {
                pullToRefreshIndicatorItem()

                if (showLinkOpenerBanner) {
                    item(key = "link-opener-banner", contentType = "link-opener") {
                        EchoLinkOpenerBanner(linkOpenerStatus, isBuildingLinkOpener, onInstallOrUpdateLinkOpener)
                    }
                }

                if (activeExtensionInstalls.isNotEmpty()) {
                    extensionsInstallingSection(
                        listState = listState,
                        pinHeaders = pinHeaders,
                        headerPinning = headerPinning,
                        headerOffset = headerOffset,
                        activeInstalls = activeExtensionInstalls,
                        wasmCompileStatus = wasmCompileStatus,
                        wasmCompilingExtensionName = wasmCompilingExtensionName,
                        cardColors = cardColors,
                    )
                }

                if (hasUpdatesGroup) {
                    extensionsUpdatesSection(
                        listState = listState,
                        pinHeaders = pinHeaders,
                        headerPinning = headerPinning,
                        headerOffset = headerOffset,
                        updatableExtensions = updatableExtensions,
                        updatingPackageIds = updatingPackageIds,
                        showAdultExtensions = showAdultExtensions,
                        activeDetailExtensionId = activeDetailExtensionId,
                        cardColors = cardColors,
                        detailSelectedCardColors = detailSelectedCardColors,
                        onUpdateAll = onUpdateAll,
                        onOpenExtension = onOpenExtension,
                        onUpdatePackage = onUpdatePackage,
                    )
                }

                extensionsInstalledSection(
                    listState = listState,
                    pinHeaders = pinHeaders,
                    headerPinning = headerPinning,
                    headerOffset = headerOffset,
                    installedTotalCount = installedTotalCount,
                    allExtensions = allExtensions,
                    selectedCategory = selectedCategory,
                    categoryCounts = categoryCounts,
                    showAdultExtensions = showAdultExtensions,
                    allExtensionsStartIndex = allExtensionsStartIndex,
                    dragController = dragController,
                    allGroupKeys = allGroupKeys,
                    firstAllKey = firstAllKey,
                    lastAllKey = lastAllKey,
                    listCoordinates = currentListCoordinates,
                    rowMinHeight = rowMinHeight,
                    onRowHeightMeasured = onRowHeightMeasured,
                    activeDetailExtensionId = activeDetailExtensionId,
                    cardColor = cardColor,
                    detailSelectedCardColor = detailSelectedCardColor,
                    onSelectCategory = onSelectInstalledCategory,
                    onOpenExtension = onOpenExtension,
                    onOpenContentExtension = onOpenContentExtension,
                )

                if (allNotInstalledCount > 0) {
                    extensionsNotInstalledSection(
                        listState = listState,
                        pinHeaders = pinHeaders,
                        headerPinning = headerPinning,
                        headerOffset = headerOffset,
                        allNotInstalledCount = allNotInstalledCount,
                        notInstalledExtensions = notInstalledExtensions,
                        selectedNotInstalledCategory = selectedNotInstalledCategory,
                        notInstalledCategoryCounts = notInstalledCategoryCounts,
                        installingPackageIds = installingPackageIds,
                        showAdultExtensions = showAdultExtensions,
                        cardColors = cardColors,
                        onSelectCategory = onSelectNotInstalledCategory,
                        onInstall = onInstallAvailable,
                    )
                }

                item(key = "extensions-footer", contentType = "footer") {
                    ExtensionsFooter(
                        listState = listState,
                        hasAnyExtensions = installedTotalCount > 0 || allNotInstalledCount > 0,
                        installedCount = allExtensions.size,
                        availableTotalCount = allNotInstalledCount,
                        availableShownCount = notInstalledExtensions.size,
                    )
                }
            }

            LazyListFastScrollbar(
                listState = listState,
                enabled = !dragController.isDragging,
                resetKey = listOf(
                    selectedCategory,
                    selectedNotInstalledCategory,
                    activeExtensionInstalls.isNotEmpty(),
                    hasUpdatesGroup,
                    showAdultExtensions,
                ),
                gutterWidth = MaterialGroupDefaults.HorizontalPadding,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .fillMaxHeight()
                    .padding(vertical = 4.dp),
            )
        }
    }
}

private fun LazyListScope.extensionsInstallingSection(
    listState: LazyListState,
    pinHeaders: Boolean,
    headerPinning: CompactListHeaders?,
    headerOffset: ((LazyListItemInfo) -> Int)?,
    activeInstalls: List<AppActivityStatusController.ExtensionInstallProgress>,
    wasmCompileStatus: WasmRuntimeCompileStatus,
    wasmCompilingExtensionName: String?,
    cardColors: CardColors,
) {
    listHeader(
        key = "installing-header",
        contentType = "section-header",
        pinned = pinHeaders,
    ) {
        EchoSectionHeader(
            title = "Installing",
            modifier = (headerPinning?.measureModifier ?: Modifier).stickyHeaderEdgeMask(
                state = listState,
                key = "installing-header",
                headerOffset = headerOffset,
                clipAfterContentPadding = true,
            ),
            contentPadding = PaddingValues(start = 16.dp, end = 8.dp, top = 0.dp, bottom = 8.dp),
        )
    }
    materialGroup(
        lazyListState = listState,
        roundedCornerRadius = MaterialGroupDefaults.OuterRadius,
        gap = MaterialGroupDefaults.CardGap,
        stickyHeaderOffset = headerOffset,
    ) {
        activeInstalls.forEach { install ->
            card(
                key = "ext-installing-${install.id}",
                contentType = "ext-installing",
                colors = cardColors,
                modifier = Modifier.padding(horizontal = MaterialGroupDefaults.HorizontalPadding),
            ) {
                ExtensionInstallingRow(
                    item = install,
                    wasmCompileStatus = wasmCompileStatus,
                    wasmCompilingExtensionName = wasmCompilingExtensionName,
                )
            }
        }
    }
    item(key = "installing-spacer", contentType = "spacer") {
        Spacer(Modifier.height(12.dp))
    }
}

private fun LazyListScope.extensionsUpdatesSection(
    listState: LazyListState,
    pinHeaders: Boolean,
    headerPinning: CompactListHeaders?,
    headerOffset: ((LazyListItemInfo) -> Int)?,
    updatableExtensions: List<Pair<ManagedExtension, EchoAvailableUpdate>>,
    updatingPackageIds: Set<String>,
    showAdultExtensions: Boolean,
    activeDetailExtensionId: String?,
    cardColors: CardColors,
    detailSelectedCardColors: CardColors,
    onUpdateAll: () -> Unit,
    onOpenExtension: (ManagedExtension) -> Unit,
    onUpdatePackage: (String) -> Unit,
) {
    listHeader(
        key = "updates-header",
        contentType = "section-header",
        pinned = pinHeaders,
    ) {
        val updateAllAction: (@Composable () -> Unit)? = if (updatableExtensions.size > 1) {
            { UpdateAllButton(enabled = updatingPackageIds.isEmpty(), onClick = onUpdateAll) }
        } else {
            null
        }
        EchoSectionHeader(
            title = "Update available",
            modifier = (headerPinning?.measureModifier ?: Modifier).stickyHeaderEdgeMask(
                state = listState,
                key = "updates-header",
                headerOffset = headerOffset,
                clipAfterContentPadding = true,
            ),
            contentPadding = PaddingValues(start = 16.dp, end = 8.dp, top = 0.dp, bottom = 8.dp),
            content = updateAllAction,
        )
    }
    materialGroup(
        lazyListState = listState,
        roundedCornerRadius = MaterialGroupDefaults.OuterRadius,
        gap = MaterialGroupDefaults.CardGap,
        stickyHeaderOffset = headerOffset,
    ) {
        updatableExtensions.forEach { pair ->
            val extension = pair.first
            val update = pair.second
            card(
                key = "ext-update-${extension.packageId}",
                contentType = "ext-update",
                colors = if (extension.id == activeDetailExtensionId) detailSelectedCardColors else cardColors,
                modifier = Modifier.padding(horizontal = MaterialGroupDefaults.HorizontalPadding),
            ) {
                ExtensionUpdateRow(
                    extension = extension,
                    update = update,
                    isUpdating = extension.packageId in updatingPackageIds,
                    showAdultBadge = showAdultExtensions,
                    onClick = { onOpenExtension(extension) },
                    onUpdate = { onUpdatePackage(extension.packageId) },
                )
            }
        }
    }
    item(key = "updates-spacer", contentType = "spacer") {
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun UpdateAllButton(
    enabled: Boolean,
    onClick: () -> Unit,
) {
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        OutlinedButton(
            onClick = onClick,
            enabled = enabled,
            shapes = ButtonDefaults.shapes(),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = colorScheme.tertiary),
            border = ButtonDefaults.outlinedButtonBorder(enabled = enabled),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
            modifier = Modifier.height(32.dp),
        ) {
            Text(
                text = "Update all",
                style = typography.labelLarge,
            )
        }
    }
}

private fun LazyListScope.extensionsInstalledSection(
    listState: LazyListState,
    pinHeaders: Boolean,
    headerPinning: CompactListHeaders?,
    headerOffset: ((LazyListItemInfo) -> Int)?,
    installedTotalCount: Int,
    allExtensions: List<ManagedExtension>,
    selectedCategory: ExtensionListCategory?,
    categoryCounts: Map<ExtensionListCategory, Int>,
    showAdultExtensions: Boolean,
    allExtensionsStartIndex: Int,
    dragController: ExtensionDragController,
    allGroupKeys: Set<String>,
    firstAllKey: String,
    lastAllKey: String,
    listCoordinates: () -> LayoutCoordinates?,
    rowMinHeight: Dp,
    onRowHeightMeasured: (Int) -> Unit,
    activeDetailExtensionId: String?,
    cardColor: Color,
    detailSelectedCardColor: Color,
    onSelectCategory: (ExtensionListCategory?) -> Unit,
    onOpenExtension: (ManagedExtension) -> Unit,
    onOpenContentExtension: (ManagedExtension) -> Unit,
) {
    listHeader(
        key = "all-extensions-header",
        contentType = "section-header",
        pinned = pinHeaders,
    ) {
        EchoSectionHeader(
            title = "Installed",
            modifier = (headerPinning?.measureModifier ?: Modifier).stickyHeaderEdgeMask(
                state = listState,
                key = "all-extensions-header",
                headerOffset = headerOffset,
                clipAfterContentPadding = true,
            ),
            contentPadding = PaddingValues(start = 16.dp, end = 8.dp, top = 0.dp, bottom = 8.dp),
            content = {
                ExtensionCategoryFilterDropdown(
                    selectedCategory = selectedCategory,
                    totalCount = installedTotalCount,
                    categoryCounts = categoryCounts,
                    onSelect = onSelectCategory,
                )
            },
        )
    }

    if (allExtensions.isEmpty()) {
        item(key = "all-extensions-empty", contentType = "empty") {
            ExtensionsEmptyMessage(
                listState = listState,
                key = "all-extensions-empty",
                verticalPadding = 32.dp,
                message = when {
                    showAdultExtensions && (installedTotalCount == 0 || selectedCategory == null) ->
                        "No 18+ extensions installed"
                    showAdultExtensions ->
                        "No 18+ ${selectedCategory?.label?.lowercase()} extensions installed"
                    installedTotalCount == 0 || selectedCategory == null ->
                        "No extensions installed"
                    else ->
                        "No ${selectedCategory.label.lowercase()} extensions installed"
                },
            )
        }
        return
    }

    val groupIndices = allExtensionsStartIndex until (allExtensionsStartIndex + allExtensions.size)
    itemsIndexed(
        items = allExtensions,
        key = { _, ext -> "ext-all-${ext.id}" },
        contentType = { _, _ -> "ext-all" },
    ) { localIndex, extension ->
        val openAction: (() -> Unit)? = if (extension.isOpenableContent) {
            { onOpenContentExtension(extension) }
        } else {
            null
        }
        DraggableExtensionRowSlot(
            extension = extension,
            localIndex = localIndex,
            totalCount = allExtensions.size,
            listState = listState,
            dragController = dragController,
            allGroupKeys = allGroupKeys,
            firstAllKey = firstAllKey,
            lastAllKey = lastAllKey,
            groupIndices = groupIndices,
            headerOffset = headerOffset,
            listCoordinates = listCoordinates,
            rowMinHeight = rowMinHeight,
            onHeightMeasured = onRowHeightMeasured,
            showAdultBadge = showAdultExtensions,
            isDetailSelected = extension.id == activeDetailExtensionId,
            cardColor = cardColor,
            detailSelectedCardColor = detailSelectedCardColor,
            onClick = { onOpenExtension(extension) },
            onOpen = openAction,
        )
    }
}

private fun LazyListScope.extensionsNotInstalledSection(
    listState: LazyListState,
    pinHeaders: Boolean,
    headerPinning: CompactListHeaders?,
    headerOffset: ((LazyListItemInfo) -> Int)?,
    allNotInstalledCount: Int,
    notInstalledExtensions: List<AvailableExtension>,
    selectedNotInstalledCategory: ExtensionListCategory?,
    notInstalledCategoryCounts: Map<ExtensionListCategory, Int>,
    installingPackageIds: Set<String>,
    showAdultExtensions: Boolean,
    cardColors: CardColors,
    onSelectCategory: (ExtensionListCategory?) -> Unit,
    onInstall: (AvailableExtension) -> Unit,
) {
    item(key = "installed-spacer", contentType = "spacer") {
        Spacer(Modifier.height(12.dp))
    }
    listHeader(
        key = "not-installed-header",
        contentType = "section-header",
        pinned = pinHeaders,
    ) {
        EchoSectionHeader(
            title = "Not Installed",
            modifier = (headerPinning?.measureModifier ?: Modifier).stickyHeaderEdgeMask(
                state = listState,
                key = "not-installed-header",
                headerOffset = headerOffset,
                clipAfterContentPadding = true,
            ),
            contentPadding = PaddingValues(start = 16.dp, end = 8.dp, top = 0.dp, bottom = 8.dp),
            content = {
                ExtensionCategoryFilterDropdown(
                    selectedCategory = selectedNotInstalledCategory,
                    totalCount = allNotInstalledCount,
                    categoryCounts = notInstalledCategoryCounts,
                    onSelect = onSelectCategory,
                )
            },
        )
    }

    if (notInstalledExtensions.isEmpty()) {
        item(key = "not-installed-empty", contentType = "empty") {
            ExtensionsEmptyMessage(
                listState = listState,
                key = "not-installed-empty",
                verticalPadding = 24.dp,
                message = when {
                    showAdultExtensions && selectedNotInstalledCategory == null ->
                        "No 18+ extensions available"
                    showAdultExtensions ->
                        "No 18+ ${selectedNotInstalledCategory?.label?.lowercase()} extensions available"
                    selectedNotInstalledCategory == null ->
                        "No extensions available"
                    else ->
                        "No ${selectedNotInstalledCategory.label.lowercase()} extensions available"
                },
            )
        }
        return
    }

    materialGroup(
        lazyListState = listState,
        roundedCornerRadius = MaterialGroupDefaults.OuterRadius,
        gap = MaterialGroupDefaults.CardGap,
        stickyHeaderOffset = headerOffset,
    ) {
        notInstalledExtensions.forEach { extension ->
            card(
                key = "ext-available-${extension.id}",
                contentType = "ext-available",
                colors = cardColors,
                modifier = Modifier.padding(horizontal = MaterialGroupDefaults.HorizontalPadding),
            ) {
                AvailableExtensionRow(
                    extension = extension,
                    isInstalling = extension.packageId in installingPackageIds,
                    showAdultBadge = showAdultExtensions,
                    onInstall = { onInstall(extension) },
                )
            }
        }
    }
}

@Composable
private fun ExtensionsEmptyMessage(
    listState: LazyListState,
    key: String,
    verticalPadding: Dp,
    message: String,
) {
    Box(
        modifier = Modifier
            .stickyHeaderEdgeMask(
                state = listState,
                key = key,
                clipAfterContentPadding = true,
            )
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = verticalPadding),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = message,
            style = typography.bodyMedium,
            color = colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ExtensionsFooter(
    listState: LazyListState,
    hasAnyExtensions: Boolean,
    installedCount: Int,
    availableTotalCount: Int,
    availableShownCount: Int,
) {
    if (!hasAnyExtensions) {
        Spacer(Modifier.height(76.dp))
        return
    }
    val summary = buildString {
        append("$installedCount installed")
        if (availableTotalCount > 0) {
            append(" · $availableShownCount available")
        }
    }
    Box(
        modifier = Modifier
            .stickyHeaderEdgeMask(
                state = listState,
                key = "extensions-footer",
                clipAfterContentPadding = true,
            )
            .fillMaxWidth()
            .heightIn(min = 76.dp)
            .padding(start = 16.dp, end = 128.dp, top = 12.dp, bottom = 12.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_info),
                contentDescription = null,
                tint = colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier
                    .padding(top = 1.dp)
                    .size(16.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = summary,
                    style = typography.labelMedium,
                    color = colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "Use + to add a repo, link, or file.",
                    style = typography.bodySmall,
                    color = colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                )
            }
        }
    }
}
