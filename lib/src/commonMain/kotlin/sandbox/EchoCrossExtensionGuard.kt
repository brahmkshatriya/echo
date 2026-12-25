package dev.brahmkshatriya.echo.sandbox

import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.asException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

public const val MAX_CROSS_EXTENSION_DEPTH: Int = 4

/**
 * Coroutine context element tracking the active cross-extension call chain for cycle and depth
 * enforcement across both host and test runtimes.
 */
public data class CrossExtensionCallStack(
    public val stack: List<String>,
) : CoroutineContext.Element {
    override val key: CoroutineContext.Key<CrossExtensionCallStack>
        get() = Key

    public companion object Key : CoroutineContext.Key<CrossExtensionCallStack>
}

/**
 * Shared cycle and max-depth validator for cross-extension invocations and raw stream opens.
 */
public object EchoCrossExtensionGuard {
    public fun validateNextHop(
        currentStack: List<String>,
        callerId: String,
        targetId: String,
        maxDepth: Int = MAX_CROSS_EXTENSION_DEPTH,
    ): List<String> {
        val base = currentStack.ifEmpty { listOf(callerId) }
        if (targetId in base) {
            throw EchoError.Custom(
                code = "cross-extension-cycle",
                message = "Circular cross-extension call rejected: ${(base + targetId).joinToString(" -> ")}",
            ).asException()
        }
        val next = base + targetId
        if (next.size > maxDepth) {
            throw EchoError.Custom(
                code = "cross-extension-depth",
                message = "Cross-extension call depth exceeded max $maxDepth: ${next.joinToString(" -> ")}",
            ).asException()
        }
        return next
    }

    public suspend inline fun <T> withCrossExtensionHop(
        callerId: String,
        targetId: String,
        maxDepth: Int = MAX_CROSS_EXTENSION_DEPTH,
        crossinline block: suspend () -> T,
    ): T {
        val currentStack = currentCoroutineContext()[CrossExtensionCallStack]?.stack.orEmpty()
        val nextStack = validateNextHop(currentStack, callerId, targetId, maxDepth)
        return withContext(CrossExtensionCallStack(nextStack)) { block() }
    }
}
