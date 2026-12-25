package dev.brahmkshatriya.echo

import kotlinx.coroutines.CancellationException

/**
 * Executes [block] and returns its [Result], always rethrowing [CancellationException] so
 * structured coroutine cancellation is never swallowed.
 */
public inline fun <T> runCatchingNonCancellation(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
    }
