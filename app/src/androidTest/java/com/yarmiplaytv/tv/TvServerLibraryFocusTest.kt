package com.yarmiplaytv.tv

import android.view.KeyEvent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yarmiplaytv.DeviceKind
import com.yarmiplaytv.DeviceUi
import com.yarmiplaytv.TestSupport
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
import com.yarmiplaytv.support.TvUi
import com.yarmiplaytv.ui.browse.TvServerLibrariesScreen
import com.yarmiplaytv.ui.mobile.appPalette
import com.yarmiplaytv.ui.nav.Navigator
import com.yarmiplaytv.ui.nav.Screen
import com.yarmiplaytv.ui.theme.YarmiplayTvTheme
import com.yarmiplaytv.ui.theme.simpleIconLabels
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * TV server libraries keep Search, Continue watching / Live now, and the posters in one
 * scrolling page, so D-pad focus on a card below those rows brings the whole card on screen.
 */
@RunWith(AndroidJUnit4::class)
class TvServerLibraryFocusTest {
    @get:Rule
    val compose = createComposeRule()

    private val tv = TvUi(compose)

    @Before
    fun tvOnly() {
        assumeTrue("TV only", DeviceUi.kind(TestSupport.app) == DeviceKind.TV)
        TestSupport.container.deviceKind = DeviceKind.TV
    }

    @Test
    fun posterGridDownFromContinueWatchingShowsTheWholeCard() {
        show(
            Screen.ServerLibraries("shows", "Shows", searchable = true, style = ServerLibraryStyle.ANIME),
            PosterLibraryApi,
        )
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("library_count").fetchSemanticsNodes().isNotEmpty() }
        tv.await("5 items")
        tv.await("Search")
        tv.await("Continue watching")
        tv.await("Cedar Hill")
        // The catalog focuses its first poster; Up reaches Continue watching, then Search.
        tv.key(KeyEvent.KEYCODE_DPAD_UP)
        compose.waitForIdle()
        tv.key(KeyEvent.KEYCODE_DPAD_UP)
        compose.waitForIdle()
        tv.key(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.waitForIdle()
        tv.key(KeyEvent.KEYCODE_DPAD_DOWN)
        tv.awaitFocus("North Wind")
        assertFullyVisible("library_card_s1")
        compose.onNodeWithText("North Wind").assertIsDisplayed()
        // Down from Continue watching must reveal the title under the focused poster, not a clipped peek.
        tv.key(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.waitForIdle()
        val focused = focusedCardTag()
        assertFullyVisible(focused)
        tv.key(KeyEvent.KEYCODE_DPAD_UP)
        tv.await("Continue watching")
        compose.onNodeWithTag("library_continue").assertIsDisplayed()
        tv.key(KeyEvent.KEYCODE_DPAD_UP)
        compose.onNodeWithTag("library_search").assertIsDisplayed()
    }

    @Test
    fun liveGridDownFromLiveNowShowsTheWholeChannelCard() {
        show(
            Screen.ServerLibraries("channels", "Channels", searchable = true, style = ServerLibraryStyle.CHANNELS),
            ChannelLibraryApi,
        )
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("library_live").fetchSemanticsNodes().isNotEmpty() }
        tv.await("Live now")
        tv.await("Harbor Radio")
        tv.key(KeyEvent.KEYCODE_DPAD_DOWN, times = 3)
        compose.waitForIdle()
        val tag = focusedCardTag()
        assertFullyVisible(tag)
        tv.key(KeyEvent.KEYCODE_DPAD_UP, times = 3)
        compose.onNodeWithTag("library_live").assertIsDisplayed()
    }

    @Test
    fun listDownShowsTheWholeFocusedRow() {
        show(
            Screen.ServerLibraries("songs", "Songs", searchable = true, style = ServerLibraryStyle.LIST),
            ListLibraryApi,
        )
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("library_row_t1").fetchSemanticsNodes().isNotEmpty() }
        tv.await("Search")
        tv.key(KeyEvent.KEYCODE_DPAD_DOWN, times = 8)
        compose.waitForIdle()
        val tag = focusedRowTag()
        assertFullyVisible(tag)
        tv.key(KeyEvent.KEYCODE_DPAD_UP, times = 8)
        compose.onNodeWithTag("library_search").assertIsDisplayed()
    }

    private fun show(screen: Screen.ServerLibraries, api: ServerLibraryApi) {
        val nav = Navigator(mutableStateListOf(screen))
        compose.setContent {
            YarmiplayTvTheme(appPalette(TestSupport.container), simpleIconLabels(TestSupport.container)) {
                Box(Modifier.fillMaxSize()) {
                    TvServerLibrariesScreen(TestSupport.container, nav, screen, api)
                }
            }
        }
        compose.waitForIdle()
    }

    private fun focusedCardTag(): String {
        val tags = listOf("s1", "s2", "s3", "s4", "s5", "s6", "s7", "s8", "c1", "c2", "c3", "c4", "c5", "c6")
        for (id in tags) {
            val card = "library_card_$id"
            if (compose.onAllNodes(hasTestTag(card)).fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodesWithTag(card).fetchSemanticsNodes().any { node ->
                    node.boundsInRoot.height > 0f && isFocusedDescendant(card)
                }
            ) {
                return card
            }
            for (category in listOf("sports", "news")) {
                val tagged = "library_category_${category}_card_$id"
                if (compose.onAllNodesWithTag(tagged).fetchSemanticsNodes().isNotEmpty() && isFocusedDescendant(tagged)) {
                    return tagged
                }
            }
        }
        error("No focused library card")
    }

    private fun focusedRowTag(): String {
        for (i in 1..12) {
            val tag = "library_row_t$i"
            if (compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() && isFocusedDescendant(tag)) return tag
        }
        error("No focused library row")
    }

    private fun isFocusedDescendant(tag: String): Boolean {
        val node = compose.onNodeWithTag(tag).fetchSemanticsNode()
        if (node.config.contains(androidx.compose.ui.semantics.SemanticsProperties.Focused) &&
            node.config[androidx.compose.ui.semantics.SemanticsProperties.Focused]
        ) {
            return true
        }
        return node.children.any { child ->
            child.config.contains(androidx.compose.ui.semantics.SemanticsProperties.Focused) &&
                child.config[androidx.compose.ui.semantics.SemanticsProperties.Focused] ||
                child.children.any { grand ->
                    grand.config.contains(androidx.compose.ui.semantics.SemanticsProperties.Focused) &&
                        grand.config[androidx.compose.ui.semantics.SemanticsProperties.Focused]
                }
        }
    }

    private fun assertFullyVisible(tag: String) {
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val bounds = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        assertTrue("$tag top ${bounds.top} is above the screen", bounds.top >= root.top - 1f)
        assertTrue("$tag bottom ${bounds.bottom} is below the screen (${root.bottom})", bounds.bottom <= root.bottom + 1f)
        assertTrue("$tag left ${bounds.left} is off screen", bounds.left >= root.left - 1f)
        assertTrue("$tag right ${bounds.right} is off screen", bounds.right <= root.right + 1f)
        compose.onNodeWithTag(tag).assertIsDisplayed()
    }
}

private fun folder(id: String, title: String, watching: Boolean = false) = ServerLibraryItem(
    id = id,
    title = title,
    subtitle = null,
    imageUrl = null,
    kind = ServerLibraryKind.FOLDER,
    durationSeconds = null,
    malStatus = if (watching) MalListStatus.WATCHING else null,
    episodeCount = 12,
)

private fun channel(id: String, title: String, category: String, live: Boolean = false) = ServerLibraryItem(
    id = id,
    title = title,
    subtitle = null,
    imageUrl = null,
    kind = ServerLibraryKind.VIDEO,
    durationSeconds = null,
    live = live,
    liveDeclared = true,
    category = category,
    liveTitle = if (live) title else null,
)

private fun song(id: String, title: String) = ServerLibraryItem(
    id = id,
    title = title,
    subtitle = "Artist",
    imageUrl = null,
    kind = ServerLibraryKind.VIDEO,
    durationSeconds = 180.0,
    audioOnly = true,
)

private object PosterLibraryApi : ServerLibraryApi by EmptyLibraryApi {
    private val items = listOf(
        folder("s1", "North Wind", watching = true),
        folder("s2", "Paper Boats", watching = true),
        folder("s3", "Harbor Lights"),
        folder("s4", "Orbit Station"),
        folder("s5", "Cedar Hill"),
    )

    override suspend fun items(libraryId: String, parentId: String?, query: String?, cursor: String?) =
        ServerLibraryPage(items, null, total = items.size)
}

private object ChannelLibraryApi : ServerLibraryApi by EmptyLibraryApi {
    private val items = listOf(
        channel("c1", "Harbor Radio", "News", live = true),
        channel("c2", "Match Day", "Sports", live = true),
        channel("c3", "Night Desk", "News"),
        channel("c4", "City Desk", "News"),
        channel("c5", "Trackside", "Sports"),
        channel("c6", "Pit Lane", "Sports"),
    )

    override suspend fun items(libraryId: String, parentId: String?, query: String?, cursor: String?) =
        ServerLibraryPage(items, null, total = items.size)

    override suspend fun liveChannels(libraryId: String) =
        ServerLibraryPage(items.filter { it.live }, null)
}

private object ListLibraryApi : ServerLibraryApi by EmptyLibraryApi {
    private val items = (1..12).map { song("t$it", "Track $it") }

    override suspend fun items(libraryId: String, parentId: String?, query: String?, cursor: String?) =
        ServerLibraryPage(items, null, total = items.size)
}

private object EmptyLibraryApi : ServerLibraryApi {
    override suspend fun libraries() = emptyList<ServerLibrary>()
    override suspend fun items(libraryId: String, parentId: String?, query: String?, cursor: String?) =
        ServerLibraryPage(emptyList(), null)
    override suspend fun request(libraryId: String, itemId: String, mode: ServerLibraryMode) =
        ServerLibraryAccepted("ticket", ServerLibraryStatus(ServerLibraryState.READY, ServerLibraryFile("clip.mkv", "abc", 1_000)))
    override suspend fun status(libraryId: String, ticket: String) =
        ServerLibraryStatus(ServerLibraryState.READY, ServerLibraryFile("clip.mkv", "abc", 1_000))
    override suspend fun relaySize(relayId: String) = 1L
    override suspend fun liveChannels(libraryId: String) = ServerLibraryPage(emptyList(), null)
}
