package dev.brahmkshatriya.echo.app.ui.errors

import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallExtendedFloatingActionButton
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import dev.brahmkshatriya.echo.app.errors.recordReportedError
import dev.brahmkshatriya.echo.app.extensions.ExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionComponent
import dev.brahmkshatriya.echo.app.platform.PreventScreenshots
import dev.brahmkshatriya.echo.app.platform.setPlainText
import dev.brahmkshatriya.echo.app.playback.PlaybackError
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.storage.CrashLogKind
import dev.brahmkshatriya.echo.app.ui.BlockDesktopUnmountEffect
import dev.brahmkshatriya.echo.app.ui.ExtensionDetail
import dev.brahmkshatriya.echo.app.ui.Extensions
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.app.ui.components.BetterSheet
import dev.brahmkshatriya.echo.app.ui.components.EchoSectionHeader
import dev.brahmkshatriya.echo.app.ui.components.EchoTopBarBackButton
import dev.brahmkshatriya.echo.app.ui.components.ExtensionHeaderBackdropBox
import dev.brahmkshatriya.echo.app.ui.components.LazyListFastScrollbar
import dev.brahmkshatriya.echo.app.ui.components.LocalMainBackStack
import dev.brahmkshatriya.echo.app.ui.components.LocalSnackbarFabAnchors
import dev.brahmkshatriya.echo.app.ui.components.MaterialGroupDefaults
import dev.brahmkshatriya.echo.app.ui.components.ScaledTopAppBar
import dev.brahmkshatriya.echo.app.ui.components.SnackbarFabAnchors
import dev.brahmkshatriya.echo.app.ui.components.SwipeableSnackbarHost
import dev.brahmkshatriya.echo.app.ui.components.effectiveCollapsedFraction
import dev.brahmkshatriya.echo.app.ui.components.hiddenFraction
import dev.brahmkshatriya.echo.app.ui.components.isCompactListWindow
import dev.brahmkshatriya.echo.app.ui.components.materialGroup
import dev.brahmkshatriya.echo.app.ui.components.navigateFrom
import dev.brahmkshatriya.echo.app.ui.components.rememberResponsiveTopAppBarScrollBehavior
import dev.brahmkshatriya.echo.app.ui.components.resolveSnackbarBottomAvoidingFabs
import dev.brahmkshatriya.echo.app.ui.components.snackbarFabAnchor
import dev.brahmkshatriya.echo.app.ui.components.topBarWheelScroll
import dev.brahmkshatriya.echo.app.ui.extensions.ExtensionAuthController
import dev.brahmkshatriya.echo.app.ui.extensions.LocalExtensionAuthController
import dev.brahmkshatriya.echo.app.ui.feed.feedScaffoldBodyPadding
import dev.brahmkshatriya.echo.app.ui.isSameAppDestination
import dev.brahmkshatriya.echo.app.ui.shortcuts.mouseModalBackNavigation
import dev.brahmkshatriya.echo.app.ui.theme.LocalSurfaceColor
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_back
import echo.client.generated.resources.ic_check
import echo.client.generated.resources.ic_content_copy
import echo.client.generated.resources.ic_error
import io.ktor.client.HttpClient
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.painterResource

@Stable
class PlayerSnackbarAnchors {
    val tickerBounds = mutableStateMapOf<Int, Rect>()

    fun clear() = tickerBounds.clear()
}

val LocalPlayerSnackbarAnchors =
    staticCompositionLocalOf<PlayerSnackbarAnchors> {
        error("PlayerBottomSheet must provide snackbar anchors")
    }

@Composable
fun Modifier.playerTickerAnchor(entryId: Int): Modifier {
    val anchors = LocalPlayerSnackbarAnchors.current
    DisposableEffect(anchors, entryId) { onDispose { anchors.tickerBounds.remove(entryId) } }
    return onGloballyPositioned { anchors.tickerBounds[entryId] = it.boundsInRoot() }
}

/** One host above the sheet and all overlays; geometry is read only during placement. */
@Composable
fun PlaybackErrors(
    session: PlayerSession,
    sheet: BetterSheet,
    anchors: PlayerSnackbarAnchors,
    startPadding: () -> Dp,
    endPadding: Dp,
    bottomPadding: () -> Dp,
    onViewError: (ErrorDetailsRequest) -> Unit,
) {
    val viewError by rememberUpdatedState(onViewError)
    val extensionComponent by rememberUpdatedState(LocalExtensionComponent.current)
    val authController by rememberUpdatedState(LocalExtensionAuthController.current)
    val backStack by rememberUpdatedState(LocalMainBackStack.current)

    LaunchedEffect(session, sheet.snackBarHostState) {
        snapshotFlow { session.pendingErrors.firstOrNull() }
            .filterNotNull()
            .collectLatest { error ->
                presentPlaybackError(
                    error = error,
                    session = session,
                    sheet = sheet,
                    extensionComponent = extensionComponent,
                    authController = authController,
                    backStack = backStack,
                    onViewError = viewError,
                )
            }
    }
    FabAvoidingSnackbarOverlay(
        snackbarHostState = sheet.snackBarHostState,
        fabAnchors = LocalSnackbarFabAnchors.current,
        startPadding = startPadding,
        endPadding = { endPadding },
        bottomPadding = bottomPadding,
        resolveBaseBottom = { defaultBaseBottom, gapPx ->
            if (session.hasQueue) minOf(defaultBaseBottom, sheet.offsetState.value.roundToInt() - gapPx)
            else defaultBaseBottom
        },
        resolveFinalBottom = { collapsedBottom, snackbarHeight, viewportHeight, safeTopPx, safeBottomPx, gapPx ->
            val progress = sheet.progressState.value
            if (progress <= 0f) {
                collapsedBottom
            } else {
                val fallbackExpandedBottom = viewportHeight - safeBottomPx - 64.dp.roundToPx() - gapPx
                val tickerTop = anchors.tickerBounds[session.currentEntryId]?.top
                val expandedBottom = tickerTop
                    ?.takeIf { it >= snackbarHeight + safeTopPx + gapPx && it <= viewportHeight }
                    ?.minus(gapPx)
                    ?.roundToInt()
                    ?: fallbackExpandedBottom
                val expansion = ((progress - 0.5f) * 2f).coerceIn(0f, 1f)
                (collapsedBottom + (expandedBottom - collapsedBottom) * expansion).roundToInt()
            }
        },
    )
}

@Composable
private fun FabAvoidingSnackbarOverlay(
    snackbarHostState: SnackbarHostState,
    fabAnchors: SnackbarFabAnchors?,
    startPadding: () -> Dp,
    endPadding: () -> Dp,
    bottomPadding: () -> Dp,
    resolveBaseBottom: (defaultBaseBottom: Int, gapPx: Int) -> Int = { defaultBaseBottom, _ -> defaultBaseBottom },
    resolveFinalBottom: Density.(
        fabSafeBottom: Int,
        snackbarHeight: Int,
        viewportHeight: Int,
        safeTopPx: Int,
        safeBottomPx: Int,
        gapPx: Int,
    ) -> Int = { fabSafeBottom, _, _, _, _, _ -> fabSafeBottom },
) {
    val safePadding = WindowInsets.safeDrawing.asPaddingValues()
    val safeBottom = safePadding.calculateBottomPadding()
    val safeTop = safePadding.calculateTopPadding()
    var hostRootPosition by remember { mutableStateOf(Offset.Zero) }
    Layout(
        content = { SwipeableSnackbarHost(snackbarHostState) { data -> PlaybackErrorSnackbar(data) } },
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { hostRootPosition = it.positionInRoot() },
    ) { measurables, constraints ->
        val gap = 8.dp.roundToPx()
        val start = startPadding().roundToPx() + gap
        val end = endPadding().roundToPx() + gap
        val safeTopPx = safeTop.roundToPx()
        val safeBottomPx = safeBottom.roundToPx()
        val child = measurables.single().measure(
            constraints.copy(
                minWidth = 0,
                minHeight = 0,
                maxWidth = (constraints.maxWidth - start - end).coerceAtLeast(0),
            ),
        )
        val defaultBaseBottom = constraints.maxHeight - safeBottomPx - bottomPadding().roundToPx() - gap
        layout(constraints.maxWidth, constraints.maxHeight) {
            if (child.height == 0) {
                child.placeRelative(start, defaultBaseBottom)
                return@layout
            }
            val baseBottom = resolveBaseBottom(defaultBaseBottom, gap)
            val snackLeft =
                if (layoutDirection == LayoutDirection.Ltr) start.toFloat()
                else (constraints.maxWidth - start - child.width).toFloat()
            val fabSafeBottom = resolveSnackbarBottomAvoidingFabs(
                baseBottom = baseBottom,
                snackbarLeft = snackLeft,
                snackbarRight = snackLeft + child.width,
                snackbarHeight = child.height,
                viewportWidth = constraints.maxWidth,
                viewportHeight = constraints.maxHeight,
                hostRootPosition = hostRootPosition,
                fabBoundsInRoot = fabAnchors?.bounds?.values.orEmpty(),
                gapPx = gap,
            )
            val bottom = resolveFinalBottom(
                fabSafeBottom,
                child.height,
                constraints.maxHeight,
                safeTopPx,
                safeBottomPx,
                gap,
            )
            val y = (bottom - child.height).coerceAtLeast(safeTopPx + gap)
            child.placeRelative(start, y)
        }
    }
}

@Composable
internal fun PlaybackErrorSnackbar(data: SnackbarData) {
    val appColors = colorScheme
    val fallbackColors = remember { darkColorScheme() }
    val colors = if (appColors.surface.luminance() < 0.5f) appColors else fallbackColors
    MaterialTheme(colorScheme = colors) {
        val hasButtons = data.visuals.withDismissAction || data.visuals.actionLabel != null
        Snackbar(
            shape = MaterialTheme.shapes.large,
            containerColor = colors.surfaceContainerHigh,
            contentColor = colors.onSurface,
            actionOnNewLine = hasButtons,
            action = if (hasButtons) {
                {
                    PlaybackErrorSnackbarActions(
                        data = data,
                        dismissColor = colors.onSurfaceVariant,
                    )
                }
            } else {
                null
            },
        ) {
            Text(data.visuals.message, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun PlaybackErrorSnackbarActions(
    data: SnackbarData,
    dismissColor: Color,
) {
    Row(
        modifier = Modifier.padding(bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (data.visuals.withDismissAction) {
            TextButton(
                onClick = data::dismiss,
                colors = ButtonDefaults.textButtonColors(contentColor = dismissColor),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text("Dismiss")
            }
        }
        data.visuals.actionLabel?.let { label ->
            FilledTonalButton(
                onClick = data::performAction,
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
            ) {
                Text(label)
            }
        }
    }
}

private suspend fun presentPlaybackError(
    error: PlaybackError,
    session: PlayerSession,
    sheet: BetterSheet,
    extensionComponent: ExtensionComponent,
    authController: ExtensionAuthController?,
    backStack: NavBackStack<NavKey>?,
    onViewError: (ErrorDetailsRequest) -> Unit,
) {
    val extension = error.extensionId?.let(extensionComponent::get)
    extensionComponent.recordReportedError(
        error = error.error,
        fallbackTitle = error.title,
        header = error.header,
        kind = CrashLogKind.PlaybackError,
        extensionId = error.extensionId,
        extensionOverride = extension,
        echoError = error.echoError,
        rawMessage = error.rawMessage ?: error.title,
        subtitle = error.subtitle ?: formatExtensionSubtitle(extension),
        details = error.details,
    )
    val disabledPlayer = extensionComponent.extensions.firstOrNull {
        Capability.PlayerEngine in it.capabilities && !it.enabled
    }
    val resolved = resolveErrorSnackbar(
        error = error.error,
        echoError = error.echoError,
        rawMessage = error.rawMessage ?: error.title,
        fallbackTitle = error.title,
        header = error.header,
        subtitle = error.subtitle ?: formatExtensionSubtitle(extension),
        details = error.details,
        extensionId = error.extensionId,
        extensionName = extension?.name,
        extensionVersion = extension?.version,
        extensionSdkVersion = extension?.sdkVersion,
        canSignIn = authController != null && extension != null && extension.authMethods.isNotEmpty(),
        canOpenPermissions = backStack != null,
        canOpenExtensions = backStack != null,
        disabledPlayerExtensionId = disabledPlayer?.id,
        disabledPlayerExtensionName = disabledPlayer?.name,
        activeAccountId = extension?.activeAccount?.id,
        onRetry = error.onRetry,
    )
    val result = try {
        sheet.snackBarHostState.showSnackbar(
            message = resolved.message,
            actionLabel = resolved.action?.label,
            withDismissAction = resolved.withDismissAction,
            duration = resolved.duration,
        )
    } finally {
        session.dismissError(error.id)
    }
    val action = resolved.action ?: return
    if (result != SnackbarResult.ActionPerformed) return
    dispatchErrorSnackbarAction(
        action = action,
        authController = authController,
        onOpenPermissions = { extId ->
            val targetBackStack = backStack ?: return@dispatchErrorSnackbarAction
            sheet.collapse()
            targetBackStack.navigateFrom(
                sourceKey = targetBackStack.lastOrNull(),
                target = ExtensionDetail(extId),
                isSameDestination = ::isSameAppDestination,
            )
        },
        onOpenErrorDetails = onViewError,
        onOpenExtensions = {
            val targetBackStack = backStack ?: return@dispatchErrorSnackbarAction
            sheet.collapse()
            targetBackStack.navigateFrom(
                sourceKey = targetBackStack.lastOrNull(),
                target = Extensions,
                isSameDestination = ::isSameAppDestination,
            )
        },
        onEnableExtension = { extId, extName ->
            extensionComponent.launchOnUiScope {
                extensionComponent.setExtensionEnabled(extId, enabled = true)
                    .onSuccess {
                        sheet.snackBarHostState.currentSnackbarData?.dismiss()
                        sheet.snackBarHostState.showSnackbar("Enabled $extName")
                    }
                    .onFailure { err ->
                        sheet.snackBarHostState.currentSnackbarData?.dismiss()
                        sheet.snackBarHostState.showSnackbar(err.message ?: "Could not enable $extName")
                    }
            }
        },
    )
}

internal enum class ErrorCopyResult {
    PasteLinkCopied,
    RawTextCopied,
}

internal suspend fun uploadToPasteRs(text: String): Result<String> = withContext(Dispatchers.Default) {
    val client = HttpClient()
    try {
        withContext(client.engine.dispatcher) {
            withTimeoutOrNull(8.seconds) {
                val response = client.post("https://paste.rs/") {
                    contentType(ContentType.Text.Plain)
                    setBody(text)
                }
                check(response.status.isSuccess()) {
                    "paste.rs returned HTTP ${response.status.value}"
                }
                val link = response.bodyAsText().trim()
                check(link.startsWith("https://paste.rs/") || link.startsWith("http://paste.rs/")) {
                    "Unexpected paste.rs response"
                }
                Result.success(link)
            } ?: Result.failure(IllegalStateException("paste.rs upload timed out"))
        }
    } catch (ce: CancellationException) {
        throw ce
    } catch (t: Throwable) {
        Result.failure(t)
    } finally {
        client.close()
    }
}

internal suspend fun copyErrorToClipboard(
    clipboard: Clipboard,
    fullError: String,
): ErrorCopyResult {
    val shareText = ensureSharedErrorMetadata(fullError)
    val pasteUrl = uploadToPasteRs(shareText).getOrNull()
    return if (pasteUrl != null) {
        clipboard.setPlainText(pasteUrl)
        ErrorCopyResult.PasteLinkCopied
    } else {
        clipboard.setPlainText(shareText)
        ErrorCopyResult.RawTextCopied
    }
}

@Composable
internal fun ErrorDetailsPage(
    title: String,
    details: String,
    header: String = "Playback Error",
    subtitle: String? = null,
) {
    BlockDesktopUnmountEffect()
    val backStack = LocalMainBackStack.current
    val showBack by remember(backStack) {
        derivedStateOf { (backStack?.size ?: 0) > 1 }
    }
    val navigateBack: () -> Unit = remember(backStack) {
        {
            if (backStack != null && backStack.size > 1) {
                backStack.removeLastOrNull()
            }
        }
    }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val focusRequester = remember { FocusRequester() }
    val listState = rememberLazyListState()
    val compactWindow = isCompactListWindow()
    val scrollBehavior = rememberResponsiveTopAppBarScrollBehavior(
        listState = listState,
        hideWhenCompact = compactWindow,
    )
    val fabExpanded by remember(listState, scrollBehavior) {
        derivedStateOf {
            scrollBehavior.effectiveCollapsedFraction < 0.05f &&
                listState.firstVisibleItemIndex == 0 &&
                listState.firstVisibleItemScrollOffset == 0
        }
    }
    var showScreenshotPrompt by remember { mutableStateOf(false) }
    var isCopying by remember { mutableStateOf(false) }
    var justCopied by remember { mutableStateOf(false) }

    LaunchedEffect(justCopied) {
        if (justCopied) {
            delay(2.seconds)
            justCopied = false
        }
    }

    LaunchedEffect(Unit) {
        try {
            focusRequester.requestFocus()
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
        }
    }

    PreventScreenshots(enabled = true) {
        showScreenshotPrompt = true
    }

    val triggerCopy: () -> Unit = {
        if (!isCopying) {
            scope.launch {
                isCopying = true
                val uploadingJob = launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(
                        message = "Uploading error…",
                        duration = SnackbarDuration.Indefinite,
                    )
                }
                val result = try {
                    copyErrorToClipboard(clipboard, details)
                } finally {
                    uploadingJob.cancel()
                    snackbarHostState.currentSnackbarData?.dismiss()
                    isCopying = false
                }
                justCopied = true
                snackbarHostState.showSnackbar(
                    when (result) {
                        ErrorCopyResult.PasteLinkCopied -> "Copied paste.rs link"
                        ErrorCopyResult.RawTextCopied -> "Copied error details"
                    },
                )
            }
        }
    }

    val fabAnchors = remember { SnackbarFabAnchors() }
    val topAndHorizontalInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
    val horizontalInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)
    val bottomInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)
    val fabInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.End)

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.key == Key.PrintScreen && event.type == KeyEventType.KeyDown) {
                    showScreenshotPrompt = true
                    true
                } else {
                    false
                }
            },
        color = colorScheme.surfaceContainer,
    ) {
        CompositionLocalProvider(LocalSnackbarFabAnchors provides fabAnchors) {
            Box(Modifier.fillMaxSize()) {
                Scaffold(
                    modifier = Modifier
                        .fillMaxSize()
                        .nestedScroll(scrollBehavior.nestedScrollConnection)
                        .topBarWheelScroll(scrollBehavior, expandOnly = true),
                    containerColor = Color.Transparent,
                    contentWindowInsets = WindowInsets(0.dp),
                    snackbarHost = {},
                    topBar = {
                        ErrorDetailsTopBar(
                            header = header,
                            subtitle = subtitle,
                            showBack = showBack,
                            windowInsets = topAndHorizontalInsets,
                            scrollBehavior = scrollBehavior,
                            hideOnScroll = compactWindow,
                            isContentScrolling = { listState.isScrollInProgress },
                            onNavigateBack = navigateBack,
                        )
                    },
                    floatingActionButton = {
                        ErrorCopyFab(
                            isCopying = isCopying,
                            justCopied = justCopied,
                            expanded = fabExpanded,
                            insets = fabInsets,
                            onClick = triggerCopy,
                        )
                    },
                ) { innerPadding ->
                    ErrorDetailsBody(
                        title = title,
                        details = details,
                        listState = listState,
                        scrollBehavior = scrollBehavior,
                        innerPadding = innerPadding,
                        bottomInsets = bottomInsets,
                        horizontalInsets = horizontalInsets,
                    )
                }

                ErrorDetailsSnackbarOverlay(
                    snackbarHostState = snackbarHostState,
                    fabAnchors = fabAnchors,
                )
            }
        }
    }

    if (showScreenshotPrompt) {
        ErrorScreenshotDialog(
            onCopy = {
                showScreenshotPrompt = false
                triggerCopy()
            },
            onDismiss = { showScreenshotPrompt = false },
        )
    }
}

@Composable
private fun ErrorDetailsBody(
    title: String,
    details: String,
    listState: LazyListState,
    scrollBehavior: TopAppBarScrollBehavior,
    innerPadding: PaddingValues,
    bottomInsets: WindowInsets,
    horizontalInsets: WindowInsets,
) {
    val summaryColors = CardDefaults.cardColors(
        containerColor = colorScheme.errorContainer,
        contentColor = colorScheme.onErrorContainer,
    )
    val detailsColors = CardDefaults.cardColors(
        containerColor = LocalSurfaceColor.current,
        contentColor = colorScheme.onSurface,
    )
    val cardElevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    val cardModifier = Modifier.padding(horizontal = MaterialGroupDefaults.HorizontalPadding)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .feedScaffoldBodyPadding(
                innerPadding = innerPadding,
                bottomInsets = bottomInsets,
                extraTop = { 8.dp * scrollBehavior.hiddenFraction },
                extraBottom = MaterialGroupDefaults.HorizontalPadding,
            )
            .windowInsetsPadding(horizontalInsets),
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
        ) {
            materialGroup(
                lazyListState = listState,
                roundedCornerRadius = MaterialGroupDefaults.OuterRadius,
                gap = MaterialGroupDefaults.CardGap,
            ) {
                card(
                    key = "error-summary",
                    contentType = "error-summary",
                    colors = summaryColors,
                    elevation = cardElevation,
                    modifier = cardModifier,
                ) {
                    ErrorSummaryCardContent(title = title)
                }
            }
            item(key = "error-details-spacer", contentType = "spacer") {
                Spacer(Modifier.height(12.dp))
            }
            item(key = "error-details-header", contentType = "section-header") {
                EchoSectionHeader(title = "Details")
            }
            materialGroup(
                lazyListState = listState,
                roundedCornerRadius = MaterialGroupDefaults.OuterRadius,
                gap = MaterialGroupDefaults.CardGap,
            ) {
                card(
                    key = "error-details",
                    contentType = "error-details",
                    colors = detailsColors,
                    elevation = cardElevation,
                    modifier = cardModifier,
                ) {
                    ErrorDetailsTextCard(details = details)
                }
            }
            item(key = "copy-button-spacing", contentType = "spacer") {
                Spacer(Modifier.height(84.dp))
            }
        }

        LazyListFastScrollbar(
            listState = listState,
            resetKey = "echo-error-details",
            gutterWidth = MaterialGroupDefaults.HorizontalPadding,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .fillMaxHeight()
                .padding(vertical = 4.dp),
        )
    }
}

@Composable
private fun ErrorDetailsTextCard(details: String) {
    val horizontalScrollState = rememberScrollState()
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(horizontalScrollState),
    ) {
        SelectionContainer {
            Text(
                text = details,
                modifier = Modifier.padding(16.dp),
                style = typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun ErrorDetailsTopBar(
    header: String,
    subtitle: String?,
    showBack: Boolean,
    windowInsets: WindowInsets,
    scrollBehavior: TopAppBarScrollBehavior,
    hideOnScroll: Boolean,
    isContentScrolling: () -> Boolean,
    onNavigateBack: () -> Unit,
) {
    val scheme = colorScheme
    val shapeSeed = remember(header) { "echo-error-$header".hashCode() }
    val shapeColors = remember(scheme) {
        listOf(
            scheme.error,
            scheme.errorContainer,
            scheme.tertiary,
            scheme.secondary,
        )
    }
    ExtensionHeaderBackdropBox(
        seed = shapeSeed,
        colors = shapeColors,
        scrollBehavior = scrollBehavior,
    ) { textBounds ->
        ScaledTopAppBar(
            title = header,
            subtitle = subtitle?.takeIf { it.isNotBlank() } ?: "Diagnostic details",
            icon = {
                Icon(
                    painter = painterResource(Res.drawable.ic_error),
                    contentDescription = null,
                    tint = scheme.error,
                    modifier = Modifier.size(48.dp),
                )
            },
            collapsedIconSize = 24.dp,
            navigationIcon = {
                EchoTopBarBackButton(
                    visible = showBack,
                    iconRes = Res.drawable.ic_back,
                    contentDescription = "Back",
                    onClick = onNavigateBack,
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
private fun ErrorSummaryCardContent(title: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SelectionContainer {
            Text(
                text = title,
                style = typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() },
            )
        }
        Text(
            text = "Copy the error to get a shareable paste.rs link or full diagnostic text.",
            style = typography.bodySmall,
            color = colorScheme.onErrorContainer.copy(alpha = 0.8f),
        )
    }
}

@Composable
private fun ErrorCopyFab(
    isCopying: Boolean,
    justCopied: Boolean,
    expanded: Boolean,
    insets: WindowInsets,
    onClick: () -> Unit,
) {
    Box(modifier = Modifier.windowInsetsPadding(insets)) {
        SmallExtendedFloatingActionButton(
            onClick = onClick,
            expanded = expanded,
            modifier = Modifier.snackbarFabAnchor("error-details-copy-fab"),
            icon = {
                when {
                    isCopying -> LoadingIndicator(
                        modifier = Modifier.size(22.dp),
                        color = LocalContentColor.current,
                    )
                    justCopied -> Icon(
                        painterResource(Res.drawable.ic_check),
                        contentDescription = null,
                    )
                    else -> Icon(
                        painterResource(Res.drawable.ic_content_copy),
                        contentDescription = null,
                    )
                }
            },
            text = {
                Text(
                    text = when {
                        isCopying -> "Copying…"
                        justCopied -> "Copied"
                        else -> "Copy error"
                    },
                    maxLines = 1,
                    softWrap = false,
                )
            },
        )
    }
}

@Composable
private fun ErrorDetailsSnackbarOverlay(
    snackbarHostState: SnackbarHostState,
    fabAnchors: SnackbarFabAnchors,
) {
    val safePadding = WindowInsets.safeDrawing.asPaddingValues()
    val layoutDirection = LocalLayoutDirection.current
    FabAvoidingSnackbarOverlay(
        snackbarHostState = snackbarHostState,
        fabAnchors = fabAnchors,
        startPadding = { safePadding.calculateStartPadding(layoutDirection) },
        endPadding = { safePadding.calculateEndPadding(layoutDirection) },
        bottomPadding = { 0.dp },
    )
}

@Composable
private fun ErrorScreenshotDialog(
    onCopy: () -> Unit,
    onDismiss: () -> Unit,
) {
    BlockDesktopUnmountEffect()
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.mouseModalBackNavigation(),
        icon = {
            Icon(
                painterResource(Res.drawable.ic_content_copy),
                contentDescription = null,
            )
        },
        title = { Text("Copy error instead") },
        text = {
            Text(
                "Screenshots of the error page are blocked because they cut off details and are hard to read. Copy the error instead.",
            )
        },
        confirmButton = {
            Button(onClick = onCopy) {
                Text("Copy error")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Dismiss")
            }
        },
    )
}
