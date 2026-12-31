package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import com.skydoves.landscapist.core.Landscapist
import com.skydoves.landscapist.image.LocalLandscapist
import dev.brahmkshatriya.echo.app.platform.images
import dev.brahmkshatriya.echo.app.ui.LocalPlaybackComponent
import kotlinx.coroutines.CancellationException

/**
 * Returns the ready [Landscapist] immediately without launching a coroutine once initialized,
 * falling back to async initialization only during cold startup.
 */
@Composable
internal fun rememberImageLoader(): Landscapist? {
    val provided = LocalLandscapist.current
    if (provided != null) return provided
    val images = LocalPlaybackComponent.current.images
    val ready by images.ready.collectAsState()
    if (ready != null) return ready
    return produceState<Landscapist?>(null, images) {
        try {
            value = images.await()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            println("IMAGE LOADER FAILED: $error")
        }
    }.value
}

/** Keep image readiness local: surrounding controls can compose before the loader is ready. */
@Composable
internal fun WithImageLoader(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val loader = rememberImageLoader()
    if (loader == null) {
        Box(modifier)
    } else if (LocalLandscapist.current === loader) {
        content()
    } else {
        CompositionLocalProvider(LocalLandscapist provides loader, content = content)
    }
}
