package com.yarmiplaytv.desktop

import javax.sound.sampled.TargetDataLine

/**
 * Fills [buf] from [line]. Returns false when capture should end: [stopped] says so, the line was closed,
 * or the line reported end of stream.
 *
 * A Java Sound line that has been stopped or closed returns 0 from read() at once, forever, and swallows the
 * interrupt that was meant to end the thread. A loop that only adds up the bytes read then spins a whole core
 * until the app quits, and each mute, auto-mute on play, or voice reconnect left another such thread behind.
 * So a 0 read is checked here: a closed line or a stop request ends capture; otherwise it waits briefly and
 * tries again, without spinning.
 */
internal fun readCaptureFrame(
    line: TargetDataLine,
    buf: ByteArray,
    stopped: () -> Boolean,
    idleSleepMs: Long = 2,
): Boolean {
    var read = 0
    while (read < buf.size) {
        if (stopped()) return false
        val n = line.read(buf, read, buf.size - read)
        if (n < 0) return false
        if (n == 0) {
            if (!line.isOpen || stopped()) return false
            try {
                Thread.sleep(idleSleepMs)
            } catch (_: InterruptedException) {
                return false
            }
            continue
        }
        read += n
    }
    return true
}
