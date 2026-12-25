package dev.brahmkshatriya.echo.app.ui.main

import dev.brahmkshatriya.echo.app.extensions.ExtensionComponent
import dev.brahmkshatriya.echo.app.storage.FeedCacheScope
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.ExtensionEvent

internal class LibraryViewModel(
    extensionComponent: ExtensionComponent,
) : ExtensionFeedScreenViewModel(
    extensionComponent = extensionComponent,
    requiredCapability = Capability.LibraryFeed,
    invalidationScope = ExtensionEvent.FeedInvalidated.Scope.Library,
    cacheScope = FeedCacheScope.Library,
    cacheFeedId = "library",
    tabsLoader = { libraryTabs() },
    pageLoader = { tab, cursor -> libraryPage(tab = tab, cursor = cursor) },
)
