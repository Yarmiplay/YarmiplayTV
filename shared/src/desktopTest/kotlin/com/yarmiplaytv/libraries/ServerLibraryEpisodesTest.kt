package com.yarmiplaytv.libraries

import com.yarmiplaytv.media.EpisodeInfo
import com.yarmiplaytv.sync.episodeFromFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ServerLibraryEpisodesTest {
    private fun video(id: String, n: Int?) = ServerLibraryItem(id, "Episode ${n ?: id}", null, null, ServerLibraryKind.VIDEO, null, episodeNumber = n)
    private fun folder(id: String, title: String) = ServerLibraryItem(id, title, null, null, ServerLibraryKind.FOLDER, null)

    private class Api(
        private val searchable: Boolean = true,
        private val folders: Map<String?, List<ServerLibraryItem>>,
        private val search: List<ServerLibraryItem>,
    ) : ServerLibraryApi {
        val queries = mutableListOf<String?>()
        override suspend fun libraries() = listOf(
            ServerLibrary("channels", "Channels", true, style = ServerLibraryStyle.CHANNELS),
            ServerLibrary("anime", "Anime", searchable),
        )
        override suspend fun items(libraryId: String, parentId: String?, query: String?, cursor: String?): ServerLibraryPage {
            check(libraryId == "anime") { "only the anime library is looked in, not $libraryId" }
            if (query != null) {
                queries += query
                return ServerLibraryPage(search, null)
            }
            // Two pages, so the whole folder is read.
            val all = folders[parentId].orEmpty()
            return if (cursor == null) ServerLibraryPage(all.take(2), if (all.size > 2) "more" else null) else ServerLibraryPage(all.drop(2), null)
        }
        override suspend fun liveChannels(libraryId: String) = ServerLibraryPage(emptyList(), null)
        override suspend fun request(libraryId: String, itemId: String, mode: ServerLibraryMode): ServerLibraryAccepted = error("unused")
        override suspend fun status(libraryId: String, ticket: String): ServerLibraryStatus = error("unused")
        override suspend fun relaySize(relayId: String): Long = error("unused")
    }

    private val season = listOf(video("e20", 20), video("e21", 21), video("e22", 22), video("e23", 23))
    private val file = "[SubsPlease] Seihantai na Kimi to Boku - 21 (1080p) [C1B5F1B1].mkv"

    @Test
    fun `a video played from a library is found in its folder`() = runBlocking {
        val api = Api(folders = mapOf("show" to season), search = emptyList())
        val episodes = ServerLibraryEpisodes(api)
        episodes.remember(file, ServerLibraryOrigin("anime", "show", "e21"))
        val found = episodes.following(file, episodeFromFile(file))!!
        assertEquals("anime", found.libraryId)
        assertEquals(listOf("e22", "e23"), found.episodes.map { it.id })
        assertEquals("the folder is listed, not searched", emptyList<String?>(), api.queries)
    }

    @Test
    fun `any other video is found by searching for its show`() = runBlocking {
        val api = Api(
            folders = mapOf("show" to season),
            search = listOf(folder("other", "Seihantai"), folder("show", "Seihantai na Kimi to Boku")),
        )
        val found = ServerLibraryEpisodes(api).following(file, episodeFromFile(file))!!
        assertEquals(listOf("e22", "e23"), found.episodes.map { it.id })
        assertEquals(listOf<String?>("Seihantai na Kimi to Boku"), api.queries)
    }

    @Test
    fun `nothing is found without a searchable library or the episode`() = runBlocking {
        val api = Api(searchable = false, folders = mapOf("show" to season), search = listOf(folder("show", "Seihantai na Kimi to Boku")))
        assertNull(ServerLibraryEpisodes(api).following(file, episodeFromFile(file)))
        val searchable = Api(folders = mapOf("show" to season), search = listOf(folder("show", "Seihantai na Kimi to Boku")))
        assertNull(ServerLibraryEpisodes(searchable).following("[SubsPlease] Seihantai na Kimi to Boku - 30 (1080p).mkv", episodeFromFile("[SubsPlease] Seihantai na Kimi to Boku - 30 (1080p).mkv")))
    }

    @Test
    fun `episodes after go by number, else by order`() {
        assertEquals(listOf("e22", "e23"), episodesAfter(season.reversed(), video("e21", 21)).map { it.id })
        val unnumbered = listOf(video("a", null), folder("f", "Extras"), video("b", null), video("c", null))
        assertEquals(listOf("b", "c"), episodesAfter(unnumbered, unnumbered[0]).map { it.id })
    }

    @Test
    fun `episodes already in the playlist are skipped`() {
        val playlist = listOf(
            "[SubsPlease] Seihantai na Kimi to Boku - 22 (1080p) [728FF942].mkv",
            "[SubsPlease] Another Show - 23 (1080p).mkv",
        )
        val left = notYetQueued(season.drop(2), playlist, "Seihantai na Kimi to Boku") { name: String -> episodeFromFile(name) }
        assertEquals(listOf("e23"), left.map { it.id })
    }

    @Test
    fun `the show's folder is the same name before a partial one`() {
        val found = listOf(folder("a", "Seihantai na Kimi to Boku Specials"), folder("b", "Seihantai na Kimi to Boku!"))
        assertEquals("b", bestShowFolder(found, "Seihantai na Kimi to Boku")?.id)
        assertEquals("a", bestShowFolder(found.take(1), "Seihantai na Kimi to Boku")?.id)
        assertNull(bestShowFolder(listOf(video("v", 1)), "Seihantai na Kimi to Boku"))
        assertNull(bestShowFolder(found, EpisodeInfo("", null, 1, seriesKey = "x").seriesName))
    }
}
