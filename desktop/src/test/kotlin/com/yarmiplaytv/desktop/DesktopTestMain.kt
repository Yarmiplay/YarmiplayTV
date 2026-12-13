package com.yarmiplaytv.desktop

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * Drops the [Dispatchers.Main] stand-in these desktop tests install.
 *
 * A read of Main that overlaps [kotlinx.coroutines.test.resetMain] is not always thrown there.
 * kotlinx-coroutines-test saves it and throws from the next [kotlinx.coroutines.test.setMain]
 * ("Dispatchers.Main is used concurrently with setting it"). App containers collect on
 * Main.immediate, so those scopes are cancelled and joined first. The stand-in is one thread;
 * running one more task on it means that thread has left the read. Then Main can be reset and
 * the thread stopped.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun releaseDesktopTestMain(
    main: ExecutorCoroutineDispatcher?,
    scopes: List<CoroutineScope> = emptyList(),
) {
    runBlocking {
        withTimeout(5_000) {
            scopes.forEach { it.coroutineContext.job.cancelAndJoin() }
        }
        if (main != null) withTimeout(5_000) { withContext(main) { } }
    }
    if (main != null) {
        try {
            Dispatchers.resetMain()
        } finally {
            main.close()
        }
    }
}
