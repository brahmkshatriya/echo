package dev.brahmkshatriya.echo.app.ui.player

import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import dev.brahmkshatriya.echo.app.extensions.ExtensionComponent
import dev.brahmkshatriya.echo.app.playback.QueueMainTab
import dev.brahmkshatriya.echo.app.playback.QueueSource
import dev.brahmkshatriya.echo.app.ui.Feed
import dev.brahmkshatriya.echo.app.ui.Media
import dev.brahmkshatriya.echo.app.ui.components.navigateFrom
import dev.brahmkshatriya.echo.app.ui.components.popToMain
import dev.brahmkshatriya.echo.app.ui.isSameAppDestination
import dev.brahmkshatriya.echo.app.ui.main.MainRoute

internal fun canNavigateToQueueSource(source: QueueSource?): Boolean = when (source) {
    is QueueSource.Media -> source.extensionId.isNotBlank()
    is QueueSource.Feed -> source.extensionId.isNotBlank()
    is QueueSource.Search -> source.extensionId.isNotBlank()
    is QueueSource.MainTab -> source.extensionId.isNotBlank()
    is QueueSource.SingleTrack -> !source.extensionId.isNullOrBlank() && source.track.album != null
    is QueueSource.ManualQueue, null -> false
}

internal fun navigateToQueueSource(
    source: QueueSource?,
    backStack: NavBackStack<NavKey>?,
    extensionComponent: ExtensionComponent,
    onBeforeNavigate: (() -> Unit)? = null,
): Boolean {
    if (source == null || backStack == null || !canNavigateToQueueSource(source)) return false
    when (source) {
        is QueueSource.Media -> {
            onBeforeNavigate?.invoke()
            backStack.navigateFrom(
                sourceKey = backStack.lastOrNull(),
                target = Media(extensionId = source.extensionId, item = source.item, loaded = false),
                isSameDestination = ::isSameAppDestination,
            )
        }
        is QueueSource.Feed -> {
            onBeforeNavigate?.invoke()
            backStack.navigateFrom(
                sourceKey = backStack.lastOrNull(),
                target = Feed(
                    extensionId = source.extensionId,
                    ref = source.ref,
                    title = source.title,
                    subtitle = source.subtitle,
                    accentImage = source.accentImage,
                    accentHexColor = source.accentHexColor,
                    accentSeedKey = source.accentSeedKey,
                ),
                isSameDestination = ::isSameAppDestination,
            )
        }
        is QueueSource.Search -> {
            onBeforeNavigate?.invoke()
            backStack.popToMain(MainRoute.Search)
            if (source.query.isNotBlank()) {
                extensionComponent.requestSearch(source.extensionId, source.query)
            }
            if (extensionComponent.selectedContentExtensionId != source.extensionId) {
                extensionComponent.launchOnUiScope {
                    extensionComponent.selectContentExtension(source.extensionId)
                }
            }
        }
        is QueueSource.MainTab -> {
            onBeforeNavigate?.invoke()
            val route = when (source.tab) {
                QueueMainTab.Home -> MainRoute.Home
                QueueMainTab.Search -> MainRoute.Search
                QueueMainTab.Library -> MainRoute.Library
            }
            backStack.popToMain(route)
            if (extensionComponent.selectedContentExtensionId != source.extensionId) {
                extensionComponent.launchOnUiScope {
                    extensionComponent.selectContentExtension(source.extensionId)
                }
            }
        }
        is QueueSource.SingleTrack -> {
            val extId = source.extensionId ?: return false
            val album = source.track.album ?: return false
            onBeforeNavigate?.invoke()
            backStack.navigateFrom(
                sourceKey = backStack.lastOrNull(),
                target = Media(extensionId = extId, item = album, loaded = false),
                isSameDestination = ::isSameAppDestination,
            )
        }
        is QueueSource.ManualQueue -> return false
    }
    return true
}
