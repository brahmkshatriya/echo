package dev.brahmkshatriya.echo.app.ui.extensions

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialShapes.Companion.Circle
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallExtendedFloatingActionButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.brahmkshatriya.echo.app.extensions.ExtensionLoadState
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.extensions.PlatformLinkOpener
import dev.brahmkshatriya.echo.app.ui.CrashLogs
import dev.brahmkshatriya.echo.app.ui.rememberRestorableLazyListState
import dev.brahmkshatriya.echo.app.ui.components.EchoTopBarBackButton
import dev.brahmkshatriya.echo.app.ui.components.ExtensionHeaderBackdropBox
import dev.brahmkshatriya.echo.app.ui.components.ExtensionIcon
import dev.brahmkshatriya.echo.app.ui.components.LocalCurrentNavKey
import dev.brahmkshatriya.echo.app.ui.components.LocalMainBackStack
import dev.brahmkshatriya.echo.app.ui.components.LocalPaneInfo
import dev.brahmkshatriya.echo.app.ui.components.LocalSnackbarHostState
import dev.brahmkshatriya.echo.app.ui.components.MaterialGroupDefaults
import dev.brahmkshatriya.echo.app.ui.components.ScaledTopAppBar
import dev.brahmkshatriya.echo.app.ui.components.SwipeableSnackbarHost
import dev.brahmkshatriya.echo.app.ui.components.effectiveCollapsedFraction
import dev.brahmkshatriya.echo.app.ui.components.hiddenFraction
import dev.brahmkshatriya.echo.app.ui.components.isCompactListWindow
import dev.brahmkshatriya.echo.app.ui.components.navigateFrom
import dev.brahmkshatriya.echo.app.ui.components.paneOnly
import dev.brahmkshatriya.echo.app.ui.components.popFrom
import dev.brahmkshatriya.echo.app.ui.components.popToMain
import dev.brahmkshatriya.echo.app.ui.components.rememberExtensionHeaderShapeColors
import dev.brahmkshatriya.echo.app.ui.components.rememberKeyIndices
import dev.brahmkshatriya.echo.app.ui.components.rememberResponsiveTopAppBarScrollBehavior
import dev.brahmkshatriya.echo.app.ui.components.snackbarFabAnchor
import dev.brahmkshatriya.echo.app.ui.components.topBarWheelScroll
import dev.brahmkshatriya.echo.app.ui.feed.feedScaffoldBodyPadding
import dev.brahmkshatriya.echo.app.ui.isSameAppDestination
import dev.brahmkshatriya.echo.app.ui.theme.LocalSurfaceColor
import dev.brahmkshatriya.echo.models.Capability
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_back
import echo.client.generated.resources.ic_close
import echo.client.generated.resources.ic_delete
import echo.client.generated.resources.ic_language
import echo.client.generated.resources.ic_open_in_new
import echo.client.generated.resources.ic_refresh
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

// Retained for ExtensionWebViewOverlay in the same package.
internal val DetailGroupCornerRadius = MaterialGroupDefaults.OuterRadius

@Composable
fun ExtensionDetailPage(
    extensionId: String,
    targetSettingKey: String? = null,
    modifier: Modifier = Modifier,
) {
    val extensionComponent = LocalExtensionComponent.current
    val authController = LocalExtensionAuthController.current
    val viewModel = viewModel(key = "ext-detail-$extensionId") {
        ExtensionDetailViewModel(extensionComponent, extensionId)
    }
    val backStack = LocalMainBackStack.current
    val currentNavKey = LocalCurrentNavKey.current
    val paneInfo = LocalPaneInfo.current
    val showBack by remember(backStack) {
        derivedStateOf { (backStack?.size ?: 0) > 1 }
    }
    val isSidePane = paneInfo.isMultiPane && !paneInfo.isFirst
    val navIconRes = if (isSidePane) Res.drawable.ic_close else Res.drawable.ic_back
    val navDescription = if (isSidePane) "Close" else "Back"
    val topAndHorizontalInsets =
        WindowInsets.safeDrawing.paneOnly(paneInfo, top = true, start = true, end = true)
    val horizontalInsets = WindowInsets.safeDrawing.paneOnly(paneInfo, start = true, end = true)
    val bottomInsets = WindowInsets.safeDrawing.paneOnly(paneInfo, bottom = true)
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    val appSnackbarHostState = LocalSnackbarHostState.current
    val snackbarHostState = appSnackbarHostState ?: remember { SnackbarHostState() }
    val listState = rememberRestorableLazyListState(key = "ext-detail:$extensionId")
    val keyIndices = rememberKeyIndices(extensionId)
    val compactWindow = isCompactListWindow()
    val scrollBehavior = rememberResponsiveTopAppBarScrollBehavior(
        listState = listState,
        hideWhenCompact = compactWindow,
        persistKey = "ext-detail:$extensionId",
    )
    KeyTrackedLazyColumnJumpEffect(
        destinationId = extensionId,
        listState = listState,
        keyIndices = keyIndices,
        targetKey = targetSettingKey,
    )

    val extension = viewModel.extension
    val linkOpenerStatus by PlatformLinkOpener.status.collectAsState()
    val extensionCrashCount by remember(extensionComponent.database, extensionId) {
        extensionComponent.database.crashLogs.observeCountForExtension(extensionId)
    }.collectAsState(initial = 0L)
    val cardColor = LocalSurfaceColor.current.takeIf { it != Color.Unspecified } ?: colorScheme.surface
    val cardColors = MaterialGroupDefaults.surfaceCardColors()
    val linkWarningCardColors = CardDefaults.cardColors(
        containerColor = colorScheme.tertiaryContainer.copy(alpha = 0.25f),
        contentColor = colorScheme.onSurface,
    )

    val showMessage: (String) -> Unit = remember(scope, snackbarHostState) {
        { message ->
            scope.launch {
                snackbarHostState.currentSnackbarData?.dismiss()
                snackbarHostState.showSnackbar(message)
            }
        }
    }
    val openUrl: (String) -> Unit = remember(uriHandler, showMessage) {
        { url ->
            val safeUrl = sanitizeHttpUrl(url)
            if (safeUrl == null) {
                showMessage("Unsupported link")
            } else {
                runCatching { uriHandler.openUri(safeUrl) }
                    .onFailure { showMessage("Unable to open link") }
            }
        }
    }
    val backupHandlers = rememberJsonSettingsBackupHandlers(
        onMessage = showMessage,
        onImportRawJson = { rawJson ->
            viewModel.importSettings(
                rawJson = rawJson,
                onSuccess = { count ->
                    showMessage("Imported $count setting${if (count == 1) "" else "s"}")
                },
                onError = showMessage,
            )
        },
    )
    val navigateBack: () -> Unit = remember(backStack, currentNavKey) {
        { backStack?.popFrom(currentNavKey) }
    }
    val openCrashLogs: () -> Unit = remember(backStack, currentNavKey, extensionId) {
        {
            backStack?.navigateFrom(
                sourceKey = currentNavKey ?: backStack.lastOrNull(),
                target = CrashLogs(initialExtensionId = extensionId),
                isSameDestination = ::isSameAppDestination,
            )
        }
    }
    val linkOpenerInstaller = rememberLinkOpenerInstaller(onError = showMessage)

    Surface(
        modifier = modifier.fillMaxSize(),
        color = colorScheme.surfaceContainer,
    ) {
        if (extension == null) {
            ExtensionNotFoundContent(
                showBack = showBack,
                navIconRes = navIconRes,
                navDescription = navDescription,
                topAndHorizontalInsets = topAndHorizontalInsets,
                onNavigateBack = navigateBack,
            )
            return@Surface
        }

        val availableUpdate = extensionComponent.availableUpdates[extension.packageId]
        val isUpdating = extension.packageId in extensionComponent.updatingPackageIds
        val activeProgress = extensionComponent.activeExtensionProgress[extension.id].orEmpty()
        val canOpen = extension.isOpenableContent
        val fabExpanded by remember(listState, scrollBehavior) {
            derivedStateOf {
                scrollBehavior.effectiveCollapsedFraction < 0.05f &&
                    listState.firstVisibleItemIndex == 0 &&
                    listState.firstVisibleItemScrollOffset == 0
            }
        }
        val showAuthSection =
            Capability.Auth in extension.capabilities ||
                extension.authMethods.isNotEmpty() ||
                extension.accounts.isNotEmpty()
        val settingsSections = remember(extension.settingsSchema) {
            partitionSettingsSchema(extension.settingsSchema)
        }
        val showSettingsBackup =
            extension.settingsSchema.isNotEmpty() || extension.settingsValues.isNotEmpty()
        val otherWasmExtensions = remember(extensionComponent.extensions, extension.id) {
            extensionComponent.extensions
                .filter { it.id != extension.id }
                .sortedBy { it.name.lowercase() }
        }
        val snackbarInsets = WindowInsets.safeDrawing.paneOnly(
            paneInfo,
            bottom = !canOpen,
            start = true,
            end = true,
        )

        val openCurrentExtension: () -> Unit = {
            viewModel.openExtension(
                onOpened = { route -> backStack?.popToMain(route) },
                onError = showMessage,
            )
        }

        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(scrollBehavior.nestedScrollConnection)
                .topBarWheelScroll(scrollBehavior, expandOnly = true),
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0.dp),
            snackbarHost = {
                if (appSnackbarHostState == null) {
                    SwipeableSnackbarHost(
                        hostState = snackbarHostState,
                        modifier = Modifier.windowInsetsPadding(snackbarInsets),
                    )
                }
            },
            floatingActionButton = {
                ExtensionDetailOpenFab(
                    visible = canOpen,
                    expanded = fabExpanded,
                    extensionId = extensionId,
                    insets = WindowInsets.safeDrawing.paneOnly(paneInfo, bottom = true, end = true),
                    onClick = openCurrentExtension,
                )
            },
            topBar = {
                ExtensionDetailTopBar(
                    extension = extension,
                    showBack = showBack,
                    navIconRes = navIconRes,
                    navDescription = navDescription,
                    isReloading = viewModel.isReloading,
                    isBusy = viewModel.isBusy,
                    windowInsets = topAndHorizontalInsets,
                    scrollBehavior = scrollBehavior,
                    hideOnScroll = compactWindow,
                    isContentScrolling = { listState.isScrollInProgress },
                    onNavigateBack = navigateBack,
                    onOpenRepo = openUrl,
                    onReload = { viewModel.reload(showMessage) },
                    onRequestUninstall = { viewModel.confirmUninstallVisible = true },
                )
            },
        ) { padding ->
            ExtensionDetailBody(
                extension = extension,
                viewModel = viewModel,
                authController = authController,
                listState = listState,
                keyIndices = keyIndices,
                snackbarHostState = snackbarHostState,
                cardColor = cardColor,
                cardColors = cardColors,
                linkWarningCardColors = linkWarningCardColors,
                availableUpdate = availableUpdate,
                isUpdating = isUpdating,
                activeProgress = activeProgress,
                canOpen = canOpen,
                showAuthSection = showAuthSection,
                settingsSections = settingsSections,
                showSettingsBackup = showSettingsBackup,
                otherWasmExtensions = otherWasmExtensions,
                allowAdultContent = extensionComponent.showAdultExtensions,
                linkOpenerStatus = linkOpenerStatus,
                isBuildingLinkOpener = linkOpenerInstaller.isBuilding,
                onInstallOrUpdateLinkOpener = linkOpenerInstaller::installOrUpdate,
                onOpenUrl = openUrl,
                onExportSettings = backupHandlers.exportJson,
                onImportSettings = backupHandlers.launchImport,
                crashLogCount = extensionCrashCount,
                onOpenCrashLogs = openCrashLogs,
                onMessage = showMessage,
                modifier = Modifier
                    .fillMaxSize()
                    .feedScaffoldBodyPadding(
                        innerPadding = padding,
                        bottomInsets = bottomInsets,
                        extraTop = { 8.dp * scrollBehavior.hiddenFraction },
                        extraBottom = MaterialGroupDefaults.HorizontalPadding,
                    )
                    .windowInsetsPadding(horizontalInsets),
            )
        }

        ExtensionDetailOverlays(
            extension = extension,
            viewModel = viewModel,
            authController = authController,
            onNavigateBack = navigateBack,
            onMessage = showMessage,
        )
    }
}

@Composable
private fun ExtensionDetailTopBar(
    extension: ManagedExtension,
    showBack: Boolean,
    navIconRes: DrawableResource,
    navDescription: String,
    isReloading: Boolean,
    isBusy: Boolean,
    windowInsets: WindowInsets,
    scrollBehavior: TopAppBarScrollBehavior,
    hideOnScroll: Boolean,
    isContentScrolling: () -> Boolean,
    onNavigateBack: () -> Unit,
    onOpenRepo: (String) -> Unit,
    onReload: () -> Unit,
    onRequestUninstall: () -> Unit,
) {
    val shapeSeed = extension.id.hashCode()
    val shapeColors = rememberExtensionHeaderShapeColors(
        extension = extension,
        fallbackSeed = shapeSeed,
    )
    ExtensionHeaderBackdropBox(
        seed = shapeSeed,
        colors = shapeColors,
        scrollBehavior = scrollBehavior,
    ) { textBounds ->
        ScaledTopAppBar(
            title = extension.name,
            subtitle = "v${extension.version} · ${extension.source.label}",
            icon = {
                ExtensionIcon(
                    extension = extension,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(Circle.toShape()),
                    fallbackIconSize = 24.dp,
                )
            },
            navigationIcon = {
                EchoTopBarBackButton(
                    visible = showBack,
                    iconRes = navIconRes,
                    contentDescription = navDescription,
                    onClick = onNavigateBack,
                )
            },
            actions = {
                ExtensionDetailTopBarActions(
                    extension = extension,
                    isReloading = isReloading,
                    isBusy = isBusy,
                    onOpenRepo = onOpenRepo,
                    onReload = onReload,
                    onRequestUninstall = onRequestUninstall,
                )
            },
            hideOnScroll = hideOnScroll,
            windowInsets = windowInsets,
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = Color.Transparent,
                scrolledContainerColor = Color.Transparent,
            ),
            scrollBehavior = scrollBehavior,
            isContentScrolling = isContentScrolling,
            onExpandedTextBoundsMeasured = textBounds::update,
        )
    }
}

@Composable
private fun ExtensionDetailTopBarActions(
    extension: ManagedExtension,
    isReloading: Boolean,
    isBusy: Boolean,
    onOpenRepo: (String) -> Unit,
    onReload: () -> Unit,
    onRequestUninstall: () -> Unit,
) {
    val repoUrl = sanitizeHttpUrl(extension.manifest.repoUrl)
    if (repoUrl != null) {
        ChipTooltip(
            title = "Repository",
            description = "Open extension source page",
        ) {
            IconButton(
                onClick = { onOpenRepo(repoUrl) },
                shapes = IconButtonDefaults.shapes(),
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_language),
                    contentDescription = "Open repository",
                )
            }
        }
    }
    val isError = extension.state is ExtensionLoadState.Error
    val reloadTooltip = if (isError) "Retry loading this extension" else "Check for updates"
    ChipTooltip(
        title = if (isError) "Retry" else "Updates",
        description = reloadTooltip,
    ) {
        IconButton(
            onClick = onReload,
            enabled = !isReloading,
            shapes = IconButtonDefaults.shapes(),
            colors = IconButtonDefaults.iconButtonColors(
                disabledContentColor = colorScheme.primary,
            ),
        ) {
            if (isReloading) {
                LoadingIndicator(
                    modifier = Modifier.size(24.dp),
                    color = LocalContentColor.current,
                )
            } else {
                Icon(
                    painter = painterResource(Res.drawable.ic_refresh),
                    contentDescription = reloadTooltip,
                )
            }
        }
    }
    if (extension.canUninstall) {
        ChipTooltip(
            title = "Uninstall",
            description = "Remove this extension package",
        ) {
            IconButton(
                onClick = onRequestUninstall,
                enabled = !isBusy,
                shapes = IconButtonDefaults.shapes(),
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_delete),
                    contentDescription = "Uninstall extension",
                )
            }
        }
    }
}

@Composable
private fun ExtensionNotFoundContent(
    showBack: Boolean,
    navIconRes: DrawableResource,
    navDescription: String,
    topAndHorizontalInsets: WindowInsets,
    onNavigateBack: () -> Unit,
) {
    Scaffold(
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets(0.dp),
        topBar = {
            ScaledTopAppBar(
                title = "Extension",
                modifier = Modifier.windowInsetsPadding(topAndHorizontalInsets),
                navigationIcon = {
                    EchoTopBarBackButton(
                        visible = showBack,
                        iconRes = navIconRes,
                        contentDescription = navDescription,
                        onClick = onNavigateBack,
                    )
                },
                windowInsets = WindowInsets(0.dp),
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent,
                    scrolledContainerColor = Color.Transparent,
                ),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = "Extension not found",
                style = typography.titleMedium,
                color = colorScheme.onSurface,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "This extension may have been uninstalled or removed.",
                style = typography.bodyMedium,
                color = colorScheme.onSurfaceVariant,
            )
            if (showBack) {
                Spacer(Modifier.height(16.dp))
                FilledTonalButton(
                    onClick = onNavigateBack,
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text("Go back")
                }
            }
        }
    }
}

@Composable
private fun ExtensionDetailOpenFab(
    visible: Boolean,
    expanded: Boolean,
    extensionId: String,
    insets: WindowInsets,
    onClick: () -> Unit,
) {
    Box(modifier = Modifier.windowInsetsPadding(insets)) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(motionScheme.defaultEffectsSpec()) +
                scaleIn(motionScheme.fastSpatialSpec(), initialScale = 0.8f),
            exit = fadeOut(motionScheme.fastEffectsSpec()) +
                scaleOut(motionScheme.fastSpatialSpec(), targetScale = 0.8f),
        ) {
            SmallExtendedFloatingActionButton(
                onClick = onClick,
                expanded = expanded,
                modifier = Modifier.snackbarFabAnchor("extension-detail-open-fab-$extensionId"),
                icon = {
                    Box(modifier = Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                        Icon(painterResource(Res.drawable.ic_open_in_new), "Open extension", Modifier.size(20.dp))
                    }
                },
                text = {
                    Text(
                        text = "Open",
                        maxLines = 1,
                        softWrap = false,
                    )
                },
            )
        }
    }
}
