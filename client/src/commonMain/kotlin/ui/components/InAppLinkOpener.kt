package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalUriHandler
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import dev.brahmkshatriya.echo.app.extensions.ExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.ExtensionPlaybackBridge
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionPlaybackBridge
import dev.brahmkshatriya.echo.app.ui.Feed
import dev.brahmkshatriya.echo.app.ui.LocalAppActivityStatus
import dev.brahmkshatriya.echo.app.ui.LocalDesktopUnmountGuard
import dev.brahmkshatriya.echo.app.ui.Media
import dev.brahmkshatriya.echo.app.ui.withUnmountBlockedOrRun
import dev.brahmkshatriya.echo.app.ui.errors.AppErrorReporter
import dev.brahmkshatriya.echo.app.ui.errors.LocalAppErrorReporter
import dev.brahmkshatriya.echo.app.ui.errors.report
import dev.brahmkshatriya.echo.app.ui.isSameAppDestination
import dev.brahmkshatriya.echo.app.ui.main.MainRoute
import dev.brahmkshatriya.echo.models.DeepLinkTarget
import dev.brahmkshatriya.echo.models.Playability
import dev.brahmkshatriya.echo.models.Radio
import dev.brahmkshatriya.echo.models.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job

private class InAppLinkResolveJobHolder {
    var job: Job? = null
}

/**
 * Reports [error] through [errorReporter] when present, or invokes [onFallbackMessage] with a
 * readable message. Shared across feed actions, sheets, media pages, and link openers.
 */
internal fun reportErrorOrFallback(
    errorReporter: AppErrorReporter?,
    onFallbackMessage: (String) -> Unit,
    error: Throwable,
    fallbackMessage: String,
    header: String = "Extension Error",
    extensionId: String? = null,
    subtitle: String? = null,
    onRetry: (() -> Unit)? = null,
) {
    errorReporter?.report(
        error = error,
        fallbackMessage = fallbackMessage,
        header = header,
        extensionId = extensionId,
        subtitle = subtitle,
        onRetry = onRetry,
    ) ?: onFallbackMessage(error.message ?: fallbackMessage)
}

/**
 * Reports [error] through [errorReporter] when present, or falls back to displaying a snackbar
 * on [snackbarHostState].
 */
internal suspend fun reportErrorOrSnackbar(
    errorReporter: AppErrorReporter?,
    snackbarHostState: SnackbarHostState?,
    error: Throwable,
    fallbackMessage: String,
    header: String = "Extension Error",
    extensionId: String? = null,
    subtitle: String? = null,
    onRetry: (() -> Unit)? = null,
) {
    if (errorReporter != null) {
        errorReporter.report(
            error = error,
            fallbackMessage = fallbackMessage,
            header = header,
            extensionId = extensionId,
            subtitle = subtitle,
            onRetry = onRetry,
        )
    } else {
        snackbarHostState?.currentSnackbarData?.dismiss()
        snackbarHostState?.showSnackbar(error.message ?: fallbackMessage)
    }
}

/**
 * Shared router for a resolved [DeepLinkTarget] used by both app-level deep-link dispatch and
 * in-app clickable links.
 */
internal suspend fun routeResolvedDeepLinkTarget(
    extensionId: String,
    extensionName: String,
    target: DeepLinkTarget,
    preferDetailPage: Boolean,
    extensionComponent: ExtensionComponent,
    playbackBridge: ExtensionPlaybackBridge,
    backStack: NavBackStack<NavKey>?,
    sourceKey: NavKey?,
    snackbarHostState: SnackbarHostState?,
    errorReporter: AppErrorReporter?,
    onBeforeNavigate: (() -> Unit)? = null,
) {
    when (target) {
        is DeepLinkTarget.Media -> openResolvedMediaTarget(
            extensionId = extensionId,
            target = target,
            preferDetailPage = preferDetailPage,
            playbackBridge = playbackBridge,
            backStack = backStack,
            sourceKey = sourceKey,
            snackbarHostState = snackbarHostState,
            errorReporter = errorReporter,
            onBeforeNavigate = onBeforeNavigate,
        )
        is DeepLinkTarget.Feed -> {
            onBeforeNavigate?.invoke()
            backStack?.navigateFrom(
                sourceKey = sourceKey,
                target = Feed(
                    extensionId = extensionId,
                    ref = target.ref,
                    title = target.ref.title ?: extensionName,
                    subtitle = target.ref.subtitle,
                ),
                isSameDestination = ::isSameAppDestination,
            )
        }
        is DeepLinkTarget.Search -> {
            onBeforeNavigate?.invoke()
            extensionComponent.requestSearch(extensionId, target.query)
            backStack?.popToMain(MainRoute.Search)
        }
    }
}

/**
 * Returns a click handler for links rendered inside Echo UI (such as media or extension
 * descriptions). If an enabled, loaded extension declares support for opening the URL and
 * resolves it to an in-app target, Echo navigates to or plays that target directly; otherwise
 * it falls back to opening the link externally via [LocalUriHandler].
 */
@Composable
internal fun rememberInAppLinkOpener(
    preferredExtensionId: String? = null,
    onBeforeNavigate: (() -> Unit)? = null,
): (String) -> Unit {
    val extensionComponent = LocalExtensionComponent.current
    val playbackBridge = LocalExtensionPlaybackBridge.current
    val backStack = LocalMainBackStack.current
    val currentNavKey = LocalCurrentNavKey.current
    val snackbarHostState = LocalSnackbarHostState.current
    val errorReporter = LocalAppErrorReporter.current
    val activityStatus = LocalAppActivityStatus.current
    val unmountGuard = LocalDesktopUnmountGuard.current
    val uriHandler = LocalUriHandler.current
    val currentBeforeNavigate by rememberUpdatedState(onBeforeNavigate)

    val resolveJobHolder = remember { InAppLinkResolveJobHolder() }
    DisposableEffect(resolveJobHolder) {
        onDispose {
            resolveJobHolder.job?.cancel()
            resolveJobHolder.job = null
        }
    }

    val openExternal: (String) -> Unit = remember(uriHandler, extensionComponent, snackbarHostState) {
        { url ->
            runCatching { uriHandler.openUri(url) }
                .onFailure {
                    extensionComponent.launchOnUiScope {
                        snackbarHostState?.currentSnackbarData?.dismiss()
                        snackbarHostState?.showSnackbar("Unable to open link")
                    }
                }
        }
    }

    return remember(
        extensionComponent,
        playbackBridge,
        backStack,
        currentNavKey,
        snackbarHostState,
        errorReporter,
        activityStatus,
        unmountGuard,
        preferredExtensionId,
        openExternal,
        resolveJobHolder,
    ) {
        onClick@{ rawUrl ->
            val url = normalizeClickableUrl(rawUrl) ?: return@onClick
            if (!extensionComponent.hasInAppLinkCandidate(url)) {
                openExternal(url)
                return@onClick
            }
            resolveJobHolder.job?.cancel()
            resolveJobHolder.job = extensionComponent.launchOnUiScope {
                val result = if (activityStatus != null) {
                    activityStatus.runActivity("Opening link…") {
                        resolveInAppCandidate(extensionComponent, url, preferredExtensionId)
                    }
                } else {
                    unmountGuard.withUnmountBlockedOrRun {
                        resolveInAppCandidate(extensionComponent, url, preferredExtensionId)
                    }
                }
                val resolved = result.getOrElse { err ->
                    reportErrorOrSnackbar(
                        errorReporter = errorReporter,
                        snackbarHostState = snackbarHostState,
                        error = err,
                        fallbackMessage = "Could not open link",
                        header = "Link Error",
                        extensionId = preferredExtensionId,
                    )
                    return@launchOnUiScope
                }
                if (resolved == null) {
                    openExternal(url)
                    return@launchOnUiScope
                }
                dispatchOrNavigateResolvedLink(
                    resolved = resolved,
                    preferredExtensionId = preferredExtensionId,
                    extensionComponent = extensionComponent,
                    playbackBridge = playbackBridge,
                    backStack = backStack,
                    currentNavKey = currentNavKey,
                    snackbarHostState = snackbarHostState,
                    errorReporter = errorReporter,
                    onBeforeNavigate = currentBeforeNavigate,
                )
            }
        }
    }
}

private suspend fun resolveInAppCandidate(
    extensionComponent: ExtensionComponent,
    url: String,
    preferredExtensionId: String?,
): Result<ExtensionComponent.ResolvedDeepLink?> = try {
    Result.success(
        extensionComponent.tryResolveInAppLink(
            rawUrl = url,
            preferredExtensionId = preferredExtensionId,
        ),
    )
} catch (e: CancellationException) {
    throw e
} catch (err: Throwable) {
    Result.failure(err)
}

private suspend fun dispatchOrNavigateResolvedLink(
    resolved: ExtensionComponent.ResolvedDeepLink,
    preferredExtensionId: String?,
    extensionComponent: ExtensionComponent,
    playbackBridge: ExtensionPlaybackBridge,
    backStack: NavBackStack<NavKey>?,
    currentNavKey: NavKey?,
    snackbarHostState: SnackbarHostState?,
    errorReporter: AppErrorReporter?,
    onBeforeNavigate: (() -> Unit)?,
) {
    val staysOnCurrentExtension =
        resolved.extensionId == preferredExtensionId ||
            (preferredExtensionId == null && resolved.extensionId == extensionComponent.selectedContentExtensionId)
    val target = resolved.target
    if (!staysOnCurrentExtension || target is DeepLinkTarget.Search) {
        if (targetOpensPage(target, resolved.preferDetailPage)) {
            onBeforeNavigate?.invoke()
        }
        extensionComponent.dispatchResolvedDeepLink(resolved)
        return
    }
    routeResolvedDeepLinkTarget(
        extensionId = resolved.extensionId,
        extensionName = resolved.extensionName,
        target = target,
        preferDetailPage = resolved.preferDetailPage,
        extensionComponent = extensionComponent,
        playbackBridge = playbackBridge,
        backStack = backStack,
        sourceKey = currentNavKey,
        snackbarHostState = snackbarHostState,
        errorReporter = errorReporter,
        onBeforeNavigate = onBeforeNavigate,
    )
}

private suspend fun openResolvedMediaTarget(
    extensionId: String,
    target: DeepLinkTarget.Media,
    preferDetailPage: Boolean,
    playbackBridge: ExtensionPlaybackBridge,
    backStack: NavBackStack<NavKey>?,
    sourceKey: NavKey?,
    snackbarHostState: SnackbarHostState?,
    errorReporter: AppErrorReporter?,
    onBeforeNavigate: (() -> Unit)?,
) {
    val item = target.item
    val playableDirectly = !preferDetailPage && (
        item is Radio ||
            (item is Track && item.playability == Playability.Playable)
        )
    if (playableDirectly) {
        playbackBridge.playMediaItem(extensionId, item)
            .onFailure { err ->
                reportErrorOrSnackbar(
                    errorReporter = errorReporter,
                    snackbarHostState = snackbarHostState,
                    error = err,
                    fallbackMessage = "Could not open ${item.title}",
                    header = "Extension Error",
                    extensionId = extensionId,
                    subtitle = item.title,
                )
            }
        return
    }
    onBeforeNavigate?.invoke()
    backStack?.navigateFrom(
        sourceKey = sourceKey,
        target = Media(extensionId, item, loaded = false),
        isSameDestination = ::isSameAppDestination,
    )
}

private fun targetOpensPage(target: DeepLinkTarget, preferDetailPage: Boolean): Boolean = when (target) {
    is DeepLinkTarget.Media -> {
        val item = target.item
        preferDetailPage || (item !is Radio && (item !is Track || item.playability != Playability.Playable))
    }
    is DeepLinkTarget.Feed, is DeepLinkTarget.Search -> true
}

private fun normalizeClickableUrl(rawUrl: String): String? {
    val trimmed = rawUrl.trim()
    if (trimmed.isEmpty()) return null
    if (trimmed.contains("://") || trimmed.startsWith("mailto:", ignoreCase = true)) {
        return trimmed
    }
    return "https://$trimmed"
}
