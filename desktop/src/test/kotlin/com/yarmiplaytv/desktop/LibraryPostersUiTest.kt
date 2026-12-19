package com.yarmiplaytv.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.yarmiplaytv.AppContainer
import com.yarmiplaytv.DeviceKind
import com.yarmiplaytv.data.desktopSettingsStore
import com.yarmiplaytv.libraries.MalListStatus
import com.yarmiplaytv.libraries.SERVER_LIBRARY_NOT_FOUND
import com.yarmiplaytv.libraries.ServerLibraryException
import com.yarmiplaytv.libraries.ServerLibrary
import com.yarmiplaytv.libraries.ServerLibraryAccepted
import com.yarmiplaytv.libraries.ServerLibraryApi
import com.yarmiplaytv.libraries.ServerLibraryFile
import com.yarmiplaytv.libraries.ServerLibraryItem
import com.yarmiplaytv.libraries.ServerLibraryKind
import com.yarmiplaytv.libraries.ServerLibraryMode
import com.yarmiplaytv.libraries.ServerLibraryPage
import com.yarmiplaytv.libraries.ServerLibraryState
import com.yarmiplaytv.libraries.ServerLibraryStatus
import com.yarmiplaytv.libraries.ServerLibraryStyle
import com.yarmiplaytv.local.FileLocalLibrary
import com.yarmiplaytv.ui.mobile.MobileTheme
import com.yarmiplaytv.ui.mobile.ServerLibrariesScreen
import com.yarmiplaytv.ui.mobile.appPalette
import com.yarmiplaytv.ui.theme.AppColors
import com.yarmiplaytv.ui.nav.Navigator
import com.yarmiplaytv.ui.nav.Screen
import java.io.File
import javax.imageio.ImageIO
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.Executors
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher

/**
 * Anime and Channels on the desktop, which shares the phone grid. The numbers and the live row are the server's.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class LibraryPostersUiTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var main: ExecutorCoroutineDispatcher
    private lateinit var storeScope: CoroutineScope
    private lateinit var app: AppContainer

    @Before
    fun setUp() {
        main = Executors.newSingleThreadExecutor { Thread(it, "library-posters") }.asCoroutineDispatcher()
        Dispatchers.setMain(main)
        storeScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val store = desktopSettingsStore(tmp.newFolder(), storeScope)
        app = AppContainer(
            settingsStore = store,
            deviceName = "desk",
            appVersion = "3.5.0",
            createPlayer = { IdlePlayer() },
            createLocalLibrary = { settings, scope, folders -> FileLocalLibrary(settings, scope, folders, watchForChanges = false) },
        ).also { it.deviceKind = DeviceKind.DESKTOP }
    }

    @After
    fun tearDown() {
        releaseDesktopTestMain(
            main = if (::main.isInitialized) main else null,
            scopes = listOfNotNull(
                if (::app.isInitialized) app.scope else null,
                if (::storeScope.isInitialized) storeScope else null,
            ),
        )
    }

    @Test
    fun `anime shows list progress and a watched episode opens play`() = runDesktopComposeUiTest {
        show(Screen.ServerLibraries("anime", "Anime", searchable = true, style = ServerLibraryStyle.ANIME))
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Frieren").fetchSemanticsNodes().isNotEmpty() }
        shown("Continue watching")
        shown("Watching")
        shown("5/12")
        shown("8/10")
        shown("Completed")
        val search = onNodeWithTag("library_search").fetchSemanticsNode().boundsInRoot
        assertTrue("search field stays short (${search.height} x ${search.width})", search.height * 6 < search.width)
        val title = onNodeWithText("Anime").fetchSemanticsNode().boundsInRoot
        val searchMid = (search.top + search.bottom) / 2f
        val titleMid = (title.top + title.bottom) / 2f
        assertTrue("search lines up with the title ($searchMid vs $titleMid)", kotlin.math.abs(searchMid - titleMid) < 16f)
        shot("anime-library")

        show(
            Screen.ServerLibraries(
                "anime",
                "Frieren",
                parentId = "frieren",
                style = ServerLibraryStyle.ANIME,
                overview = "An elf and her party.",
                year = 2023,
            ),
        )
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("The Elf").fetchSemanticsNodes().isNotEmpty() }
        shown("2023")
        shown("An elf and her party.")
        shown("Watched")
        shot("anime-series")
        onNodeWithTag("library_search_scope").assertDoesNotExist()
        onNodeWithTag("library_card_ep5").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("library_play").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("library_play").assertIsDisplayed()
        assertTrue(onAllNodesWithText("Add to room playlist").fetchSemanticsNodes().isEmpty())
        shot("anime-actions")
    }

    @Test
    fun `continue watching fills from the watching list folder on phone and desktop`() = runDesktopComposeUiTest {
        for (kind in listOf(DeviceKind.DESKTOP, DeviceKind.PHONE)) {
            val nav = show(
                Screen.ServerLibraries("anime", "Shows", searchable = true, style = ServerLibraryStyle.ANIME),
                kind,
                GroupedLibraries,
            )
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Continue watching").fetchSemanticsNodes().isNotEmpty() }
            shown("Delta")
            shown("Plan to Watch")
            shown("Followed")
            val delta = onNodeWithTag("library_continue_card_s4").fetchSemanticsNode().boundsInRoot.left
            val fresh = onNodeWithTag("library_continue_card_s1").fetchSemanticsNode().boundsInRoot.left
            assertTrue("in-progress card comes first on $kind", delta < fresh)
            onNodeWithTag("library_card_list:plan_to_watch").assertIsDisplayed()
            onNodeWithTag("library_continue_card_s4").performClick()
            val opened = nav.current as Screen.ServerLibraries
            assertEquals("s4", opened.parentId)
            assertEquals("Delta", opened.libraryName)
        }
    }

    @Test
    fun `a 24-7 library is a wrapping section per category and an older list stays flat`() = runDesktopComposeUiTest {
        for (kind in listOf(DeviceKind.DESKTOP, DeviceKind.PHONE)) {
            show(Screen.ServerLibraries("always", "24/7", style = ServerLibraryStyle.CHANNELS), kind, CategorizedChannels, height = 900.dp)
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Match Day").fetchSemanticsNodes().isNotEmpty() }
            shown("Sports")
            val scroller = if (kind == DeviceKind.DESKTOP) "library_posters" else "library_categories"
            val first = onNodeWithTag("library_category_sports_card_match").fetchSemanticsNode().boundsInRoot
            val beside = onNodeWithTag("library_category_sports_card_s1").fetchSemanticsNode().boundsInRoot
            val header = onNodeWithTag("library_category_sports").fetchSemanticsNode().boundsInRoot.top
            assertTrue("the category header sits above its channels on $kind", header < first.top)
            assertTrue("channels in a category sit beside each other on $kind", kotlin.math.abs(first.top - beside.top) < 2f && beside.left > first.left)
            onNodeWithTag(scroller).performScrollToNode(hasTestTag("library_category_sports_card_s10"))
            val tail = listOf("s6", "s7", "s8", "s9", "s10").mapNotNull { id ->
                onAllNodesWithTag("library_category_sports_card_$id").fetchSemanticsNodes().firstOrNull()?.boundsInRoot
            }
            val lowestTop = tail.maxOf { it.top }
            val wrappedLeft = tail.filter { kotlin.math.abs(it.top - lowestTop) < 2f }.minOf { it.left }
            assertTrue("a full category wraps onto the next line on $kind", lowestTop > first.top + 20f)
            assertTrue("the wrapped line starts at the same edge on $kind", kotlin.math.abs(wrappedLeft - first.left) < 8f)
            onNodeWithTag(scroller).performScrollToNode(hasTestTag("library_category_news"))
            shown("News")
            onNodeWithTag("library_category_news_card_euro").assertIsDisplayed()
            onNodeWithTag(scroller).performScrollToNode(hasTestTag("library_category_other"))
            shown("Other")
            onNodeWithTag("library_category_other_card_plain").assertIsDisplayed()
        }
        show(Screen.ServerLibraries("channels", "Channels", style = ServerLibraryStyle.CHANNELS))
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Live now").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(onAllNodesWithTag("library_category_news").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `channels show who is live`() = runDesktopComposeUiTest {
        show(Screen.ServerLibraries("channels", "Channels", style = ServerLibraryStyle.CHANNELS))
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Live now").fetchSemanticsNodes().isNotEmpty() }
        shown("Ranked games")
        shown("Chess")
        shown("LIVE")
        shown("Offline")
        shot("channels")
    }

    @Test
    fun `a searchable list shows the server hint and a song's title artist duration and art`() = runDesktopComposeUiTest {
        val song = ServerLibraryItem(
            id = "ydQw4w9WgXcQ",
            title = "Never Gonna Give You Up",
            subtitle = "Rick Astley",
            imageUrl = "http://127.0.0.1/art.jpg",
            kind = ServerLibraryKind.VIDEO,
            durationSeconds = 213.0,
            audioOnly = true,
        )
        val api = object : ServerLibraryApi {
            override suspend fun libraries() = emptyList<ServerLibrary>()
            override suspend fun items(libraryId: String, parentId: String?, query: String?, cursor: String?) =
                ServerLibraryPage(listOf(song), null)
            override suspend fun search(libraryId: String, query: String, parentId: String?, cursor: String?, limit: Int?) = when (query) {
                "zzz" -> ServerLibraryPage(emptyList(), null)
                "off" -> throw ServerLibraryException(SERVER_LIBRARY_NOT_FOUND, 404)
                else -> ServerLibraryPage(listOf(song.copy(id = "found", title = "Found")), null)
            }
            override suspend fun liveChannels(libraryId: String) = ServerLibraryPage(emptyList(), null)
            override suspend fun request(libraryId: String, itemId: String, mode: ServerLibraryMode) =
                ServerLibraryAccepted("ticket", ServerLibraryStatus(ServerLibraryState.READY, ServerLibraryFile("song.ts", "abc123", 1_000)))
            override suspend fun status(libraryId: String, ticket: String) =
                ServerLibraryStatus(ServerLibraryState.READY, ServerLibraryFile("song.ts", "abc123", 1_000))
            override suspend fun relaySize(relayId: String) = 1L
        }
        for (kind in listOf(DeviceKind.DESKTOP, DeviceKind.PHONE)) {
            show(
                Screen.ServerLibraries(
                    "songs",
                    "Songs",
                    searchable = true,
                    style = ServerLibraryStyle.LIST,
                    audioOnly = true,
                    searchPlaceholder = "Search for a song or artist",
                ),
                kind,
                api,
            )
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Never Gonna Give You Up").fetchSemanticsNodes().isNotEmpty() }
            shown("Search for a song or artist")
            shown("Rick Astley · 3 min")
            onNodeWithTag("library_art_ydQw4w9WgXcQ", useUnmergedTree = true).assertIsDisplayed()
        }
        show(
            Screen.ServerLibraries(
                "songs",
                "Songs",
                searchable = true,
                style = ServerLibraryStyle.LIST,
                audioOnly = true,
                searchPlaceholder = "Search for a song or artist",
            ),
            DeviceKind.DESKTOP,
            api,
        )
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("library_row_ydQw4w9WgXcQ").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("library_row_ydQw4w9WgXcQ").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("library_play").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("library_actions_close").performClick()
        onNodeWithTag("library_search").performTextReplacement("zzz")
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("No results").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("library_search").performTextReplacement("off")
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(SERVER_LIBRARY_NOT_FOUND).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `folder search scope sits with the search field on desktop, phone and tablet`() = runDesktopComposeUiTest {
        val folder = Screen.ServerLibraries(
            "anime",
            "Plan to Watch",
            parentId = "plan",
            searchable = true,
            style = ServerLibraryStyle.ANIME,
            searchPlaceholder = "Search shows",
        )
        show(folder, DeviceKind.DESKTOP, width = 1280.dp)
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("The Elf").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("library_search").assertIsDisplayed()
        onNodeWithTag("library_search_scope").assertIsDisplayed()
        onNodeWithTag("library_search_scope_folder").assertIsSelected()
        val search = onNodeWithTag("library_search").fetchSemanticsNode().boundsInRoot
        val scope = onNodeWithTag("library_search_scope").fetchSemanticsNode().boundsInRoot
        val title = onNodeWithText("Plan to Watch").fetchSemanticsNode().boundsInRoot
        val searchMid = (search.top + search.bottom) / 2f
        val scopeMid = (scope.top + scope.bottom) / 2f
        assertTrue("desktop scope lines up with the search field ($scopeMid vs $searchMid)", kotlin.math.abs(scopeMid - searchMid) < 8f)
        assertTrue("desktop scope sits immediately left of search (${scope.right} vs ${search.left})", scope.right <= search.left + 1f && search.left - scope.right < 24f)
        assertTrue("desktop scope is grouped with search, not the title", scope.left > title.right)
        onNodeWithTag("library_search_scope_library").performClick()
        onNodeWithTag("library_search_scope_library").assertIsSelected()
        shot("desktop-folder-search-scope")

        show(folder, DeviceKind.DESKTOP, width = 552.dp)
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("library_search_scope").fetchSemanticsNodes().isNotEmpty() }
        val narrowSearch = onNodeWithTag("library_search").fetchSemanticsNode().boundsInRoot
        val narrowScope = onNodeWithTag("library_search_scope").fetchSemanticsNode().boundsInRoot
        val narrowRoot = onRoot().fetchSemanticsNode().boundsInRoot
        assertTrue("narrow desktop search stays on screen", narrowSearch.right <= narrowRoot.right + 1f && narrowSearch.left >= 0f)
        assertTrue("narrow desktop scope stays on screen", narrowScope.right <= narrowRoot.right + 1f && narrowScope.left >= 0f)
        assertTrue("narrow desktop scope sits under search", narrowScope.top >= narrowSearch.bottom - 1f)
        assertTrue("narrow desktop scope shares the search field's right edge", kotlin.math.abs(narrowScope.right - narrowSearch.right) < 8f)
        onNodeWithText("This folder").assertIsDisplayed()
        onNodeWithText("Whole library").assertIsDisplayed()

        for (kind in listOf(DeviceKind.PHONE, DeviceKind.TABLET)) {
            val width = if (kind == DeviceKind.PHONE) 420.dp else 1200.dp
            show(folder, kind, width = width)
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("library_search").fetchSemanticsNodes().isNotEmpty() }
            val phoneSearch = onNodeWithTag("library_search").fetchSemanticsNode().boundsInRoot
            val phoneScope = onNodeWithTag("library_search_scope").fetchSemanticsNode().boundsInRoot
            val root = onRoot().fetchSemanticsNode().boundsInRoot
            assertTrue("$kind scope sits under search", phoneScope.top >= phoneSearch.bottom - 1f)
            assertTrue("$kind scope stays on screen", phoneScope.left >= 0f && phoneScope.right <= root.right + 1f)
            onNodeWithText("This folder").assertIsDisplayed()
            onNodeWithText("Whole library").assertIsDisplayed()
        }
        shot("phone-folder-search-scope")
    }

    @Test
    fun `a library that is off shows that it is unavailable`() = runDesktopComposeUiTest {
        val off = object : ServerLibraryApi {
            override suspend fun libraries() = emptyList<ServerLibrary>()
            override suspend fun items(libraryId: String, parentId: String?, query: String?, cursor: String?): ServerLibraryPage =
                throw ServerLibraryException(SERVER_LIBRARY_NOT_FOUND, 404)
            override suspend fun liveChannels(libraryId: String) = ServerLibraryPage(emptyList(), null)
            override suspend fun request(libraryId: String, itemId: String, mode: ServerLibraryMode) = ServerLibraryAccepted("t")
            override suspend fun status(libraryId: String, ticket: String) = ServerLibraryStatus(ServerLibraryState.PENDING)
            override suspend fun relaySize(relayId: String) = 1L
        }
        show(Screen.ServerLibraries("songs", "Songs", searchable = true, style = ServerLibraryStyle.LIST), api = off)
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(SERVER_LIBRARY_NOT_FOUND).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("library_retry").assertIsDisplayed()
    }

    /** The continue-watching row and the grid both carry the same chip, so more than one node is expected. */
    private fun androidx.compose.ui.test.ComposeUiTest.shown(text: String) {
        onAllNodesWithText(text, substring = true)[0].assertIsDisplayed()
    }

    private fun androidx.compose.ui.test.ComposeUiTest.show(
        screen: Screen.ServerLibraries,
        kind: DeviceKind = DeviceKind.DESKTOP,
        api: ServerLibraryApi = SampleLibraries,
        height: Dp = 800.dp,
        width: Dp = 1280.dp,
    ): Navigator {
        val lifecycle = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        }
        val nav = Navigator(mutableStateListOf(screen))
        setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycle) {
                MobileTheme(appPalette(app)) {
                    Surface(Modifier.size(width, height), color = AppColors.Background, contentColor = AppColors.OnSurface) {
                        Box(Modifier.fillMaxSize()) {
                            ServerLibrariesScreen(app, nav, screen, kind, api)
                        }
                    }
                }
            }
        }
        return nav
    }

    private fun androidx.compose.ui.test.ComposeUiTest.shot(name: String) {
        val roots = onAllNodes(isRoot())
        val top = roots[roots.fetchSemanticsNodes().lastIndex]
        val image = top.captureToImage().toAwtImage()
        // The artifact directory exists on the agent machine. CI runners do not have it, and a failed
        // write must not fail the test.
        for (dir in listOf(File("build/library-poster-shots"), File("/opt/cursor/artifacts"))) {
            runCatching {
                dir.mkdirs()
                ImageIO.write(image, "png", File(dir, "$name.png"))
            }
        }
    }
}

private object SampleLibraries : ServerLibraryApi {
    private val frieren = ServerLibraryItem(
        id = "frieren",
        title = "Frieren",
        subtitle = null,
        imageUrl = null,
        kind = ServerLibraryKind.FOLDER,
        durationSeconds = null,
        malStatus = MalListStatus.WATCHING,
        malEpisodesWatched = 5,
        malScore = 8,
        episodeCount = 12,
        overview = "An elf and her party.",
        year = 2023,
    )
    private val finished = ServerLibraryItem(
        id = "done",
        title = "Finished Show",
        subtitle = null,
        imageUrl = null,
        kind = ServerLibraryKind.FOLDER,
        durationSeconds = null,
        malStatus = MalListStatus.COMPLETED,
        malEpisodesWatched = 12,
        malScore = 10,
        episodeCount = 12,
        year = 2020,
    )

    override suspend fun libraries() = listOf(ServerLibrary("anime", "Anime", true), ServerLibrary("channels", "Channels", false))

    override suspend fun items(libraryId: String, parentId: String?, query: String?, cursor: String?) = when {
        libraryId == "anime" && parentId == null -> ServerLibraryPage(listOf(frieren, finished), null)
        libraryId == "anime" -> ServerLibraryPage(
            listOf(
                ServerLibraryItem("ep5", "The Elf", null, null, ServerLibraryKind.VIDEO, 1440.0, episodeNumber = 5, played = true),
                ServerLibraryItem("ep6", "The Next", null, null, ServerLibraryKind.VIDEO, 1440.0, episodeNumber = 6, played = false),
            ),
            null,
        )
        else -> ServerLibraryPage(
            listOf(
                ServerLibraryItem("noire", "Noire", null, null, ServerLibraryKind.VIDEO, null, live = true, liveTitle = "Ranked games", liveGame = "Chess"),
                ServerLibraryItem("offline", "Offline", null, null, ServerLibraryKind.VIDEO, null, live = false),
            ),
            null,
        )
    }

    override suspend fun liveChannels(libraryId: String) = ServerLibraryPage(
        listOf(ServerLibraryItem("noire", "Noire", null, null, ServerLibraryKind.VIDEO, null, live = true, liveTitle = "Ranked games", liveGame = "Chess")),
        null,
    )

    override suspend fun request(libraryId: String, itemId: String, mode: ServerLibraryMode) =
        ServerLibraryAccepted("ticket", ServerLibraryStatus(ServerLibraryState.READY, ServerLibraryFile("episode.mkv", "abc123", 1_000)))
    override suspend fun status(libraryId: String, ticket: String) =
        ServerLibraryStatus(ServerLibraryState.READY, ServerLibraryFile("episode.mkv", "abc123", 1_000))
    override suspend fun relaySize(relayId: String) = 1L
}

/** 24/7 folders with the categories a current server sends, plus one channel that has none. */
private object CategorizedChannels : ServerLibraryApi {
    private fun channel(id: String, title: String, category: String?) = ServerLibraryItem(
        id = id,
        title = title,
        subtitle = "Live",
        imageUrl = null,
        kind = ServerLibraryKind.FOLDER,
        durationSeconds = null,
        live = true,
        category = category,
    )

    override suspend fun libraries() = listOf(ServerLibrary("always", "24/7", false))
    override suspend fun items(libraryId: String, parentId: String?, query: String?, cursor: String?) = ServerLibraryPage(
        listOf(
            channel("match", "Match Day", "Sports"),
        ) + (1..10).map { channel("s$it", "Sports $it", "Sports") } + listOf(
            channel("euro", "Euronews", "News"),
            channel("plain", "Community", null),
        ),
        null,
    )
    override suspend fun liveChannels(libraryId: String) = ServerLibraryPage(
        listOf(channel("euro", "Euronews", "News")),
        null,
    )
    override suspend fun request(libraryId: String, itemId: String, mode: ServerLibraryMode) =
        ServerLibraryAccepted("ticket", ServerLibraryStatus(ServerLibraryState.READY, ServerLibraryFile("live.mkv", "abc123", 1_000)))
    override suspend fun status(libraryId: String, ticket: String) =
        ServerLibraryStatus(ServerLibraryState.READY, ServerLibraryFile("live.mkv", "abc123", 1_000))
    override suspend fun relaySize(relayId: String) = 1L
}

/** Root is one folder per list. The watching series live under `list:watching`, newest update first. */
private object GroupedLibraries : ServerLibraryApi {
    private fun folder(id: String, title: String) = ServerLibraryItem(
        id = id,
        title = title,
        subtitle = "1 show",
        imageUrl = null,
        kind = ServerLibraryKind.FOLDER,
        durationSeconds = null,
    )

    private val started = ServerLibraryItem(
        id = "s4",
        title = "Delta",
        subtitle = null,
        imageUrl = null,
        kind = ServerLibraryKind.FOLDER,
        durationSeconds = null,
        malStatus = MalListStatus.WATCHING,
        malEpisodesWatched = 3,
        malScore = 8,
        episodeCount = 12,
    )
    private val fresh = ServerLibraryItem(
        id = "s1",
        title = "New",
        subtitle = null,
        imageUrl = null,
        kind = ServerLibraryKind.FOLDER,
        durationSeconds = null,
        malStatus = MalListStatus.WATCHING,
        malEpisodesWatched = 0,
        episodeCount = 12,
    )

    override suspend fun libraries() = emptyList<ServerLibrary>()

    override suspend fun items(libraryId: String, parentId: String?, query: String?, cursor: String?) = when (parentId) {
        null, "" -> ServerLibraryPage(
            listOf(
                folder("list:watching", "Watching").copy(subtitle = "2 shows"),
                folder("list:plan_to_watch", "Plan to Watch"),
                folder("list:followed", "Followed"),
            ),
            null,
        )
        "list:watching" -> ServerLibraryPage(listOf(fresh, started), null)
        else -> ServerLibraryPage(emptyList(), null)
    }

    override suspend fun liveChannels(libraryId: String) = ServerLibraryPage(emptyList(), null)
    override suspend fun request(libraryId: String, itemId: String, mode: ServerLibraryMode) =
        ServerLibraryAccepted("ticket", ServerLibraryStatus(ServerLibraryState.READY, ServerLibraryFile("episode.mkv", "abc123", 1_000)))
    override suspend fun status(libraryId: String, ticket: String) =
        ServerLibraryStatus(ServerLibraryState.READY, ServerLibraryFile("episode.mkv", "abc123", 1_000))
    override suspend fun relaySize(relayId: String) = 1L
}
