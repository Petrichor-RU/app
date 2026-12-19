package nl.petrichor.app

import kotlinx.coroutines.CancellationException

/**
 * [runCatching] for suspending code: runs [block] and returns its result, but hands any
 * failure to [onFailure] instead — except [CancellationException], which is rethrown so the
 * surrounding coroutine still cancels. Plain [runCatching] captures cancellation too, which
 * silently breaks structured concurrency in suspend functions.
 */
@Suppress("TooGenericExceptionCaught") // the point of the helper: any failure but cancellation goes to onFailure
internal suspend fun <T> suspendRunCatching(
    block: suspend () -> T,
    onFailure: (Throwable) -> T,
): T =
    try {
        block()
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (failure: Throwable) {
        onFailure(failure)
    }
