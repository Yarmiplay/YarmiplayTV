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
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.yarmiplaytv.AppContainer
import com.yarmiplaytv.DeviceKind
import com.yarmiplaytv.data.desktopSettingsStore
import com.yarmiplaytv.libraries.MalListStatus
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
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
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
import kotlinx.coroutines.cancelAndJoin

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
        if (::app.isInitialized) runBlocking { app.scope.coroutineContext.job.cancelAndJoin() }
        if (::storeScope.isInitialized) runBlocking { storeScope.coroutineContext.job.cancelAndJoin() }
        runCatching { Dispatchers.resetMain() }
        if (::main.isInitialized) main.close()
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
    fun `channels show who is live`() = runDesktopComposeUiTest {
        show(Screen.ServerLibraries("channels", "Channels", style = ServerLibraryStyle.CHANNELS))
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Live now").fetchSemanticsNodes().isNotEmpty() }
        shown("Ranked games")
        shown("Chess")
        shown("LIVE")
        shown("Offline")
        shot("channels")
    }

    /** The continue-watching row and the grid both carry the same chip, so more than one node is expected. */
    private fun androidx.compose.ui.test.ComposeUiTest.shown(text: String) {
        onAllNodesWithText(text, substring = true)[0].assertIsDisplayed()
    }

    private fun androidx.compose.ui.test.ComposeUiTest.show(
        screen: Screen.ServerLibraries,
        kind: DeviceKind = DeviceKind.DESKTOP,
        api: ServerLibraryApi = SampleLibraries,
    ): Navigator {
        val lifecycle = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        }
        val nav = Navigator(mutableStateListOf(screen))
        setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycle) {
                MobileTheme(appPalette(app)) {
                    Surface(Modifier.size(1280.dp, 800.dp), color = AppColors.Background, contentColor = AppColors.OnSurface) {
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
