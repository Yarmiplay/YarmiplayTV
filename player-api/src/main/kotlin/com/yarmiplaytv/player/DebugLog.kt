package com.yarmiplaytv.player

/**
 * The newest [capacity] lines of a log, for debug mode. Every line is redacted ([MediaUrls.redact]) on the way in,
 * since the report is meant to be shared. Safe to use from several threads.
 */
class DebugLog(private val capacity: Int = DEFAULT_CAPACITY) {
    private val lines = ArrayDeque<String>(capacity)

    fun add(line: String) {
        val clean = MediaUrls.redact(line.trimEnd())
        if (clean.isEmpty()) return
        synchronized(lines) {
            if (lines.size == capacity) lines.removeFirst()
            lines.addLast(clean)
        }
    }

    /** All kept lines, oldest first. */
    fun all(): List<String> = synchronized(lines) { lines.toList() }

    /** The newest [count] lines, oldest first. */
    fun tail(count: Int): List<String> = synchronized(lines) { lines.toList().takeLast(count) }

    fun clear() = synchronized(lines) { lines.clear() }

    companion object {
        const val DEFAULT_CAPACITY = 4_000

        /**
         * The text of a debug report: [header], then the facts as `label: value`, then the log. Lines end in `\n`.
         */
        fun report(header: List<String>, facts: List<Pair<String, String>>, logSource: String, log: List<String>): String =
            buildString {
                header.forEach { appendLine(it) }
                appendLine()
                appendLine("== Player and device ==")
                facts.forEach { (label, value) -> appendLine("$label: $value") }
                appendLine()
                appendLine("== Log ($logSource, ${log.size} lines) ==")
                log.forEach { appendLine(it) }
            }
    }
}
