package com.yarmiplaytv.sync

import com.yarmiplaytv.syncplay.ConnectionStatus
import com.yarmiplaytv.syncplay.Filenames
import com.yarmiplaytv.syncplay.SyncplayEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.random.Random

/** Edits of a shared playlist, made the way desktop Syncplay makes them. */
object PlaylistEdits {
    /** The [files] that aren't in [playlist] yet (compared like Syncplay compares filenames), in order and without repeats. */
    fun newEntries(playlist: List<String>, files: List<String>): List<String> {
        // Each name is decoded and stripped once, not again for every comparison.
        val existing = playlist.map { Filenames.Key(it) }
        val added = mutableListOf<Filenames.Key>()
        for (file in files.map { it.trim() }.filter { it.isNotEmpty() }) {
            val key = Filenames.Key(file)
            if (existing.none { Filenames.same(it, key) } && added.none { Filenames.same(it, key) }) added += key
        }
        return added.map { it.name }
    }

    /** [playlist] with [entries] placed before index [at], or at the end when [at] is null or past it. */
    fun insert(playlist: List<String>, entries: List<String>, at: Int?): List<String> {
        val index = (at ?: playlist.size).coerceIn(0, playlist.size)
        return playlist.take(index) + entries + playlist.drop(index)
    }

    fun remove(playlist: List<String>, indices: Set<Int>): List<String> = playlist.filterIndexed { i, _ -> i !in indices }

    /**
     * Moves the [selected] entries one place up ([delta] -1) or down (+1), keeping their order. Returns the new
     * playlist and the entries' new indices; nothing moves when one of them is already at that end.
     */
    fun shift(playlist: List<String>, selected: Set<Int>, delta: Int): Pair<List<String>, Set<Int>> {
        val sorted = selected.filter { it in playlist.indices }.sorted()
        if (sorted.isEmpty() || (delta < 0 && sorted.first() == 0) || (delta > 0 && sorted.last() == playlist.lastIndex)) {
            return playlist to selected
        }
        val list = playlist.toMutableList()
        for (i in if (delta < 0) sorted else sorted.reversed()) list.add(i + delta, list.removeAt(i))
        return list to sorted.map { it + delta }.toSet()
    }

    fun move(playlist: List<String>, from: Int, to: Int): List<String> {
        if (from !in playlist.indices || to !in playlist.indices || from == to) return playlist
        return playlist.toMutableList().apply { add(to, removeAt(from)) }
    }

    /** "Shuffle remaining" keeps everything up to the current entry in place; [entire] shuffles all of it. */
    fun shuffle(playlist: List<String>, index: Int?, entire: Boolean, random: Random = Random.Default): List<String> {
        if (entire || index == null) return playlist.shuffled(random)
        val pivot = index + 1
        return playlist.take(pivot) + playlist.drop(pivot).shuffled(random)
    }

    /** [playlist] from A to Z: case doesn't matter, and numbers go in number order ("Episode 2" before "Episode 10"). */
    fun sortAlphabetically(playlist: List<String>): List<String> = playlist.sortedWith(NATURAL_ORDER.thenBy { it })

    /** Names compared ignoring case, with each run of digits compared as the number it is. */
    val NATURAL_ORDER: Comparator<String> = Comparator { a, b ->
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            if (a[i] in '0'..'9' && b[j] in '0'..'9') {
                val startA = i
                val startB = j
                while (i < a.length && a[i] in '0'..'9') i++
                while (j < b.length && b[j] in '0'..'9') j++
                val numberA = a.substring(startA, i).trimStart('0')
                val numberB = b.substring(startB, j).trimStart('0')
                if (numberA.length != numberB.length) return@Comparator numberA.length - numberB.length
                numberA.compareTo(numberB).let { if (it != 0) return@Comparator it }
            } else {
                a[i].lowercaseChar().compareTo(b[j].lowercaseChar()).let { if (it != 0) return@Comparator it }
                i++
                j++
            }
        }
        (a.length - i) - (b.length - j)
    }

    /** Syncplay's playlist files: one entry per line. */
    fun parse(text: String): List<String> = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()

    fun format(playlist: List<String>): String = playlist.joinToString("\n", postfix = "\n")
}

/** Syncplay's trusted domains: URLs the room may switch everyone to without asking. */
object TrustedDomains {
    val DEFAULT = listOf("youtube.com", "youtu.be")
    private val PROTOCOLS = listOf("http://www.", "https://www.", "http://", "https://")

    /** Port of Syncplay's isURITrusted: an entry is a domain, optionally followed by a path. */
    fun isTrusted(url: String, domains: List<String>): Boolean {
        val candidate = "$url/"
        return PROTOCOLS.any { protocol ->
            domains.any { domain -> domain.isNotBlank() && candidate.startsWith("$protocol${domain.trim().trimEnd('/')}/", ignoreCase = true) }
        }
    }

    /** The host of [url] without "www.", the entry "Trust this domain" adds. */
    fun domainOf(url: String): String? =
        runCatching { java.net.URI(url).host }.getOrNull()?.removePrefix("www.")?.takeIf { it.isNotEmpty() }
}

/**
 * Edits the room's shared playlist like desktop Syncplay: every edit sends the whole new list. Edits by anyone
 * in the room can be undone, newest first; the history starts over in each room.
 */
class SharedPlaylist(scope: CoroutineScope, private val sync: SyncController) {
    private val history = ArrayDeque<List<String>>()
    private val _canUndo = MutableStateFlow(false)
    val canUndo: StateFlow<Boolean> = _canUndo.asStateFlow()

    /** The list we last sent, until the room state shows it; quick successive edits build on it. */
    private var sent: List<String>? = null
    private val playlist: List<String> get() = sent ?: sync.room.value.playlist

    init {
        scope.launch {
            sync.room.map { (it.status == ConnectionStatus.CONNECTED) to it.room }.distinctUntilChanged().collect { clearHistory() }
        }
        scope.launch {
            sync.room.map { it.playlist }.distinctUntilChanged().collect { if (it == sent) sent = null }
        }
        scope.launch {
            sync.events.collect { event ->
                // The list sent on joining has no user; our own edits are recorded when we make them.
                if (event is SyncplayEvent.PlaylistChanged && event.setBy != null && event.setBy != sync.room.value.username) {
                    sent = null
                    record(event.previous)
                }
            }
        }
    }

    /** Adds the entries that aren't in the playlist yet, before index [at] or at the end; returns how many were added. */
    fun add(files: List<String>, at: Int? = null): Int {
        val added = PlaylistEdits.newEntries(playlist, files)
        if (added.isNotEmpty()) apply(PlaylistEdits.insert(playlist, added, at))
        return added.size
    }

    /**
     * Adds [file] when it is not already there. When [select] is set, the room switches to it in the same
     * edit (or on its own, when it was already listed). Returns whether the playlist gained the entry.
     * Quick repeats build on the list last sent, the same way [add] does, so one click cannot drop another.
     */
    fun addOrSelect(file: String, select: Boolean): Boolean {
        val client = sync.client ?: return false
        val current = playlist
        val fresh = PlaylistEdits.newEntries(current, listOf(file))
        val next = if (fresh.isEmpty()) current else PlaylistEdits.insert(current, fresh, null)
        val index = next.indexOfFirst { Filenames.same(it, file) }
        if (index < 0) return false
        if (fresh.isNotEmpty()) {
            record(current)
            sent = next
            if (select) client.replacePlaylist(next, index) else client.setPlaylist(next)
        } else if (select) {
            // Index into the list this device last sent, not only the one the server has echoed:
            // a select alone would point at the wrong row while an edit is still in flight.
            client.replacePlaylist(next, index)
        }
        return fresh.isNotEmpty()
    }

    fun remove(indices: Set<Int>) = apply(PlaylistEdits.remove(playlist, indices))

    /** Moves the selected entries up or down one place; returns their new indices. */
    fun shift(selected: Set<Int>, delta: Int): Set<Int> {
        val (moved, newSelection) = PlaylistEdits.shift(playlist, selected, delta)
        apply(moved)
        return newSelection
    }

    fun move(from: Int, to: Int) = apply(PlaylistEdits.move(playlist, from, to))

    /** Like Syncplay, shuffling the entire playlist starts it over from the first entry. */
    fun shuffle(entire: Boolean, random: Random = Random.Default) {
        val index = sync.room.value.playlistIndex
        apply(PlaylistEdits.shuffle(playlist, index, entire, random))
        if (entire || index == null) sync.client?.selectPlaylistIndex(0)
    }

    /** Sorts the playlist A to Z (numbers in number order); the room stays on the entry it's on, wherever it goes. */
    fun sortAlphabetically() = apply(PlaylistEdits.sortAlphabetically(playlist))

    /** Replaces the playlist, e.g. with one loaded from a file. */
    fun replace(files: List<String>) = apply(files.map { it.trim() }.filter { it.isNotEmpty() }.distinct())

    /** Clears every entry (Syncplay `playlistChange` with an empty list). Undo restores the previous list. */
    fun clear() = replace(emptyList())

    fun undo() {
        val client = sync.client ?: return
        val previous = history.removeLastOrNull() ?: return
        _canUndo.value = history.isNotEmpty()
        sent = previous
        client.setPlaylist(previous)
    }

    private fun apply(files: List<String>) {
        val current = playlist
        val client = sync.client ?: return
        if (files == current) return
        record(current)
        sent = files
        client.setPlaylist(files)
    }

    private fun record(previous: List<String>) {
        history.addLast(previous)
        while (history.size > MAX_UNDO) history.removeFirst()
        _canUndo.value = true
    }

    private fun clearHistory() {
        history.clear()
        sent = null
        _canUndo.value = false
    }

    private companion object {
        const val MAX_UNDO = 50
    }
}
