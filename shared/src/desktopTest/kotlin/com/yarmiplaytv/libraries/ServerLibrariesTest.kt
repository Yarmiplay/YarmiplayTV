package com.yarmiplaytv.libraries

import com.yarmiplaytv.syncplay.ConnectionStatus
import com.yarmiplaytv.syncplay.RoomState
import com.yarmiplaytv.syncplay.YarmiplayInfo
import com.yarmiplaytv.syncplay.YarmiplaySession
import com.yarmiplaytv.ui.mobile.resolvedStyle
import com.yarmiplaytv.ui.nav.Screen
import com.yarmiplaytv.ui.shared.libraryScreen
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class ServerLibrariesTest {
    @Test
    fun `libraries stay hidden unless the connected server advertises them and has a session`() {
        val offered = RoomState(
            status = ConnectionStatus.CONNECTED,
            yarmiplay = YarmiplayInfo(session = true, libraries = 1),
        )
        assertTrue(serverLibrariesVisible(offered))
        assertTrue(serverLibrariesVisible(offered.copy(yarmiplay = offered.yarmiplay.copy(libraries = 2))))
        assertFalse(serverLibrariesVisible(offered.copy(yarmiplay = offered.yarmiplay.copy(libraries = 0))))
        assertFalse(serverLibrariesVisible(offered.copy(yarmiplay = offered.yarmiplay.copy(session = false))))
        assertFalse(serverLibrariesVisible(offered.copy(status = ConnectionStatus.DISCONNECTED)))
        assertFalse(serverLibrariesVisible(offered.copy(status = ConnectionStatus.CONNECTING)))
        assertFalse(serverLibrariesVisible(RoomState()))
    }

    @Test
    fun `listings parse folders, videos and audio and drop anything else`() {
        val libraries = parseLibraries(
            """[{"id":"films","name":"Films","searchable":true},{"id":"","name":"no"},{"name":"missing id"},{"id":"shorts","name":"Shorts"}]""",
            "http://media.example:8999",
        )
        assertEquals(listOf(ServerLibrary("films", "Films", true), ServerLibrary("shorts", "Shorts", false)), libraries)

        val base = "http://media.example:8999"
        val card = "/yarmiplay/libraries/films/images/card"
        val withPictures = parseLibraries(
            """
            [
              {"id":"films","name":"Films","searchable":true,"image":"$card","image_url":"/yarmiplay/libraries/films/images/other"},
              {"id":"shows","name":"Shows","searchable":false,"image_url":"$card?v=2"},
              {"id":"same","name":"Same","searchable":false,"image_url":"$base$card"},
              {"id":"off","name":"Off","searchable":false,"image":"https://cdn.example/a.jpg"},
              {"id":"old","name":"Old","searchable":false}
            ]
            """.trimIndent(),
            base,
        )
        assertEquals("$base$card", withPictures[0].imageUrl)
        assertEquals("$base$card?v=2", withPictures[1].imageUrl)
        assertEquals("$base$card", withPictures[2].imageUrl)
        assertNull(withPictures[3].imageUrl)
        assertNull(withPictures[4].imageUrl)

        val page = parseLibraryPage(
            """
            {"items":[
              {"id":"a","title":"Folder","kind":"folder"},
              {"id":"b","title":"Clip","subtitle":"Extra","image_url":"http://media.example:8999/cover.jpg","kind":"video","duration_seconds":125},
              {"id":"c","title":"Elsewhere","image_url":"https://other.example/cover.jpg","kind":"video"},
              {"id":"d","title":"Station","kind":"audio"},
              {"title":"No id","kind":"video"}
            ],"next_cursor":"n2"}
            """.trimIndent(),
            "http://media.example:8999",
        )
        assertEquals("n2", page.nextCursor)
        assertNull(page.total)
        assertEquals(4, page.items.size)
        assertEquals(ServerLibraryKind.FOLDER, page.items[0].kind)
        assertNull(page.items[0].imageUrl)
        assertEquals("Extra", page.items[1].subtitle)
        assertEquals("http://media.example:8999/cover.jpg", page.items[1].imageUrl)
        assertEquals(125.0, page.items[1].durationSeconds!!, 0.0)
        assertNull(page.items[2].imageUrl)
        assertTrue(page.items[3].audioOnly)
        assertEquals(ServerLibraryKind.VIDEO, page.items[3].kind)
    }

    @Test
    fun `images stay on the connected server`() {
        val base = "http://media.example:8999"
        assertEquals("$base/covers/a.jpg", serverLibraryImageUrl(base, "/covers/a.jpg"))
        assertEquals("$base/covers/a.jpg", serverLibraryImageUrl(base, "$base/covers/a.jpg"))
        assertNull(serverLibraryImageUrl(base, "https://media.example:8999/covers/a.jpg"))
        assertNull(serverLibraryImageUrl(base, "http://media.example/covers/a.jpg"))
        assertNull(serverLibraryImageUrl(base, "http://other.example:8999/covers/a.jpg"))
        assertNull(serverLibraryImageUrl(base, "covers/a.jpg"))
        assertNull(serverLibraryImageUrl(base, ""))
    }

    @Test
    fun `optional anime and channel fields parse and stay off an older server`() {
        val base = "http://media.example:8999"
        val page = parseLibraryPage(
            """
            {"items":[
              {"id":"show","title":"Frieren","kind":"folder","image":"/yarmiplay/libraries/anime/images/show",
               "mal_status":"watching","mal_episodes_watched":5,"mal_score":8,"episode_count":12,
               "overview":"An elf.","year":2023},
              {"id":"ep","title":"Episode","kind":"video","episode_number":5,"played":true},
              {"id":"old","title":"Old","kind":"video","image_url":"$base/covers/old.jpg"},
              {"id":"ch","title":"Noire","kind":"video","live":true,"live_title":"Ranked","live_game":"Chess",
               "live_image":"/yarmiplay/libraries/channels/images/live","image":"https://cdn.example/avatar.jpg"},
              {"id":"bad","title":"Bad status","kind":"folder","mal_status":"rewatching","mal_score":11}
            ]}
            """.trimIndent(),
            base,
        )
        val show = page.items[0]
        assertEquals("$base/yarmiplay/libraries/anime/images/show", show.imageUrl)
        assertEquals(MalListStatus.WATCHING, show.malStatus)
        assertEquals(5, show.malEpisodesWatched)
        assertEquals(8, show.malScore)
        assertEquals(12, show.episodeCount)
        assertEquals("An elf.", show.overview)
        assertEquals(2023, show.year)
        assertEquals("5/12", malProgressText(show.malEpisodesWatched, show.episodeCount))
        assertEquals("8/10", malScoreText(show.malScore))
        assertEquals("5/12 · 8/10", libraryPoster(show, ServerLibraryStyle.ANIME).subtitle)
        assertEquals("Watching", libraryPoster(show, ServerLibraryStyle.ANIME).chip)

        val episode = page.items[1]
        assertEquals(5, episode.episodeNumber)
        assertTrue(episode.played)
        assertEquals("Watched", libraryPoster(episode, ServerLibraryStyle.ANIME).badge)
        assertFalse(episode.live)

        val old = page.items[2]
        assertEquals("$base/covers/old.jpg", old.imageUrl)
        assertNull(old.malStatus)
        assertFalse(old.played)
        assertNull(old.overview)

        val channel = page.items[3]
        assertNull(channel.imageUrl)
        assertNull(channel.category)
        assertTrue(channel.live)
        assertEquals("Ranked", channel.liveTitle)
        assertEquals("Chess", channel.liveGame)
        assertEquals("$base/yarmiplay/libraries/channels/images/live", channel.liveImageUrl)
        val card = libraryPoster(channel, ServerLibraryStyle.CHANNELS)
        assertTrue(card.round)
        assertEquals(1f, card.aspect, 0f)
        assertEquals("LIVE", card.badge)
        assertEquals("Ranked · Chess", liveNowPoster(channel).title + " · " + liveNowPoster(channel).subtitle)

        val bad = page.items[4]
        assertNull(bad.malStatus)
        assertNull(bad.malScore)
        assertNull(malScoreText(0))
        assertEquals(listOf(show), continueWatching(page.items))
    }

    @Test
    fun `a category is kept and a missing or null one stays unset`() {
        val page = parseLibraryListing(
            """
            [
              {"id":"ceuronews","title":"Euronews","kind":"folder","subtitle":"Live","live":true,"live_title":"Live","category":"News"},
              {"id":"plain","title":"Plain","kind":"folder"},
              {"id":"none","title":"None","kind":"video","category":null},
              {"id":"blank","title":"Blank","kind":"video","category":"  "}
            ]
            """.trimIndent(),
            "http://media.example:8999",
        )
        assertEquals("News", page.items[0].category)
        assertNull(page.items[1].category)
        assertNull(page.items[2].category)
        assertNull(page.items[3].category)
    }

    @Test
    fun `24-7 channels group by category and an older server stays one list`() {
        fun item(id: String, title: String, category: String? = null) = ServerLibraryItem(
            id, title, null, null, ServerLibraryKind.FOLDER, null, category = category,
        )
        assertNull(channelCategoryRows(listOf(item("a", "Alpha"), item("b", "Beta"))))
        val rows = channelCategoryRows(
            listOf(
                item("live-sports", "Match", "Sports"),
                item("news-z", "Zee", "news"),
                item("news-a", "Euronews", "News"),
                item("extra", "Local", "Regional"),
                item("plain", "Unsorted"),
                item("other", "Listed other", "other"),
            ),
        )!!
        assertEquals(listOf("Sports", "news", "Regional", "Other"), rows.map { it.title })
        assertEquals(listOf("Zee", "Euronews"), rows[1].items.map { it.title })
        assertEquals(listOf("Unsorted", "Listed other"), rows.last().items.map { it.title })
    }

    @Test
    fun `continue watching uses the watching list folder when the root has no watching series`() {
        val root = parseLibraryListing(
            """
            {"items":[
              {"id":"list:watching","title":"Watching","subtitle":"2 shows","kind":"folder"},
              {"id":"list:plan_to_watch","title":"Plan to Watch","subtitle":"1 show","kind":"folder"},
              {"id":"list:on_hold","title":"On Hold","subtitle":"1 show","kind":"folder"},
              {"id":"list:completed","title":"Completed","subtitle":"1 show","kind":"folder"},
              {"id":"list:dropped","title":"Dropped","subtitle":"1 show","kind":"folder"},
              {"id":"list:followed","title":"Followed","subtitle":"1 show","kind":"folder"}
            ]}
            """.trimIndent(),
            "http://media.example",
        )
        assertEquals(emptyList<String>(), continueWatching(root.items).map { it.id })
        assertEquals(listOf("list:watching", "list:plan_to_watch", "list:on_hold", "list:completed", "list:dropped", "list:followed"), root.items.map { it.id })
        val plan = continueWatchingPlan(root.items)
        assertTrue(plan is ContinueWatchingSource.Folder)
        assertEquals("list:watching", (plan as ContinueWatchingSource.Folder).id)

        val inside = parseLibraryListing(
            """
            {"items":[
              {"id":"s1","title":"New","kind":"folder","mal_status":"watching","mal_episodes_watched":0,"episode_count":12},
              {"id":"s4","title":"Delta","kind":"folder","mal_status":"watching","mal_episodes_watched":3,"mal_score":8,"episode_count":12},
              {"id":"s2","title":"Done","kind":"folder","mal_status":"watching","mal_episodes_watched":12,"episode_count":12}
            ]}
            """.trimIndent(),
            "http://media.example",
        )
        val rows = continueWatchingFromFolder(inside.items)
        assertEquals(listOf("s4", "s1", "s2"), rows.map { it.id })
        assertEquals("3/12 · 8/10", libraryPoster(rows[0], ServerLibraryStyle.ANIME).subtitle)
        assertEquals("Watching", libraryPoster(rows[0], ServerLibraryStyle.ANIME).chip)
    }

    @Test
    fun `a watching list folder is recognised from its id, title, or list count`() {
        fun folder(id: String, title: String, subtitle: String? = null, status: String? = null) =
            """{"id":"$id","title":"$title","kind":"folder"""" +
                (subtitle?.let { ""","subtitle":"$it"""" } ?: "") +
                (status?.let { ""","mal_status":"$it"""" } ?: "") +
                "}"

        fun only(json: String) = parseLibraryListing("""{"items":[$json]}""", "http://media.example").items

        assertEquals("list:WATCHING", watchingListFolder(only(folder("list:WATCHING", "Current")))?.id)
        assertEquals("anime/list:watching", watchingListFolder(only(folder("anime/list:watching", "Current")))?.id)
        assertEquals("grp", watchingListFolder(only(folder("grp", "Watching", "2 shows")))?.id)
        assertEquals("grp", watchingListFolder(only(folder("grp", "Current", "2 shows", "watching")))?.id)
        assertNull(watchingListFolder(only(folder("s9", "Watching", "1/12", "watching"))))
        assertNull(watchingListFolder(only(folder("list:plan_to_watch", "Plan to Watch", "1 show"))))
        assertNull(watchingListFolder(only(folder("list:followed", "Followed", "1 show"))))

        val series = only(folder("s4", "Delta", status = "watching")).let { items ->
            // The series row also carries episode progress, so it stays a series.
            items.map { it.copy(malEpisodesWatched = 3, episodeCount = 12) }
        }
        val withFolder = series + only(folder("list:watching", "Watching", "1 show"))
        val plan = continueWatchingPlan(withFolder)
        assertTrue(plan is ContinueWatchingSource.Rows)
        assertEquals(listOf("s4"), (plan as ContinueWatchingSource.Rows).items.map { it.id })
    }

    @Test
    fun `a bare item array is a page and the next episode stays in server order`() {
        val page = parseLibraryListing(
            """[{"id":"a","title":"A","kind":"video","episode_number":1},{"id":"b","title":"B","kind":"video","episode_number":3},{"id":"c","title":"C","kind":"video","episode_number":2}]""",
            "http://media.example:8999",
        )
        assertNull(page.nextCursor)
        assertEquals("c", nextQueueEpisode(page.items, page.items[0])?.id)
        assertEquals("b", nextQueueEpisode(page.items, page.items[2])?.id)
        assertNull(nextQueueEpisode(page.items, page.items[1]))
    }

    @Test
    fun `every listed library is a card and a missing style is not guessed from the id`() {
        val anime = ServerLibrary("anime", "Shows", true, style = ServerLibraryStyle.ANIME)
        val channels = ServerLibrary("channels", "Live", false, style = ServerLibraryStyle.CHANNELS)
        val films = ServerLibrary("films", "Films", true)
        assertEquals(ServerLibraryStyle.ANIME, serverLibraryStyle(anime))
        assertEquals(ServerLibraryStyle.CHANNELS, serverLibraryStyle(channels))
        // An older server omits style. The id and the name do not choose the grid.
        assertEquals(ServerLibraryStyle.LIST, serverLibraryStyle(ServerLibrary("news", "News", false)))
        assertEquals(ServerLibraryStyle.LIST, serverLibraryStyle(ServerLibrary("always", "24/7", false)))
        assertEquals(ServerLibraryStyle.LIST, serverLibraryStyle(ServerLibrary("israel", "Israel", false)))
        assertEquals(ServerLibraryStyle.LIST, serverLibraryStyle(ServerLibrary("radio", "Israeli Radio", false)))
        assertEquals(ServerLibraryStyle.LIST, serverLibraryStyle(films))
        val live = ServerLibraryItem("n", "Bulletin", null, null, ServerLibraryKind.FOLDER, null, live = false, liveDeclared = true)
        val offline = live.copy(category = "News")
        val station = live.copy(audioOnly = true, liveDeclared = false)
        val show = ServerLibraryItem("list:watching", "Watching", null, null, ServerLibraryKind.FOLDER, null)
        val film = ServerLibraryItem("clip", "Clip", null, null, ServerLibraryKind.VIDEO, null, overview = "A story")
        val plain = ServerLibraryItem("clip", "Clip", null, null, ServerLibraryKind.VIDEO, null)
        assertEquals(ServerLibraryStyle.CHANNELS, inferLibraryStyle(listOf(live)))
        assertEquals(ServerLibraryStyle.CHANNELS, inferLibraryStyle(listOf(offline)))
        assertEquals(ServerLibraryStyle.CHANNELS, inferLibraryStyle(listOf(station)))
        assertEquals(ServerLibraryStyle.ANIME, inferLibraryStyle(listOf(show)))
        assertEquals(ServerLibraryStyle.ANIME, inferLibraryStyle(listOf(film)))
        assertEquals(ServerLibraryStyle.LIST, inferLibraryStyle(listOf(plain)))
        assertEquals(ServerLibraryStyle.LIST, inferLibraryStyle(emptyList()))
        assertEquals(ServerLibraryStyle.LIST, inferLibraryStyle(listOf(plain.copy(id = "playlist:1"))))
        assertTrue(librariesFallbackTile(true, null))
        assertTrue(librariesFallbackTile(true, listOf(films), shown = 0))
        assertFalse(librariesFallbackTile(true, listOf(films)))
        assertFalse(librariesFallbackTile(true, listOf(anime, films), shown = 2))
        assertFalse(librariesFallbackTile(false, listOf(anime), shown = 0))
        assertEquals(listOf(LibraryMenuAction.PLAY), libraryMenuActions(inRoom = false, canQueueNext = true))
        assertEquals(
            listOf(LibraryMenuAction.PLAY, LibraryMenuAction.ADD, LibraryMenuAction.QUEUE_NEXT),
            libraryMenuActions(inRoom = true, canQueueNext = true),
        )
    }

    @Test
    fun `style and audio_only parse and an unknown style is left unset`() {
        val listed = parseLibraries(
            """
            [
              {"id":"shows","name":"Shows","searchable":true,"style":"poster_grid"},
              {"id":"news","name":"News","searchable":false,"style":"live_grid"},
              {"id":"radio","name":"Israeli Radio","searchable":false,"style":"live_grid","audio_only":true},
              {"id":"files","name":"Files","searchable":true,"style":"list"},
              {"id":"later","name":"Later","searchable":false,"style":"mosaic"},
              {"id":"plain","name":"Plain","searchable":true}
            ]
            """.trimIndent(),
            "http://media.example:8999",
        )
        assertEquals(ServerLibraryStyle.ANIME, listed[0].style)
        assertEquals(ServerLibraryStyle.CHANNELS, listed[1].style)
        assertNull(listed[1].audioOnly)
        assertEquals(true, listed[2].audioOnly)
        assertEquals(ServerLibraryStyle.LIST, listed[3].style)
        assertNull(listed[4].style)
        assertNull(listed[5].style)
        val page = parseLibraryPage(
            """
            {"items":[
              {"id":"s","title":"Station","kind":"folder","live":false,"audio_only":true},
              {"id":"v","title":"Clip","kind":"video"}
            ]}
            """.trimIndent(),
            "http://media.example:8999",
        )
        assertTrue(page.items[0].audioOnly)
        assertTrue(page.items[0].liveDeclared)
        assertFalse(page.items[0].live)
        assertFalse(page.items[1].audioOnly)
        assertFalse(page.items[1].liveDeclared)
    }

    @Test
    fun `a search hint is kept and an older server that omits it stays unset`() {
        val listed = parseLibraries(
            """
            [
              {"id":"shows","name":"Shows","searchable":true,"style":"poster_grid","search_placeholder":"Search shows"},
              {"id":"songs","name":"Songs","searchable":true,"style":"list","audio_only":true,"search_placeholder":"  Search for a song or artist  "},
              {"id":"files","name":"Files","searchable":true,"style":"list","search_placeholder":"  "},
              {"id":"old","name":"Old","searchable":false}
            ]
            """.trimIndent(),
            "http://media.example:8999",
        )
        assertEquals("Search shows", listed[0].searchPlaceholder)
        assertEquals("Search for a song or artist", listed[1].searchPlaceholder)
        assertEquals(true, listed[1].audioOnly)
        assertEquals(ServerLibraryStyle.LIST, listed[1].style)
        assertNull(listed[2].searchPlaceholder)
        assertNull(listed[3].searchPlaceholder)
        assertEquals("Search shows", librarySearchHint(listed[0].searchPlaceholder, "Search"))
        assertEquals("Search", librarySearchHint(listed[3].searchPlaceholder, "Search"))
        assertEquals("Type to search", librarySearchHint(null, "Type to search"))

        val screen = libraryScreen(listed[1], ServerLibraryStyle.LIST, audioOnly = true)
        assertEquals("songs", screen.libraryId)
        assertEquals("Songs", screen.libraryName)
        assertTrue(screen.searchable)
        assertEquals(ServerLibraryStyle.LIST, screen.style)
        assertTrue(screen.audioOnly)
        assertEquals("Search for a song or artist", screen.searchPlaceholder)
        assertFalse(screen.inferStyle)
        assertNull(libraryScreen(listed[3], ServerLibraryStyle.LIST, false).searchPlaceholder)
        val omitted = listed[3].copy(style = null)
        assertTrue(libraryScreen(omitted, ServerLibraryStyle.LIST, false).inferStyle)
        val song = ServerLibraryItem("s", "Song", "Artist", null, ServerLibraryKind.VIDEO, 90.0, audioOnly = true)
        val explicit = Screen.ServerLibraries("songs", "Songs", style = ServerLibraryStyle.LIST, audioOnly = true)
        assertEquals(ServerLibraryStyle.LIST, explicit.resolvedStyle(listOf(song)))
        assertEquals(ServerLibraryStyle.CHANNELS, explicit.copy(inferStyle = true).resolvedStyle(listOf(song)))
    }

    @Test
    fun `a song is a video with an artist, a duration, artwork and audio`() {
        val base = "http://media.example:8999"
        val art = "/yarmiplay/libraries/songs/images/opaque"
        val page = parseLibraryPage(
            """
            {"items":[{
              "id":"ydQw4w9WgXcQ",
              "title":"Never Gonna Give You Up",
              "subtitle":"Rick Astley",
              "kind":"video",
              "audio_only":true,
              "duration_seconds":213,
              "image":"$art",
              "image_url":"/yarmiplay/libraries/songs/images/other"
            }]}
            """.trimIndent(),
            base,
        )
        val song = page.items.single()
        assertEquals("ydQw4w9WgXcQ", song.id)
        assertEquals("Never Gonna Give You Up", song.title)
        assertEquals("Rick Astley", song.subtitle)
        assertEquals(ServerLibraryKind.VIDEO, song.kind)
        assertTrue(song.audioOnly)
        assertEquals(213.0, song.durationSeconds!!, 0.0)
        assertEquals("$base$art", song.imageUrl)
        assertNull(page.nextCursor)
        assertEquals("Rick Astley · 3 min", libraryDetail(song, ServerLibraryStyle.LIST))
        val poster = libraryPoster(song, ServerLibraryStyle.LIST)
        assertEquals(song.title, poster.title)
        assertEquals("Rick Astley · 3 min", poster.subtitle)
        assertEquals(song.imageUrl, poster.imageUrl)
    }

    @Test
    fun `a typed search uses search and a blank query lists the library`() = runBlocking {
        val api = RecordingLibrary()
        val starters = api.libraryPage("songs", null, "  ", true, null)
        assertEquals("starter", starters.items.single().id)
        assertTrue(api.searches.isEmpty())
        assertEquals(listOf<String?>(null), api.itemQueries)

        val found = api.libraryPage("songs", "folder", " rick ", true, null)
        assertEquals(listOf("rick"), api.searches)
        assertEquals(listOf("folder"), api.searchParents)
        assertEquals("hit", found.items.single().id)
        assertEquals(12, found.total)
        assertEquals(listOf<String?>(null), api.itemQueries)

        val whole = api.libraryPage("songs", "folder", "rick", true, null, searchInFolder = false)
        assertNull(api.searchParents.last())
        assertEquals("rick", api.searches.last())

        val more = api.libraryPage("songs", "folder", "rick", true, "c2", limit = 100)
        assertEquals("c2", api.searchCursors.last())
        assertEquals("folder", api.searchParents.last())
        assertEquals(100, api.searchLimits.last())
        assertEquals(listOf<String?>(null), api.itemQueries)

        api.libraryPage("files", "folder", "nope", searchable = false, cursor = null, limit = 60)
        assertEquals("folder", api.parents.last())
        assertNull(api.itemQueries.last())
        assertEquals(60, api.limits.last())
        assertEquals(listOf("rick", "rick", "rick"), api.searches)
    }

    @Test
    fun `a listing reads total and a short page still asks for the next one`() {
        val page = parseLibraryPage(
            """{"items":[{"id":"a","title":"A","kind":"folder"}],"next_cursor":"n2","total":773}""",
            "http://media.example",
        )
        assertEquals(773, page.total)
        assertEquals("n2", page.nextCursor)
        assertEquals("48 of 773", libraryCountLabel(773, 48))
        assertEquals("773 items", libraryCountLabel(773, 773))
        assertNull(libraryCountLabel(null, 48))
        assertNull(libraryCountLabel(0, 0))
        assertNull(parseLibraryPage("""{"items":[{"id":"a","title":"A","kind":"folder"}],"total":-1}""", "http://media.example").total)

        assertEquals(LIBRARY_PAGE_LIMIT_PHONE, libraryPageLimit(com.yarmiplaytv.DeviceKind.PHONE))
        assertEquals(LIBRARY_PAGE_LIMIT_LARGE, libraryPageLimit(com.yarmiplaytv.DeviceKind.DESKTOP))
        assertEquals(LIBRARY_PAGE_LIMIT_LARGE, libraryPageLimit(com.yarmiplaytv.DeviceKind.TV))
        assertEquals(LIBRARY_PREFETCH_PHONE, libraryPrefetchDistance(com.yarmiplaytv.DeviceKind.PHONE))
        assertEquals(LIBRARY_PREFETCH_LARGE, libraryPrefetchDistance(com.yarmiplaytv.DeviceKind.TABLET))

        assertFalse(shouldPrefetchNextPage(lastVisibleIndex = -1, itemCount = 48, canScrollForward = false, distance = 24))
        assertFalse(shouldPrefetchNextPage(lastVisibleIndex = 10, itemCount = 48, canScrollForward = true, distance = 24))
        assertTrue(shouldPrefetchNextPage(lastVisibleIndex = 30, itemCount = 48, canScrollForward = true, distance = 24))
        // A first page that already fits on a large screen has nothing left to scroll, so the next page is requested.
        assertTrue(shouldPrefetchNextPage(lastVisibleIndex = 10, itemCount = 48, canScrollForward = false, distance = 24))
        assertTrue(shouldPrefetchNextPage(lastVisibleIndex = 40, itemCount = 48, canScrollForward = true, distance = 18))
    }

    @Test
    fun `item and search requests send limit and a folder search keeps its parent`() = runBlocking {
        val server = MockWebServer()
        val seen = CopyOnWriteArrayList<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seen += request.path.orEmpty()
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/yarmiplay/libraries/shows/items") ->
                        json("""{"items":[{"id":"a","title":"A","kind":"folder"}],"next_cursor":"n2","total":773}""")
                    path.startsWith("/yarmiplay/libraries/shows/search") ->
                        json("""{"items":[{"id":"b","title":"B","kind":"video"}],"next_cursor":"s2","total":12}""")
                    path.startsWith("/yarmiplay/libraries/old/search") -> MockResponse().setResponseCode(404).setBody("Not found")
                    path.startsWith("/yarmiplay/libraries/old/items") ->
                        json("""{"items":[{"id":"c","title":"C","kind":"folder"}]}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val session = YarmiplaySession("secret-token", 1, server.url("/").toString().trimEnd('/'))
            val client = ServerLibraryClient({ session }, OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).build())
            val listed = client.libraryPage("shows", "folder", "", false, null, limit = 100)
            assertEquals(773, listed.total)
            assertEquals("n2", listed.nextCursor)
            val folderSearch = client.libraryPage("shows", "folder", "clip", true, null, limit = 60)
            assertEquals(12, folderSearch.total)
            val next = client.libraryPage("shows", "folder", "clip", true, "s2", limit = 60)
            assertEquals("b", next.items.single().id)
            val whole = client.libraryPage("shows", "folder", "clip", true, null, limit = 60, searchInFolder = false)
            assertEquals("b", whole.items.single().id)
            val older = client.search("old", "clip", "folder", "c9", 60)
            assertEquals("c", older.items.single().id)
            assertNull(older.total)
            fun path(prefix: String) = seen.first { it.startsWith(prefix) }
            val items = path("/yarmiplay/libraries/shows/items")
            assertTrue(items, items.contains("parent=folder") && items.contains("limit=100") && !items.contains("q="))
            val scoped = seen.filter { it.startsWith("/yarmiplay/libraries/shows/search") }
            assertTrue(scoped[0], scoped[0].contains("q=clip") && scoped[0].contains("parent=folder") && scoped[0].contains("limit=60") && !scoped[0].contains("cursor="))
            assertTrue(scoped[1], scoped[1].contains("cursor=s2") && scoped[1].contains("parent=folder"))
            assertTrue(scoped[2], scoped[2].contains("q=clip") && !scoped[2].contains("parent="))
            val fallback = path("/yarmiplay/libraries/old/items")
            assertTrue(fallback, fallback.contains("parent=folder") && fallback.contains("cursor=c9") && fallback.contains("limit=60") && fallback.contains("q=clip"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `search uses the search route and an older server falls back to items`() = runBlocking {
        val server = MockWebServer()
        val seen = CopyOnWriteArrayList<RecordedRequest>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seen += request
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/yarmiplay/libraries/songs/search") -> {
                        assertTrue(path, path.contains("q=rick+astley") || path.contains("q=rick%20astley"))
                        json("""{"items":[{"id":"song","title":"Never","subtitle":"Rick","kind":"video","audio_only":true,"duration_seconds":213}]}""")
                    }
                    path.startsWith("/yarmiplay/libraries/old/search") -> MockResponse().setResponseCode(404).setBody("Not found")
                    path.startsWith("/yarmiplay/libraries/old/items") -> {
                        assertTrue(path, path.contains("q=show"))
                        json("""{"items":[{"id":"show","title":"Show","kind":"folder"}]}""")
                    }
                    path.startsWith("/yarmiplay/libraries/off/search") -> MockResponse().setResponseCode(404).setBody("Not found")
                    path.startsWith("/yarmiplay/libraries/off/items") -> MockResponse().setResponseCode(404).setBody("Not found")
                    path.startsWith("/yarmiplay/libraries/broken/search") -> MockResponse().setResponseCode(500).setBody("nope")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val session = YarmiplaySession("secret-token", 1, server.url("/").toString().trimEnd('/'))
            val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).build()
            val client = ServerLibraryClient({ session }, http)
            val song = client.search("songs", " rick astley ").items.single()
            assertEquals("song", song.id)
            assertTrue(song.audioOnly)
            assertEquals("Rick", song.subtitle)
            assertEquals(ServerLibraryPage(emptyList(), null), client.search("songs", "  "))
            val older = client.search("old", "show").items.single()
            assertEquals("show", older.id)
            val off = runCatching { client.search("off", "gone") }
            assertEquals(SERVER_LIBRARY_NOT_FOUND, off.exceptionOrNull()?.message)
            assertEquals(404, (off.exceptionOrNull() as? ServerLibraryException)?.httpCode)
            val broken = runCatching { client.search("broken", "x") }
            assertEquals(SERVER_LIBRARY_ERROR, broken.exceptionOrNull()?.message)
            assertEquals(500, (broken.exceptionOrNull() as? ServerLibraryException)?.httpCode)
            assertTrue(seen.none { it.path.orEmpty().contains("/libraries/songs/items") })
            assertTrue(seen.none { it.path.orEmpty().let { path -> path.contains("/search") && !path.contains("q=") } })
            assertTrue(seen.all { it.getHeader("Authorization") == "Bearer secret-token" })
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `a library picture stays cached for its max-age and then changes once`() {
        ServerLibraryImageFreshness.reset()
        try {
            val url = "http://media.example:8999/yarmiplay/libraries/films/images/card"
            assertNull(ServerLibraryImageFreshness.maxAgeSeconds(null))
            assertNull(ServerLibraryImageFreshness.maxAgeSeconds("public"))
            assertEquals(0, ServerLibraryImageFreshness.maxAgeSeconds("no-cache"))
            assertEquals(0, ServerLibraryImageFreshness.maxAgeSeconds("no-store, max-age=60"))
            assertEquals(60, ServerLibraryImageFreshness.maxAgeSeconds("public, max-age=60"))
            assertEquals(86_400, ServerLibraryImageFreshness.maxAgeSeconds("public, max-age=86400"))
            assertEquals(url, ServerLibraryImageFreshness.displayUrl(url, 0))
            ServerLibraryImageFreshness.note(url, "public, max-age=60", 1_000)
            assertEquals(url, ServerLibraryImageFreshness.displayUrl(url, 1_000))
            assertEquals(url, ServerLibraryImageFreshness.displayUrl(url, 60_999))
            assertEquals("$url#1", ServerLibraryImageFreshness.displayUrl(url, 61_000))
            assertEquals("$url#1", ServerLibraryImageFreshness.displayUrl(url, 200_000))
            ServerLibraryImageFreshness.note("$url#1", "public, max-age=60", 61_000)
            assertEquals("$url#1", ServerLibraryImageFreshness.displayUrl(url, 70_000))
            assertEquals("$url#2", ServerLibraryImageFreshness.displayUrl(url, 121_000))
            assertEquals(url, ServerLibraryImageFreshness.canonicalUrl("$url#2"))
        } finally {
            ServerLibraryImageFreshness.reset()
        }
    }

    @Test
    fun `image requests send the session token only to that server`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).setBody("x"))
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            ServerLibraryImages.use(YarmiplaySession("secret-token", 1, base))
            val image = "$base/yarmiplay/libraries/anime/images/show"
            assertEquals("Bearer secret-token", sessionImageAuthorization(base, "Bearer secret-token", image))
            assertNull(sessionImageAuthorization(base, "Bearer secret-token", "https://cdn.example/avatar.jpg"))
            assertNull(sessionImageAuthorization(base, "Bearer secret-token", "https://media.example:8999/covers/a.jpg"))
            val http = OkHttpClient.Builder().addInterceptor(ServerLibraryImageAuth()).build()
            http.newCall(Request.Builder().url(image).build()).execute().close()
            assertEquals("Bearer secret-token", server.takeRequest().getHeader("Authorization"))

            server.enqueue(MockResponse().setResponseCode(200).setHeader("Cache-Control", "public, max-age=60").setBody("x"))
            val card = "$base/yarmiplay/libraries/films/images/card"
            http.newCall(Request.Builder().url("$card#1").build()).execute().close()
            val cached = server.takeRequest()
            assertEquals("/yarmiplay/libraries/films/images/card", cached.path)
            assertNull(cached.requestUrl?.fragment)
            assertEquals("Bearer secret-token", cached.getHeader("Authorization"))
            val notedAt = System.currentTimeMillis()
            assertEquals(card, ServerLibraryImageFreshness.displayUrl(card, notedAt))
            assertEquals("$card#1", ServerLibraryImageFreshness.displayUrl(card, notedAt + 61_000))
        } finally {
            ServerLibraryImageFreshness.reset()
            ServerLibraryImages.use(null)
            server.shutdown()
        }
    }

    @Test
    fun `live channels use the channels route`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""{"items":[{"id":"n","title":"Noire","kind":"video","live":true}]}"""))
        server.start()
        try {
            val session = YarmiplaySession("secret-token", 1, server.url("/").toString().trimEnd('/'))
            val client = ServerLibraryClient({ session }, OkHttpClient.Builder().followRedirects(false).build())
            val live = client.liveChannels("channels")
            assertEquals("n", live.items.single().id)
            assertTrue(live.items.single().live)
            val request = server.takeRequest()
            assertEquals("/yarmiplay/libraries/channels/live", request.path)
            assertEquals("Bearer secret-token", request.getHeader("Authorization"))
            assertEquals("channels", liveLibraryId("twitch"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `news and always read their own live routes and a missing one is not a card`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""{"items":[{"id":"bulletin","title":"Bulletin","kind":"video","live":true}]}"""))
        server.enqueue(MockResponse().setBody("""{"items":[{"id":"loop","title":"Loop","kind":"video","live":true}]}"""))
        server.start()
        try {
            val session = YarmiplaySession("secret-token", 1, server.url("/").toString().trimEnd('/'))
            val client = ServerLibraryClient({ session }, OkHttpClient.Builder().followRedirects(false).build())
            assertEquals("bulletin", client.liveChannels("news").items.single().id)
            assertEquals("/yarmiplay/libraries/news/live", server.takeRequest().path)
            assertEquals("loop", client.liveChannels("always").items.single().id)
            assertEquals("/yarmiplay/libraries/always/live", server.takeRequest().path)
            val listed = listOf(ServerLibrary("channels", "Channels", false))
            assertEquals(listOf("channels"), listed.map { it.id })
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `relay length comes from the range response`() {
        assertEquals(2048L, relayLength(206, "bytes 0-0/2048", 1))
        assertEquals(2048L, relayLength(200, "bytes 0-0/2048", 2048))
        assertEquals(4096L, relayLength(200, null, 4096))
        assertNull(relayLength(206, "bytes 0-0/*", 1))
        assertNull(relayLength(200, null, 1))
        assertNull(relayLength(416, null, -1))
    }

    @Test
    fun `a failure message is the server's when it sent one`() {
        assertEquals("Not in this room", userMessage("  Not in this room  "))
        assertEquals(SERVER_LIBRARY_ERROR, userMessage("  "))
        assertEquals(SERVER_LIBRARY_ERROR, userMessage(null))
        assertTrue(userMessage("x".repeat(500)).length <= 300)
        val status = parseStatus("""{"status":"failed","message":"Not in this room"}""")
        assertEquals(ServerLibraryState.FAILED, status.state)
        assertEquals("Not in this room", status.message)
        assertEquals(ServerLibraryFile("clip.mkv", "abc123"), parseStatus("""{"status":"ready","file":{"name":"clip.mkv","relay_id":"abc123"}}""").file)
        assertEquals("t1", parseTicket("""{"ticket":"t1"}"""))
    }

    @Test
    fun `requests use the session and the poll follows the ticket`() = runBlocking {
        val server = MockWebServer()
        val seen = CopyOnWriteArrayList<RecordedRequest>()
        val polls = AtomicInteger()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seen += request
                val path = request.path.orEmpty()
                return when {
                    path == "/yarmiplay/libraries" -> json("""[{"id":"films","name":"Films","searchable":true}]""")
                    path.startsWith("/yarmiplay/libraries/films/items/v1/request") && request.method == "POST" -> {
                        assertTrue(request.body.readUtf8().contains(""""mode":"solo""""))
                        MockResponse().setResponseCode(202).setBody("""{"ticket":"t1"}""")
                    }
                    path.startsWith("/yarmiplay/libraries/films/requests/t1") -> {
                        if (polls.getAndIncrement() == 0) json("""{"status":"pending"}""")
                        else json("""{"status":"ready","file":{"name":"clip.mkv","relay_id":"abc123"}}""")
                    }
                    path.startsWith("/yarmiplay/libraries/films/items") -> {
                        assertTrue(path, path.contains("parent=folder%201") || path.contains("q=clip"))
                        json("""{"items":[{"id":"v1","title":"Clip","kind":"video"}],"next_cursor":null}""")
                    }
                    path.startsWith("/yarmiplay/files/abc123") -> MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 0-0/1000").setBody("x")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val session = YarmiplaySession("secret-token", 1, server.url("/").toString().trimEnd('/'))
            val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).build()
            val client = ServerLibraryClient({ session }, http)
            assertEquals(listOf(ServerLibrary("films", "Films", true)), client.libraries())
            val folder = client.items("films", "folder 1", null, null)
            assertEquals("v1", folder.items.single().id)
            val found = client.items("films", null, "clip", null)
            assertEquals("v1", found.items.single().id)

            var time = 0L
            val actions = ServerLibraryActions(client, intervalMs = 1_000, soloTimeoutMs = 10_000, now = { time }, wait = { time += it })
            val ready = actions.play("films", "v1")
            assertEquals(LibraryActionResult.Ready("clip.mkv", "abc123", 1000), ready)
            assertTrue(seen.all { it.getHeader("Authorization") == "Bearer secret-token" })
            assertTrue(seen.none { it.path?.startsWith("http") == true })
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `add to playlist accepts a pending room request and reports a failure`() = runBlocking {
        val api = ScriptedApi()
        var time = 0L
        val actions = ServerLibraryActions(
            api,
            intervalMs = 1_000,
            roomTimeoutMs = 2_000,
            now = { time },
            wait = { time += it },
        )
        api.statuses += ServerLibraryStatus(ServerLibraryState.PENDING)
        api.statuses += ServerLibraryStatus(ServerLibraryState.PENDING)
        api.statuses += ServerLibraryStatus(ServerLibraryState.PENDING)
        assertEquals(LibraryActionResult.Added, actions.addToPlaylist("lib", "item"))
        assertEquals(ServerLibraryMode.ROOM, api.modes.single())

        api.modes.clear()
        api.statuses.clear()
        api.statuses += ServerLibraryStatus(ServerLibraryState.FAILED, message = "Not in this room")
        time = 0
        val failed = actions.addToPlaylist("lib", "item")
        assertEquals(LibraryActionResult.Failed("Not in this room"), failed)
    }

    @Test
    fun `play reports a timeout and stops when cancelled`() = runBlocking {
        val api = ScriptedApi()
        var time = 0L
        val actions = ServerLibraryActions(
            api,
            intervalMs = 1_000,
            soloTimeoutMs = 2_000,
            now = { time },
            wait = { time += it },
        )
        repeat(5) { api.statuses += ServerLibraryStatus(ServerLibraryState.PENDING) }
        assertEquals(LibraryActionResult.Failed(SERVER_LIBRARY_TIMEOUT), actions.play("lib", "item"))
        assertEquals(ServerLibraryMode.SOLO, api.modes.single())

        val preparing = ScriptedApi()
        time = 0
        val longer = ServerLibraryActions(
            preparing,
            intervalMs = 1_000,
            soloTimeoutMs = 2_000,
            workingCapMs = 5_000,
            now = { time },
            wait = { time += it },
        )
        preparing.accepted = ServerLibraryAccepted(
            "ticket",
            parseStatus("""{"ticket":"ticket","status":"pending","phase":"preparing"}"""),
        )
        repeat(4) { preparing.statuses += ServerLibraryStatus(ServerLibraryState.PENDING, working = true) }
        preparing.statuses += ServerLibraryStatus(ServerLibraryState.READY, ServerLibraryFile("clip.mkv", "abc123", 11))
        assertEquals(LibraryActionResult.Ready("clip.mkv", "abc123", 11), longer.play("lib", "item"))
        assertTrue(time > 2_000)

        val parked = ScriptedApi()
        val gate = CompletableDeferred<Unit>()
        parked.hold = gate
        val slow = ServerLibraryActions(parked, intervalMs = 1_000, soloTimeoutMs = 60_000)
        val running = async { slow.play("lib", "item") }
        delay(50)
        assertTrue(parked.polls.get() >= 1)
        running.cancel()
        var cancelled = false
        try {
            running.await()
        } catch (_: CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
        assertFalse(gate.isCompleted)
    }

    @Test
    fun `a redirect is not followed`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "https://other.example/yarmiplay/libraries"))
        server.start()
        try {
            val session = YarmiplaySession("t", 1, server.url("/").toString().trimEnd('/'))
            val client = ServerLibraryClient({ session }, OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).build())
            val failed = runCatching { client.libraries() }.exceptionOrNull()
            assertTrue(failed is ServerLibraryException)
            assertEquals(SERVER_LIBRARY_ERROR, failed?.message)
            assertEquals(1, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `a preparing status keeps waiting and a named file can play before ready`() {
        val preparing = parseStatus("""{"status":"preparing","message":"Fetching","progress":0.4}""")
        assertEquals(ServerLibraryState.PENDING, preparing.state)
        assertEquals("Fetching", preparing.message)
        assertEquals(0.4f, preparing.fraction!!, 0.001f)
        assertTrue(preparing.working)
        assertEquals(0.4f, parseStatus("""{"status":"preparing","percent":40}""").fraction!!, 0.001f)
        val queued = parseStatus("""{"status":"queued"}""")
        assertEquals(ServerLibraryState.PENDING, queued.state)
        assertTrue(queued.working)
        val phased = parseStatus("""{"status":"pending","phase":"preparing"}""")
        assertEquals(ServerLibraryState.PENDING, phased.state)
        assertTrue(phased.working)
        assertFalse(parseStatus("""{"status":"pending"}""").working)
        assertFalse(parseStatus("""{"status":"ready","phase":"preparing","file":{"name":"a.mkv","relay_id":"abc123"}}""").working)
        val accepted = parseAccepted("""{"ticket":"t1","status":"pending","phase":"preparing"}""", "http://media.example:8999")
        assertEquals("t1", accepted.ticket)
        assertEquals(ServerLibraryState.PENDING, accepted.status?.state)
        assertTrue(accepted.status?.working == true)
        val refused = parseAccepted("""{"ticket":"t2","status":"failed","message":"Not allowed"}""", "http://media.example:8999")
        assertEquals(ServerLibraryState.FAILED, refused.status?.state)
        assertEquals("Not allowed", refused.status?.message)
        assertEquals("Getting it ready… 40%", libraryWaitLabel(LibraryProgress(SERVER_LIBRARY_PREPARING, 0.4f)))

        val base = "http://media.example:8999"
        val sized = parseStatus("""{"status":"ready","file":{"name":"a.mkv","relay_id":"abc123","size_bytes":99}}""", base)
        assertEquals(99L, sized.file?.sizeBytes)
        val fromUrl = parseStatus("""{"status":"ready","stream_url":"$base/yarmiplay/files/abc123?name=clip.mkv"}""", base)
        assertEquals("abc123", fromUrl.file?.relayId)
        assertEquals("clip.mkv", fromUrl.file?.name)
        assertNull(parseStatus("""{"status":"pending","url":"https://evil.example/yarmiplay/files/abc123"}""", base).file)
    }

    @Test
    fun `play uses a length the server already sent and retries a dropped request`() = runBlocking {
        val api = ScriptedApi()
        api.statuses += ServerLibraryStatus(ServerLibraryState.READY, ServerLibraryFile("clip.mkv", "abc123", 42))
        var time = 0L
        val actions = ServerLibraryActions(api, intervalMs = 1_000, soloTimeoutMs = 10_000, now = { time }, wait = { time += it })
        assertEquals(LibraryActionResult.Ready("clip.mkv", "abc123", 42), actions.play("lib", "item"))
        assertEquals(0, api.sizeCalls.get())

        api.modes.clear()
        api.statuses.clear()
        api.requestFailures = 2
        api.statuses += ServerLibraryStatus(ServerLibraryState.READY, ServerLibraryFile("clip.mkv", "abc123", 8))
        assertEquals(LibraryActionResult.Ready("clip.mkv", "abc123", 8), actions.play("lib", "item"))
        assertEquals(3, api.modes.size)

        api.modes.clear()
        api.statuses.clear()
        api.statuses += ServerLibraryStatus(ServerLibraryState.FAILED, message = "Not allowed")
        assertEquals(LibraryActionResult.Failed("Not allowed"), actions.play("lib", "item"))
        assertEquals(1, api.modes.size)

        api.modes.clear()
        api.statuses.clear()
        val pollsBeforeReady = api.polls.get()
        api.accepted = ServerLibraryAccepted(null, ServerLibraryStatus(ServerLibraryState.READY, ServerLibraryFile("clip.mkv", "abc123", 15)))
        assertEquals(LibraryActionResult.Ready("clip.mkv", "abc123", 15), actions.play("lib", "item"))
        assertEquals(pollsBeforeReady, api.polls.get())

        api.modes.clear()
        api.accepted = ServerLibraryAccepted("ticket")
        api.statuses += ServerLibraryStatus(
            ServerLibraryState.PENDING,
            ServerLibraryFile("clip.mkv", "abc123", 7),
            message = "Fetching",
            fraction = 0.4f,
            working = true,
        )
        val seen = mutableListOf<LibraryProgress>()
        assertEquals(LibraryActionResult.Ready("clip.mkv", "abc123", 7), actions.play("lib", "item") { seen += it })
        val starting = seen.last()
        assertEquals(SERVER_LIBRARY_STARTING, starting.message)
        assertEquals(0.4f, starting.fraction ?: -1f, 0.001f)
    }

    @Test
    fun `play joins a warm request and the next episode is the first one not played`() = runBlocking {
        val api = ScriptedApi()
        val gate = CompletableDeferred<Unit>()
        api.hold = gate
        api.statuses += ServerLibraryStatus(ServerLibraryState.READY, ServerLibraryFile("clip.mkv", "abc123", 42))
        val actions = ServerLibraryActions(api, intervalMs = 10, soloTimeoutMs = 5_000)
        val prep = ServerLibraryPrep(actions, this)
        prep.warm("anime", "ep6")
        var spins = 0
        while (api.polls.get() < 1 && spins < 50) {
            delay(10)
            spins++
        }
        assertEquals(1, api.modes.size)
        val playing = async { prep.play("anime", "ep6") {} }
        delay(20)
        assertEquals(1, api.modes.size)
        gate.complete(Unit)
        assertEquals(LibraryActionResult.Ready("clip.mkv", "abc123", 42), playing.await())

        val played = ServerLibraryItem("ep5", "Five", null, null, ServerLibraryKind.VIDEO, null, episodeNumber = 5, played = true)
        val next = ServerLibraryItem("ep6", "Six", null, null, ServerLibraryKind.VIDEO, null, episodeNumber = 6, played = false)
        assertEquals("ep6", nextEpisodeToWarm(listOf(played, next))?.id)
        assertNull(nextEpisodeToWarm(listOf(played.copy(id = "ep5", played = true))))
    }

    @Test
    fun `library calls do not share the poster connection queue`() {
        val http = serverLibraryHttpClient()
        assertTrue(http.retryOnConnectionFailure)
        assertEquals(45_000, http.callTimeoutMillis)
        assertEquals(30_000, http.readTimeoutMillis)
        assertTrue(http.dispatcher !== com.yarmiplaytv.media.SharedHttp.base.dispatcher)
        assertTrue(http.connectionPool === com.yarmiplaytv.media.SharedHttp.base.connectionPool)
        assertTrue(serverLibraryHttpClient().dispatcher === http.dispatcher)
    }

    private fun json(body: String) = MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(body)

    private class ScriptedApi : ServerLibraryApi {
        val modes = mutableListOf<ServerLibraryMode>()
        val statuses = ArrayDeque<ServerLibraryStatus>()
        val polls = AtomicInteger()
        var hold: CompletableDeferred<Unit>? = null

        override suspend fun libraries(): List<ServerLibrary> = emptyList()
        override suspend fun items(libraryId: String, parentId: String?, query: String?, cursor: String?) = ServerLibraryPage(emptyList(), null)
        var requestFailures = 0
        var statusHandler: (() -> ServerLibraryStatus)? = null

        override suspend fun request(libraryId: String, itemId: String, mode: ServerLibraryMode): ServerLibraryAccepted {
            modes += mode
            if (requestFailures > 0) {
                requestFailures--
                throw ServerLibraryException(SERVER_LIBRARY_UNAVAILABLE)
            }
            return accepted
        }
        var accepted: ServerLibraryAccepted = ServerLibraryAccepted("ticket")

        override suspend fun status(libraryId: String, ticket: String): ServerLibraryStatus {
            polls.incrementAndGet()
            hold?.await()
            statusHandler?.let { return it() }
            return if (statuses.isEmpty()) ServerLibraryStatus(ServerLibraryState.PENDING) else statuses.removeFirst()
        }
        val sizeCalls = AtomicInteger()
        override suspend fun relaySize(relayId: String): Long {
            sizeCalls.incrementAndGet()
            return 10L
        }
        override suspend fun liveChannels(libraryId: String) = ServerLibraryPage(emptyList(), null)
    }

    private class RecordingLibrary : ServerLibraryApi {
        val searches = mutableListOf<String>()
        val itemQueries = mutableListOf<String?>()
        val parents = mutableListOf<String?>()
        val cursors = mutableListOf<String?>()
        private fun row(id: String) = ServerLibraryItem(id, id, null, null, ServerLibraryKind.VIDEO, null)

        override suspend fun libraries() = emptyList<ServerLibrary>()
        val limits = mutableListOf<Int?>()
        val searchParents = mutableListOf<String?>()
        val searchCursors = mutableListOf<String?>()
        val searchLimits = mutableListOf<Int?>()

        override suspend fun items(libraryId: String, parentId: String?, query: String?, cursor: String?): ServerLibraryPage =
            items(libraryId, parentId, query, cursor, null)

        override suspend fun items(libraryId: String, parentId: String?, query: String?, cursor: String?, limit: Int?): ServerLibraryPage {
            itemQueries += query
            parents += parentId
            cursors += cursor
            limits += limit
            return ServerLibraryPage(listOf(row(if (query == null) "starter" else "page")), null)
        }
        override suspend fun search(
            libraryId: String,
            query: String,
            parentId: String?,
            cursor: String?,
            limit: Int?,
        ): ServerLibraryPage {
            searches += query
            searchParents += parentId
            searchCursors += cursor
            searchLimits += limit
            return ServerLibraryPage(listOf(row("hit")), "next", 12)
        }
        override suspend fun request(libraryId: String, itemId: String, mode: ServerLibraryMode) = ServerLibraryAccepted("t")
        override suspend fun status(libraryId: String, ticket: String) = ServerLibraryStatus(ServerLibraryState.PENDING)
        override suspend fun relaySize(relayId: String) = 1L
        override suspend fun liveChannels(libraryId: String) = ServerLibraryPage(emptyList(), null)
    }
}
