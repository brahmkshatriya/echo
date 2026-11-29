package dev.brahmkshatriya.echo.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.shapes
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.savedstate.serialization.SavedStateConfiguration
import dev.brahmkshatriya.echo.app.platform.getPlatform
import dev.brahmkshatriya.echo.app.playback.PlaybackComponent
import dev.brahmkshatriya.echo.app.playback.PlaybackError
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.ui.components.BetterNavDisplay
import dev.brahmkshatriya.echo.app.ui.components.LocalMainBackStack
import dev.brahmkshatriya.echo.app.ui.components.expandingButton
import dev.brahmkshatriya.echo.app.ui.components.rememberBetterSheet
import dev.brahmkshatriya.echo.app.ui.errors.ErrorDetailsPage
import dev.brahmkshatriya.echo.app.ui.main.MainRoute
import dev.brahmkshatriya.echo.app.ui.main.MainSideNavigation
import dev.brahmkshatriya.echo.app.ui.main.rememberMainNavigationHiddenProgress
import dev.brahmkshatriya.echo.app.ui.main.useBottomNavigationBar
import dev.brahmkshatriya.echo.app.ui.player.LocalInitialPlayerSheetValue
import dev.brahmkshatriya.echo.app.ui.player.MiniPlayerBottomGap
import dev.brahmkshatriya.echo.app.ui.player.MiniPlayerHeight
import dev.brahmkshatriya.echo.app.ui.player.PlayerBottomSheet
import dev.brahmkshatriya.echo.app.ui.player.applyPlayerTranslation
import dev.brahmkshatriya.echo.app.ui.theme.EchoTheme
import dev.brahmkshatriya.echo.app.ui.theme.LocalSurfaceColor
import echo.client.generated.resources.Res
import echo.client.generated.resources.compose_multiplatform
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic
import org.jetbrains.compose.resources.painterResource


@Serializable
sealed interface AppNavKey : NavKey
@Serializable
data class Main(val route: MainRoute) : AppNavKey
@Serializable
data class Media(val id: String) : AppNavKey
@Serializable
private data object AppShell : AppNavKey
@Serializable
private data class PlaybackErrorDetails(val title: String, val details: String) : AppNavKey

@OptIn(ExperimentalSerializationApi::class)
private val module = SerializersModule {
    polymorphic(NavKey::class) { subclassesOfSealed<AppNavKey>() }
}
private val config = SavedStateConfiguration { serializersModule = module }

val LocalPlaybackComponent = staticCompositionLocalOf<PlaybackComponent> {
    error("The app entry point must provide a playback component")
}

@Composable
fun App() {
    val playback = LocalPlaybackComponent.current
    EchoTheme {
        val pages = rememberNavBackStack(config, AppShell)
        BetterNavDisplay(pages, rememberUpdatedState(true), Modifier.fillMaxSize()) {
            entry<AppShell> {
                CompositionLocalProvider(LocalMainBackStack provides null) {
                    AppContent(playback.session) { error ->
                        pages.add(PlaybackErrorDetails(error.title, error.details))
                    }
                }
            }
            entry<PlaybackErrorDetails> { error ->
                ErrorDetailsPage(error.title, error.details, onBack = { pages.removeLastOrNull() })
            }
        }
    }
}

@Composable
private fun AppContent(session: PlayerSession, onViewError: (PlaybackError) -> Unit) {
    val initialSheetValue = LocalInitialPlayerSheetValue.current
    val betterSheet = rememberBetterSheet(MiniPlayerHeight, initialSheetValue)
    val backStack = rememberNavBackStack(config, Main(MainRoute.Home))
    val isNavigationVisible = backStack.size == 1
    val showNavigationBar = useBottomNavigationBar()
    val navigationHiddenProgress = rememberMainNavigationHiddenProgress(
        isNavigationVisible, backStack.size == 2, !betterSheet.isExpandedState.value,
    )
    val navigationVisibility = 1f - navigationHiddenProgress.value
    val railWidth by animateDpAsState(if (showNavigationBar) 0.dp else 72.dp, tween())
    val barHeight by animateDpAsState(if (showNavigationBar) 64.dp else 0.dp, tween())
    val animatedStartPadding = railWidth * navigationVisibility
    val animatedBottomPadding = barHeight * navigationVisibility
    val density = LocalDensity.current
    val bottomContentPadding = remember(betterSheet, animatedBottomPadding, density) {
        val miniPlayerPadding = betterSheet.peekHeight + MiniPlayerBottomGap
        derivedStateOf(structuralEqualityPolicy()) {
            val visibleFraction = (1f + betterSheet.progressState.value).coerceIn(0f, 1f)
            val sheetPadding = miniPlayerPadding * visibleFraction
            with(density) {
                (animatedBottomPadding + sheetPadding).coerceAtLeast(0.dp).roundToPx().toDp()
            }
        }
    }
    val contentPadding = remember(animatedStartPadding, bottomContentPadding) {
        object : PaddingValues by PaddingValues(start = animatedStartPadding.coerceAtLeast(0.dp)) {
            override fun calculateBottomPadding() = bottomContentPadding.value
        }
    }

    PlayerBottomSheet(
        session, betterSheet, animatedStartPadding, animatedBottomPadding,
        onViewError = onViewError,
    ) {
        val modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding)
        val navBackEnabled = remember(betterSheet) {
            derivedStateOf { !betterSheet.isExpandedState.value }
        }
        BetterNavDisplay(backStack, navBackEnabled, modifier) {
            entry<Main> { it.route.content() }
            entry<Media> { Test(it.toString(), session::ensureQueue) }
        }
    }

    MainSideNavigation(
        hiddenProgress = navigationHiddenProgress,
        showNavigationBar = showNavigationBar,
        sheetProgress = betterSheet.progressState,
        selected = (backStack.last() as? Main)?.route,
        portraitExtensionModifier = Modifier.applyPlayerTranslation(betterSheet)
            .padding(contentPadding),
    ) {
        if (isNavigationVisible) backStack[0] = Main(it)
    }
}

@Composable
fun ExpandingButton(
    onClick: () -> Unit,
    content: @Composable RowScope.() -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    Button(
        onClick = onClick,
        interactionSource = interactionSource,
        shapes = ButtonDefaults.shapes(),
        modifier = Modifier.expandingButton(interactionSource),
        content = content
    )
}

@Composable
fun Test(string: String, onEnsureQueue: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize()
            .safeDrawingPadding()
            .padding(8.dp)
            .background(
                LocalSurfaceColor.current,
                shapes.large,
            )
            .scrollable(rememberScrollableState { it }, Orientation.Vertical)
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        var showContent by rememberSaveable { mutableStateOf(false) }
        val backStack = LocalMainBackStack.current
        ExpandingButton(onClick = {
            backStack?.let {
                if (it.size == 1) return@let
                it.removeLastOrNull()
            }
            onEnsureQueue()
        }) {
            Text("Back")
        }
        ExpandingButton(onClick = {
            backStack?.add(Media(backStack.size.toString()))
            onEnsureQueue()
        }) {
            Text("Next")
        }
        ExpandingButton(onClick = {
            showContent = !showContent
            onEnsureQueue()
        }) {
            Text(string)
        }
        AnimatedVisibility(
            showContent,
            enter = fadeIn() + expandVertically(motionScheme.defaultSpatialSpec()),
            exit = fadeOut() + shrinkVertically(motionScheme.defaultSpatialSpec())
        ) {
            val greeting = remember { "Hello from ${getPlatform().name}" }
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Image(painterResource(Res.drawable.compose_multiplatform), null)
                Text("Compose: $greeting")
            }
        }
    }
}
