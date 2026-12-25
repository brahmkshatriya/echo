package dev.brahmkshatriya.echo.app.ui.player

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.scene.SceneInfo
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SinglePaneSceneStrategy
import androidx.navigation3.scene.rememberSceneState
import androidx.navigation3.ui.NavDisplay
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import androidx.navigationevent.NavigationEventTransitionState
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import dev.brahmkshatriya.echo.app.ui.components.transitionSpec
import dev.brahmkshatriya.echo.app.ui.components.navigationEnterScaleSpec
import dev.brahmkshatriya.echo.app.ui.components.navigationExitScaleSpec
import dev.brahmkshatriya.echo.app.ui.components.SCALE
import dev.brahmkshatriya.echo.app.ui.components.tweenIn
import dev.brahmkshatriya.echo.app.ui.components.tweenOut

private const val KINETIC_PAGE = "kineticPage"

private fun Scene<*>.isKineticPage() = entries.lastOrNull()?.metadata?.get(KINETIC_PAGE) == true

private fun AnimatedContentTransitionScope<Scene<PlayerPresentationMode>>.playerPageTransition(
    blendKineticShapes: Boolean,
): ContentTransform {
    if (!blendKineticShapes) return transitionSpec
    val enter = if (targetState.isKineticPage()) scaleIn(navigationEnterScaleSpec, SCALE)
    else transitionSpec.targetContentEnter
    val exit = if (initialState.isKineticPage()) scaleOut(navigationExitScaleSpec, SCALE)
    else transitionSpec.initialContentExit
    return enter togetherWith exit
}

/** A player-local stack; shared controls and artwork remain outside its scenes. */
@Composable
internal fun PlayerPageNavDisplay(
    presentation: PlayerPresentationState,
    isCurrentItem: Boolean,
    isBackEnabled: Boolean,
    blendKineticShapes: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable (PlayerPresentationMode, () -> Float) -> Unit,
) {
    val currentContent = rememberUpdatedState(content)
    val currentBlendKineticShapes = rememberUpdatedState(blendKineticShapes)
    val entries = rememberDecoratedNavEntries(
        backStack = presentation.backStack,
        entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator()),
        entryProvider = entryProvider {
            entry<PlayerPresentationMode>(
                metadata = { page -> mapOf(KINETIC_PAGE to (page == PlayerPresentationMode.Kinetic)) },
            ) { page ->
                // A scene-wide fade would isolate the shapes from the shader underneath.
                val opacity =
                    if (page == PlayerPresentationMode.Kinetic && currentBlendKineticShapes.value) {
                        LocalNavAnimatedContentScope.current.transition.animateFloat(
                            transitionSpec = { if (targetState == EnterExitState.Visible) tweenIn else tweenOut },
                            label = "Kinetic page opacity",
                        ) { if (it == EnterExitState.Visible) 1f else 0f }
                    } else null
                currentContent.value(page) { opacity?.value ?: 1f }
            }
        },
    )
    val sceneState = rememberSceneState(entries, listOf(SinglePaneSceneStrategy())) {
        presentation.handleBack()
    }
    val scene = sceneState.currentScene
    val navigationState = rememberNavigationEventState(
        SceneInfo(scene),
        sceneState.previousScenes.map { SceneInfo(it) },
    )
    val gestureActive by remember(navigationState) {
        derivedStateOf { navigationState.transitionState is NavigationEventTransitionState.InProgress }
    }
    SideEffect {
        if (isCurrentItem) presentation.pageBackGestureActive = gestureActive
    }
    DisposableEffect(presentation, isCurrentItem) {
        onDispose { if (isCurrentItem) presentation.pageBackGestureActive = false }
    }
    if (LocalNavigationEventDispatcherOwner.current != null) {
        NavigationBackHandler(
            state = navigationState,
            isBackEnabled = isCurrentItem && isBackEnabled && scene.previousEntries.isNotEmpty(),
            onBackCompleted = { presentation.handleBack() },
        )
    }
    NavDisplay(
        sceneState,
        navigationState,
        modifier,
        transitionSpec = { playerPageTransition(blendKineticShapes) },
        popTransitionSpec = { playerPageTransition(blendKineticShapes) },
        predictivePopTransitionSpec = { playerPageTransition(blendKineticShapes) },
    )
}

