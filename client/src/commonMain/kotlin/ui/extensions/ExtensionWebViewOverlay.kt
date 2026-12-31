package dev.brahmkshatriya.echo.app.ui.extensions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import dev.brahmkshatriya.echo.app.extensions.ActiveWebViewRequest
import dev.brahmkshatriya.echo.app.extensions.createExtensionWebViewController
import dev.brahmkshatriya.echo.app.extensions.observeWebViewTask
import dev.brahmkshatriya.echo.app.ui.theme.LocalSurfaceColor
import dev.brahmkshatriya.echo.models.WebViewResult
import dev.brahmkshatriya.webview.WebView
import dev.brahmkshatriya.webview.WebViewController
import dev.brahmkshatriya.webview.WebViewProfile
import dev.brahmkshatriya.webview.clearWebViewData
import dev.brahmkshatriya.webview.collectState
import dev.brahmkshatriya.webview.platformWebViewBackends
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_back
import echo.client.generated.resources.ic_close
import echo.client.generated.resources.ic_refresh
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.time.Duration.Companion.milliseconds
import org.jetbrains.compose.resources.painterResource

@OptIn(ExperimentalAtomicApi::class)
@Composable
internal fun rememberExtensionWebViewController(
    request: ActiveWebViewRequest,
    preferredBackendId: String?,
    onComplete: (WebViewResult) -> Unit,
    onFail: (Throwable) -> Unit,
): WebViewController? {
    val latestOnComplete by rememberUpdatedState(onComplete)
    val latestOnFail by rememberUpdatedState(onFail)
    val controllerResult = remember(request.id, preferredBackendId) {
        runCatching {
            createExtensionWebViewController(
                task = request.task,
                extensionId = request.extensionId,
                preferredBackendId = preferredBackendId,
                providers = platformWebViewBackends(),
                initialUrlOverride = null,
            )
        }
    }

    val creationError = controllerResult.exceptionOrNull()
    if (creationError != null) {
        LaunchedEffect(request.id, creationError) {
            latestOnFail(creationError)
        }
        return null
    }

    val controller = controllerResult.getOrThrow()
    val isEphemeralSession = controller.profile == WebViewProfile.Ephemeral
    val cleanupOwnerClaimed = remember(controller) { AtomicBoolean(false) }
    val controllerClosed = remember(controller) { AtomicBoolean(false) }
    val closeControllerOnce = remember(controller) {
        {
            if (controllerClosed.compareAndSet(expectedValue = false, newValue = true)) {
                try {
                    controller.close()
                } catch (_: Throwable) {
                }
            }
        }
    }

    DisposableEffect(controller) {
        onDispose {
            if (cleanupOwnerClaimed.compareAndSet(expectedValue = false, newValue = true)) {
                closeControllerOnce()
            }
        }
    }

    LaunchedEffect(request.id, controller) {
        if (!cleanupOwnerClaimed.compareAndSet(expectedValue = false, newValue = true)) return@LaunchedEffect
        runExtensionWebViewSession(
            controller = controller,
            request = request,
            isEphemeralSession = isEphemeralSession,
            onComplete = { latestOnComplete(it) },
            onFail = { latestOnFail(it) },
            onClose = closeControllerOnce,
        )
    }

    return controller
}

private suspend fun runExtensionWebViewSession(
    controller: WebViewController,
    request: ActiveWebViewRequest,
    isEphemeralSession: Boolean,
    onComplete: (WebViewResult) -> Unit,
    onFail: (Throwable) -> Unit,
    onClose: () -> Unit,
) {
    var ephemeralCleared = false
    try {
        if (isEphemeralSession) {
            clearEphemeralProfileData()
        }
        val result = loadAndObserveWebViewTask(
            controller = controller,
            request = request,
        )
        if (isEphemeralSession) {
            clearEphemeralSessionData(controller)
            ephemeralCleared = true
        }
        onComplete(result)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        if (isEphemeralSession && !ephemeralCleared) {
            withContext(NonCancellable) {
                clearEphemeralSessionData(controller)
                ephemeralCleared = true
            }
        }
        onFail(e)
    } finally {
        withContext(NonCancellable) {
            if (isEphemeralSession && !ephemeralCleared) {
                clearEphemeralSessionData(controller)
            }
            onClose()
        }
    }
}

@Composable
internal fun ExtensionWebViewOverlay(
    request: ActiveWebViewRequest,
    extensionName: String,
    preferredBackendId: String?,
    onComplete: (WebViewResult) -> Unit,
    onCancel: () -> Unit,
    onFail: (Throwable) -> Unit,
) {
    val controller = rememberExtensionWebViewController(
        request = request,
        preferredBackendId = preferredBackendId,
        onComplete = onComplete,
        onFail = onFail,
    ) ?: return

    val webState by controller.collectState()

    if (LocalNavigationEventDispatcherOwner.current != null) {
        val navState = rememberNavigationEventState(NavigationEventInfo.None)
        NavigationBackHandler(
            state = navState,
            isBackEnabled = webState.canGoBack,
            onBackCompleted = { controller.goBack() },
        )
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = colorScheme.surfaceContainer,
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets.safeDrawing.union(WindowInsets.ime),
            topBar = {
                ExtensionWebViewTopBar(
                    title = webState.title?.takeIf(String::isNotBlank) ?: extensionName,
                    url = webState.url?.takeIf(String::isNotBlank) ?: request.task.url,
                    canGoBack = webState.canGoBack,
                    onClose = onCancel,
                    onBack = { controller.goBack() },
                    onReload = { controller.reload() },
                )
            },
        ) { innerPadding ->
            ExtensionWebViewSurface(
                controller = controller,
                isLoading = webState.isLoading,
                progress = webState.progress,
                errorMessage = webState.error?.takeIf(String::isNotBlank),
                innerPadding = innerPadding,
            )
        }
    }
}

@Composable
private fun ExtensionWebViewTopBar(
    title: String,
    url: String,
    canGoBack: Boolean,
    onClose: () -> Unit,
    onBack: () -> Unit,
    onReload: () -> Unit,
) {
    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = Color.Transparent,
            scrolledContainerColor = Color.Transparent,
        ),
        navigationIcon = {
            IconButton(
                onClick = onClose,
                shapes = IconButtonDefaults.shapes(),
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_close),
                    contentDescription = "Close",
                )
            }
        },
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = title,
                    style = typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = url,
                    style = typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        actions = {
            IconButton(
                onClick = onBack,
                enabled = canGoBack,
                shapes = IconButtonDefaults.shapes(),
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_back),
                    contentDescription = "Back",
                )
            }
            IconButton(
                onClick = onReload,
                shapes = IconButtonDefaults.shapes(),
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_refresh),
                    contentDescription = "Reload",
                )
            }
        },
    )
}

@Composable
private fun ExtensionWebViewSurface(
    controller: WebViewController,
    isLoading: Boolean,
    progress: Float,
    errorMessage: String?,
    innerPadding: PaddingValues,
) {
    val cardShape = RoundedCornerShape(DetailGroupCornerRadius)
    val cardColor = LocalSurfaceColor.current.takeIf { it != Color.Unspecified } ?: colorScheme.surface
    Surface(
        modifier = Modifier
            .fillMaxSize()
            .padding(innerPadding)
            .padding(
                start = 8.dp,
                end = 8.dp,
                bottom = 8.dp,
            )
            .clip(cardShape),
        shape = cardShape,
        color = cardColor,
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (isLoading) {
                LinearProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (errorMessage != null) {
                ExtensionWebViewErrorBanner(
                    errorMessage = errorMessage,
                    onRetry = { controller.reload() },
                )
            }
            WebView(
                controller = controller,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            )
        }
    }
}

@Composable
private fun ExtensionWebViewErrorBanner(
    errorMessage: String,
    onRetry: () -> Unit,
) {
    Surface(
        color = colorScheme.errorContainer,
        contentColor = colorScheme.onErrorContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = errorMessage,
                style = typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = onRetry,
                colors = ButtonDefaults.textButtonColors(
                    contentColor = colorScheme.onErrorContainer,
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            ) {
                Text("Retry")
            }
        }
    }
}

private suspend fun loadAndObserveWebViewTask(
    controller: WebViewController,
    request: ActiveWebViewRequest,
): WebViewResult = coroutineScope {
    val resultDeferred = async(start = CoroutineStart.UNDISPATCHED) {
        observeWebViewTask(
            controller = controller,
            task = request.task,
            isCookieUrlAllowed = request.isCookieUrlAllowed,
        )
    }
    yield()
    controller.loadUrl(request.task.url, request.task.headers)
    resultDeferred.await()
}

private suspend fun clearEphemeralProfileData() {
    try {
        clearWebViewData(WebViewProfile.Ephemeral)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
    }
}

private suspend fun clearEphemeralSessionData(
    controller: WebViewController,
) {
    withTimeoutOrNull(1500.milliseconds) {
        val clearedViaController = try {
            controller.clearData()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            false
        }
        if (!clearedViaController) {
            clearEphemeralProfileData()
        }
    }
}
