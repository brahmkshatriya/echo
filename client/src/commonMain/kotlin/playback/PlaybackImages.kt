package dev.brahmkshatriya.echo.app.playback

import com.skydoves.landscapist.core.Landscapist
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Image consumers await this resource; creating a playback session never waits for disk/network setup. */
class PlaybackImages private constructor(initial: Landscapist?, create: suspend () -> Landscapist) :
    AutoCloseable {
    constructor(loader: Landscapist) : this(loader, { loader })
    constructor(create: suspend () -> Landscapist) : this(null, create)

    private val job = SupervisorJob()
    private val scope = CoroutineScope(job + Dispatchers.Default)
    private val loaded = MutableStateFlow(initial)
    val ready = loaded.asStateFlow()
    private val loader = scope.async(start = CoroutineStart.LAZY) {
        create().also { loaded.value = it }
    }

    init {
        // Completion waits for initialization to finish, including when close races with creation.
        job.invokeOnCompletion {
            loaded.value?.let { closeAll(it::cancelAll, it::clearMemoryCache) }
        }
    }

    suspend fun await(): Landscapist = loader.await()

    override fun close() = scope.cancel()
}
