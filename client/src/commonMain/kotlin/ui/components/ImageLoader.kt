package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import com.skydoves.landscapist.image.LocalLandscapist
import dev.brahmkshatriya.echo.app.ui.LocalPlaybackComponent
import kotlinx.coroutines.CancellationException

/** Keep image readiness local: surrounding controls can compose before the loader is ready. */
@Composable
internal fun WithImageLoader(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val images = LocalPlaybackComponent.current.images
    val loader by produceState(images.ready.value, images) {
        try {
            value = images.await()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            println("IMAGE LOADER FAILED: $error")
        }
    }
    if (loader == null) Box(modifier)
    else CompositionLocalProvider(LocalLandscapist provides loader, content = content)
}
