package com.yarmiplaytv.media

import kotlinx.coroutines.CancellationException

/** What a library screen should say when a server's libraries fail to load. */
data class LibraryLoadFailure(val message: String, val needsSignIn: Boolean)

/**
 * The message for a real load failure.
 * A cancelled load is not a failure: leaving the composition, or a newer load replacing this one,
 * throws [CancellationException] ("The coroutine scope left the composition") and must not be shown.
 */
fun libraryLoadFailure(error: Throwable): LibraryLoadFailure {
    if (error is CancellationException) throw error
    val code = (error as? MediaSourceException)?.httpCode
    val needsSignIn = code == 401 || code == 403
    val message = if (needsSignIn) {
        "Session expired. Sign in again."
    } else {
        "Couldn't load libraries: ${error.message ?: "Couldn't load libraries"}"
    }
    return LibraryLoadFailure(message, needsSignIn)
}

/**
 * Like [runCatching], except cancellation keeps propagating.
 * [runCatching] would turn "the coroutine scope left the composition" into a failed result the screen then shows.
 */
inline fun <T> catchingLoad(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (error: Throwable) {
    Result.failure(error)
}

/**
 * One generation of a load. [open] starts a generation; an older ticket is no longer [isCurrent],
 * so that load must not write over whatever the newer one already put on screen.
 */
class LoadEpoch {
    private var generation = 0

    fun open(): Int = ++generation

    fun isCurrent(ticket: Int): Boolean = ticket == generation
}

/** What a load put on screen. [error] is set only for a failure that is not cancellation. */
data class ShownLoad<T>(val value: T, val error: String? = null, val needsSignIn: Boolean = false)

/**
 * The screen state for [result], or null when [ticket] is stale and the caller must leave the screen alone.
 * Cancellation is rethrown so it is never stored as [ShownLoad.error].
 */
fun <T> applyLoad(ticket: Int, epoch: LoadEpoch, result: Result<T>, ifFailed: T): ShownLoad<T>? {
    val failure = result.exceptionOrNull()
    if (failure is CancellationException) throw failure
    if (!epoch.isCurrent(ticket)) return null
    return result.fold(
        onSuccess = { ShownLoad(it) },
        onFailure = {
            val reported = libraryLoadFailure(it)
            ShownLoad(ifFailed, reported.message, reported.needsSignIn)
        },
    )
}
