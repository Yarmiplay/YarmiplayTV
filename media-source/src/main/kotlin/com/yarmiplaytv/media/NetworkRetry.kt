package com.yarmiplaytv.media

import kotlinx.coroutines.delay
import kotlin.coroutines.cancellation.CancellationException

/**
 * The network was not up yet: the name did not resolve, or the route was missing.
 * A refused connection is a host that is up and has nothing listening, so it is not retried.
 * A TLS failure is a different problem (plain HTTP on the port we probed) and is not retried here.
 */
fun isNetworkNotReady(error: Throwable): Boolean {
    if (error is CancellationException || error is ServerMismatchException) return false
    if ((error as? MediaSourceException)?.httpCode != null) return false
    val msg = errorText(error)
    if (msg.isEmpty() || isTlsProbeFailure(msg) || isConnectionRefused(msg)) return false
    return NOT_READY.any { it in msg }
}

/** A connect that already waited out its timeout. Retried once, not for the whole boot window. */
fun isConnectTimeout(error: Throwable): Boolean {
    if (error is CancellationException || error is ServerMismatchException) return false
    if (isNetworkNotReady(error)) return false
    if ((error as? MediaSourceException)?.httpCode != null) return false
    val msg = errorText(error)
    if (msg.isEmpty() || isTlsProbeFailure(msg) || isConnectionRefused(msg)) return false
    return "timed out" in msg || "timeout" in msg || "failed to connect" in msg
}

/**
 * Runs [block] again while the failure looks like the network is still coming up.
 * [delaysMs] is the wait before each extra try. A timeout is tried once more. Anything else is thrown as it is.
 */
suspend fun <T> retryWhileNetworkDown(
    delaysMs: List<Long> = listOf(1_000L, 2_000L, 4_000L, 8_000L),
    block: suspend () -> T,
): T {
    var attempt = 0
    while (true) {
        try {
            return block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            val waits = when {
                isNetworkNotReady(e) -> delaysMs
                isConnectTimeout(e) -> listOf(delaysMs.firstOrNull() ?: 1_000L)
                else -> emptyList()
            }
            if (attempt >= waits.size) throw e
            delay(waits[attempt])
            attempt++
        }
    }
}

private fun errorText(error: Throwable): String =
    generateSequence(error) { it.cause }.joinToString(" ") { it.message.orEmpty() }.lowercase()

private fun isConnectionRefused(msg: String): Boolean =
    "connection refused" in msg || "econnrefused" in msg

private fun isTlsProbeFailure(msg: String): Boolean =
    "unable to parse tls packet header" in msg ||
        "wrong version number" in msg ||
        "wrong_version_number" in msg ||
        "unrecognized ssl" in msg ||
        "plaintext http" in msg ||
        "packet length too long" in msg

private val NOT_READY = listOf(
    "unable to resolve host",
    "unknownhostexception",
    "no address associated",
    "network is unreachable",
    "network unreachable",
    "no route to host",
    "enetunreach",
    "ehostunreach",
    "host is unreachable",
    "enotconn",
    "network is down",
)
