package dev.brahmkshatriya.echo.app.ui.main

import dev.brahmkshatriya.echo.app.extensions.ExtensionComponent
import dev.brahmkshatriya.echo.app.storage.FeedCacheScope
import dev.brahmkshatriya.echo.app.ui.UiSessionStore
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.ExtensionEvent

internal class LibraryViewModel(
    extensionComponent: ExtensionComponent,
    uiSessionStore: UiSessionStore? = null,
) : ExtensionFeedScreenViewModel(
    extensionComponent = extensionComponent,
    uiSessionStore = uiSessionStore,
    requiredCapability = Capability.LibraryFeed,
    invalidationScopes = setOf(
        ExtensionEvent.FeedInvalidated.Scope.Library,
        ExtensionEvent.FeedInvalidated.Scope.MediaItem,
    ),
    cacheScope = FeedCacheScope.Library,
    cacheFeedId = "library",
    tabsLoader = { libraryTabs() },
    pageLoader = { tab, cursor -> libraryPage(tab = tab, cursor = cursor) },
)
