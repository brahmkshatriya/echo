package dev.brahmkshatriya.echo.app.ui.main

import androidx.compose.runtime.Composable
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionComponent
import dev.brahmkshatriya.echo.app.playback.QueueMainTab
import dev.brahmkshatriya.echo.app.ui.LocalUiSessionStore
import dev.brahmkshatriya.echo.app.ui.appShellViewModel
import dev.brahmkshatriya.echo.models.Capability

@Composable
fun Library() {
    val extensionComponent = LocalExtensionComponent.current
    val uiSessionStore = LocalUiSessionStore.current
    val viewModel = appShellViewModel(key = "library") { LibraryViewModel(extensionComponent, uiSessionStore) }

    MainExtensionFeedScreen(
        viewModel = viewModel,
        requiredCapability = Capability.LibraryFeed,
        queueTab = QueueMainTab.Library,
        keyPrefix = "library",
        switchLabel = "LibraryExtensionSwitch",
        topBarTitle = "Library",
        noExtensionSubtitle = "Install or enable a music extension to browse your library.",
        unsupportedTitle = { name -> "$name has no library" },
        unsupportedSubtitle = "Switch extensions or use Home and Search.",
        queueFallbackTitle = { ext -> "${ext.name} Library" },
        emptyTitle = { ext -> "Your ${ext.name} library is empty" },
        emptySubtitle = "Likes, playlists, and saved items will appear here.",
    )
}
