package com.yarmiplaytv.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.yarmiplaytv.AppContainer
import com.yarmiplaytv.DeviceKind
import com.yarmiplaytv.data.desktopSettingsStore
import com.yarmiplaytv.local.FileLocalLibrary
import com.yarmiplaytv.media.MediaItem
import com.yarmiplaytv.media.MediaItemType
import com.yarmiplaytv.media.MediaSource
import com.yarmiplaytv.media.PlayableMedia
import com.yarmiplaytv.media.ResolveResult
import com.yarmiplaytv.ui.mobile.DesktopHomeScreen
import com.yarmiplaytv.ui.mobile.DesktopServerLibraryRow
import com.yarmiplaytv.ui.mobile.HomeLibraryPosterRow
import com.yarmiplaytv.ui.mobile.MobileRoot
import com.yarmiplaytv.ui.mobile.MobileTheme
import com.yarmiplaytv.ui.mobile.appPalette
import com.yarmiplaytv.ui.nav.Navigator
import com.yarmiplaytv.ui.nav.Screen
import com.yarmiplaytv.ui.shared.HomeLibraryCard
import com.yarmiplaytv.ui.shared.HomeLibraryIcon
import java.io.File
import javax.imageio.ImageIO
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.Executors

/**
 * Search leaves the section tabs for a button beside Exit, and Library takes its place.
 * Phones, tablets, and desktop keep Jellyfin libraries off Home. The Library tab is where they are browsed.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class LibraryNavUiTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var main: ExecutorCoroutineDispatcher
    private lateinit var storeScope: CoroutineScope
    private lateinit var app: AppContainer

    @Before
    fun setUp() {
        main = Executors.newSingleThreadExecutor { Thread(it, "main") }.asCoroutineDispatcher()
        Dispatchers.setMain(main)
        storeScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        app = AppContainer(
            settingsStore = desktopSettingsStore(tmp.newFolder(), storeScope),
            deviceName = "desk",
            appVersion = "test",
            createPlayer = { IdlePlayer() },
            createLocalLibrary = { s, scope, folders -> FileLocalLibrary(s, scope, folders, watchForChanges = false) },
        )
        useLibrary(app, PreviewLibrary())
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
    fun `phone home puts search beside exit and keeps libraries on the Library tab`() = runDesktopComposeUiTest(420, 900) {
        show(DeviceKind.PHONE, 420, 900)
        onNodeWithTag("tab_Library").assertIsDisplayed()
        onNodeWithTag("tab_Search").assertDoesNotExist()
        onNodeWithTag("sidebar_search").assertDoesNotExist()
        assertSearchBeside("home_exit_app")
        assertTrue("phone home still lists a library", onAllNodesWithText("Movies").fetchSemanticsNodes().isEmpty())
        assertTrue("phone home still lists a title", onAllNodesWithText("Amelie").fetchSemanticsNodes().isEmpty())
        shot("phone-home")

        onNodeWithTag("tab_Library").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Amelie").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Aardvark").assertExists()
        shot("phone-library")

        onNodeWithTag("tab_Settings").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("settings").fetchSemanticsNodes().isNotEmpty() }
        assertSearchBeside("settings_exit_app")
        onNodeWithTag("top_search").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("search_field").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `tablet home puts search beside exit and keeps libraries on the Library tab`() = runDesktopComposeUiTest(1200, 800) {
        show(DeviceKind.TABLET, 1200, 800)
        onNodeWithTag("tab_Library").assertIsDisplayed()
        onNodeWithTag("tab_Search").assertDoesNotExist()
        onNodeWithTag("sidebar_search").assertDoesNotExist()
        onNodeWithTag("rail_exit").assertIsDisplayed()
        assertSearchBeside("home_exit_app")
        assertTrue("tablet home still lists a library", onAllNodesWithText("Movies").fetchSemanticsNodes().isEmpty())
        shot("tablet-home")

        onNodeWithTag("tab_Library").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Amelie").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Aardvark").assertExists()
        shot("tablet-library")
    }

    @Test
    fun `desktop home leaves Jellyfin libraries on the Library tab`() = runDesktopComposeUiTest(1440, 900) {
        show(DeviceKind.DESKTOP, 1440, 900)
        onNodeWithTag("tab_Library").assertIsDisplayed()
        onNodeWithTag("tab_Search").assertDoesNotExist()
        onNodeWithTag("sidebar_search").assertIsDisplayed()
        val search = onNodeWithTag("sidebar_search").fetchSemanticsNode().boundsInRoot
        val exit = onNodeWithTag("sidebar_exit").fetchSemanticsNode().boundsInRoot
        assertTrue("Search sits above Exit on the desktop sidebar", search.bottom <= exit.top + 1f)
        assertSearchBeside("home_exit_app")
        shot("desktop-home")

        assertTrue("desktop home still names a Jellyfin library", onAllNodesWithText("Movies").fetchSemanticsNodes().isEmpty())
        assertTrue("desktop home still names a Jellyfin library", onAllNodesWithText("Shows").fetchSemanticsNodes().isEmpty())
        assertTrue("desktop home still lists a Jellyfin title", onAllNodesWithText("Amelie").fetchSemanticsNodes().isEmpty())
        assertTrue("desktop home still offers See all", onAllNodesWithTag("see_all_jellyfin_preview_movies").fetchSemanticsNodes().isEmpty())
        shot("desktop-home-libraries")

        onNodeWithTag("tab_Library").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Amelie").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("library_filter_jellyfin_preview_movies").performClick()
        waitUntil(timeoutMillis = 5_000) {
            onAllNodesWithText("Aardvark").fetchSemanticsNodes().isNotEmpty() &&
                onAllNodesWithText("Harbor Lights").fetchSemanticsNodes().isEmpty()
        }
        onNodeWithText("Harbor Lights").assertDoesNotExist()
        assertTrue("titles start in A to Z order", readingOrder("Arrival") < readingOrder("Dune"))
        shot("desktop-library")

        onNodeWithTag("library_sort").performClick()
        onNodeWithTag("library_sort_YearNewest").performClick()
        waitUntil(timeoutMillis = 5_000) { readingOrder("Dune") < readingOrder("Arrival") }

        onNodeWithTag("library_filter_all").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Harbor Lights").fetchSemanticsNodes().isNotEmpty() }

        onNodeWithTag("sidebar_search").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("search_field").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("search_field").performTextReplacement("Harbor")
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Harbor Lights").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithContentDescription("Back").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("library").fetchSemanticsNodes().isNotEmpty() }
    }

    /**
     * Server libraries used to take the phone row (small grey heading, 200dp tiles) while Continue watching
     * used the larger desktop heading and 240dp posters. Both rows now share that desktop poster.
     */
    @Test
    fun `server library cards match continue watching on desktop`() = runDesktopComposeUiTest(1200, 1600) {
        useLibrary(app, PreviewLibrary(withRecent = true))
        val cards = listOf(
            HomeLibraryCard("films", "Films", null, null, HomeLibraryIcon.MOVIE) {},
            HomeLibraryCard(
                "clips",
                "A very long library name that wraps onto several lines of the card",
                "On the server",
                "https://example.invalid/poster.jpg",
                HomeLibraryIcon.FOLDER,
            ) {},
        )
        // The phone row desktop Home used to call, above Continue watching.
        showLibraryRows(usePhoneRow = true, cards)
        waitForMovies()
        shot("desktop-home-rows-before")
        val phoneWidth = onNodeWithTag("home_library_films").fetchSemanticsNode().boundsInRoot.width
        val movieWidth = onNodeWithTag("home_poster_jellyfin:preview/amelie").fetchSemanticsNode().boundsInRoot.width
        assertTrue("phone library card ($phoneWidth) should be narrower than a continue-watching poster ($movieWidth)", phoneWidth < movieWidth - 20f)
        assertTrue(
            "phone heading should be smaller than a continue-watching heading",
            lineHeight("Libraries") < lineHeight("Continue watching & recently added") - 2f,
        )

        showLibraryRows(usePhoneRow = false, cards)
        waitForMovies()
        shot("desktop-home-rows-after")
        val films = onNodeWithTag("home_library_films").fetchSemanticsNode().boundsInRoot
        val clips = onNodeWithTag("home_library_clips").fetchSemanticsNode().boundsInRoot
        val amelie = onNodeWithTag("home_poster_jellyfin:preview/amelie").fetchSemanticsNode().boundsInRoot
        assertEquals("a posterless library card matches a continue-watching poster", amelie.width, films.width, 1f)
        assertEquals("a long title does not change the card width", films.width, clips.width, 1f)
        assertEquals(
            "library heading matches the continue-watching heading",
            lineHeight("Continue watching & recently added"),
            lineHeight("Libraries"),
            0.5f,
        )
        assertTrue("the wrapped title stays inside the card", clips.height >= films.height)
    }

    /** Server libraries share Continue watching's wrapping grid, so a long row moves down the page. */
    @Test
    fun `server library cards wrap down the page`() = runDesktopComposeUiTest(900, 900) {
        val cards = (1..6).map { n ->
            HomeLibraryCard("lib$n", "Library $n", null, null, HomeLibraryIcon.FOLDER) {}
        }
        val lifecycle = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        }
        setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycle) {
                MobileTheme(appPalette(app)) {
                    Column(Modifier.size(760.dp, 900.dp).verticalScroll(rememberScrollState())) {
                        DesktopServerLibraryRow(cards)
                    }
                }
            }
        }
        waitForIdle()
        val first = onNodeWithTag("home_library_lib1").fetchSemanticsNode().boundsInRoot
        val fourth = onNodeWithTag("home_library_lib4").fetchSemanticsNode().boundsInRoot
        assertTrue(
            "library 4 sits on the next row (${fourth.top} vs ${first.bottom})",
            fourth.top >= first.bottom - 1f,
        )
        assertTrue("the next row starts at the left edge of the grid", fourth.left <= first.right)
    }

    private fun ComposeUiTest.showLibraryRows(usePhoneRow: Boolean, cards: List<HomeLibraryCard>) {
        val lifecycle = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        }
        val nav = Navigator(mutableStateListOf(Screen.Home))
        app.deviceKind = DeviceKind.DESKTOP
        setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycle) {
                MobileTheme(appPalette(app)) {
                    Column(Modifier.size(1200.dp, 1600.dp).verticalScroll(rememberScrollState())) {
                        if (usePhoneRow) HomeLibraryPosterRow(cards, 200.dp) else DesktopServerLibraryRow(cards)
                        Box(Modifier.fillMaxWidth().height(1100.dp)) { DesktopHomeScreen(app, nav) }
                    }
                }
            }
        }
    }

    private fun ComposeUiTest.waitForMovies() {
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Amelie").fetchSemanticsNodes().isNotEmpty() }
        waitForIdle()
    }

    /** Height of the first line, so a titleMedium heading and a titleLarge heading do not compare equal. */
    private fun ComposeUiTest.lineHeight(text: String): Float {
        val node = onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
        val layout = layouts.single()
        return layout.getLineBottom(0) - layout.getLineTop(0)
    }

    private fun ComposeUiTest.show(kind: DeviceKind, width: Int, height: Int) {
        val lifecycle = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        }
        app.deviceKind = kind
        setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycle) {
                MobileTheme(appPalette(app)) {
                    Box(Modifier.size(width.dp, height.dp)) { MobileRoot(app, kind) }
                }
            }
        }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("home").fetchSemanticsNodes().isNotEmpty() }
        waitForIdle()
    }

    private fun ComposeUiTest.assertSearchBeside(exitTag: String) {
        val search = onNodeWithTag("top_search").fetchSemanticsNode().boundsInRoot
        val exit = onNodeWithTag(exitTag).fetchSemanticsNode().boundsInRoot
        assertTrue("search starts before exit (${search.left} vs ${exit.left})", search.left < exit.left)
        assertTrue("search shares the exit row", search.bottom > exit.top && search.top < exit.bottom)
    }

    private fun ComposeUiTest.readingOrder(text: String): Float {
        val bounds = onNodeWithText(text).fetchSemanticsNode().boundsInRoot
        return bounds.top * 10_000f + bounds.left
    }

    private fun ComposeUiTest.shot(name: String) {
        waitForIdle()
        val image = onRoot().captureToImage().toAwtImage()
        for (dir in listOf(File("build/library-nav-shots"), File("/opt/cursor/artifacts"))) {
            runCatching {
                dir.mkdirs()
                ImageIO.write(image, "png", File(dir, "library-nav-$name.png"))
            }
        }
    }
}

/** A server with two libraries. Home does not list them; [withRecent] adds one title under Continue watching. */
private class PreviewLibrary(private val withRecent: Boolean = false) : MediaSource {
    override val key = "jellyfin:preview"
    override val kind = "jellyfin"
    override val displayName = "Preview"

    private val movies = listOf(
        movie("amelie", "Amelie", 2001),
        movie("arrival", "Arrival", 2016),
        movie("dune", "Dune", 2021),
        movie("heat", "Heat", 1995),
        movie("moonlight", "Moonlight", 2016),
        movie("parasite", "Parasite", 2019),
        movie("spirited", "Spirited Away", 2001),
        movie("matrix", "The Matrix", 1999),
        movie("aardvark", "Aardvark", 2030),
    )
    private val shows = listOf(
        MediaItem("harbor", "Harbor Lights", MediaItemType.SERIES, isFolder = true, year = 2019, sourceKey = key),
    )
    private val moviesLibrary = MediaItem("movies", "Movies", MediaItemType.LIBRARY, isFolder = true, collectionType = "movies", sourceKey = key)
    private val showsLibrary = MediaItem("shows", "Shows", MediaItemType.LIBRARY, isFolder = true, collectionType = "tvshows", sourceKey = key)

    private fun movie(id: String, name: String, year: Int) =
        MediaItem(id, name, MediaItemType.MOVIE, isFolder = false, year = year, sourceKey = key)

    override suspend fun libraries() = listOf(moviesLibrary, showsLibrary)

    override suspend fun children(parent: MediaItem) = when (parent.id) {
        "movies" -> movies
        "shows" -> shows
        else -> emptyList()
    }

    override suspend fun search(query: String, limit: Int): List<MediaItem> {
        val q = query.trim().lowercase()
        if (q.length < 2) return emptyList()
        return (movies + shows).filter { it.name.lowercase().contains(q) }.take(limit)
    }

    override suspend fun recent(limit: Int) = if (withRecent) movies.take(limit) else emptyList()

    override suspend fun playable(item: MediaItem) = PlayableMedia(
        itemId = item.id, url = "http://preview/${item.id}", fileName = "${item.name}.mkv",
        sizeBytes = 1, durationSeconds = 100.0, title = item.name, sourceKey = key,
    )

    override suspend fun resolveByFilename(fileName: String) = ResolveResult.NotFound(fileName, "Not in preview")
    override suspend fun findExact(fileName: String): ResolveResult.Found? = null
    override fun imageUrl(item: MediaItem, maxWidth: Int): String? = null
}

@Suppress("UNCHECKED_CAST")
private fun useLibrary(app: AppContainer, source: MediaSource) {
    val flow = AppContainer::class.java.getDeclaredField("_servers").apply { isAccessible = true }.get(app) as MutableStateFlow<List<MediaSource>>
    flow.value = listOf(source)
}
