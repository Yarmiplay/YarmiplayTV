package com.yarmiplaytv.sync

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.yarmiplaytv.data.SettingsStore
import com.yarmiplaytv.ui.mobile.chooseServerLibraryVideo
import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toOkioPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The two playlist toggles, each on its own and together, including a fresh install. */
class InstantPlaylistTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `both off keeps the choices dialog and leaves playback where it is`() {
        assertFalse(skipsItemChoices(inRoom = true, instantAdd = false))
        assertFalse(skipsItemChoices(inRoom = false, instantAdd = false))
        assertEquals(SinglePlaylistAdd.ADD, singlePlaylistAdd(added = true, instantPlay = false))
        assertEquals(SinglePlaylistAdd.ALREADY, singlePlaylistAdd(added = false, instantPlay = false))
    }

    @Test
    fun `instant add skips the dialog only in a room and does not start playback`() {
        assertTrue(skipsItemChoices(inRoom = true, instantAdd = true))
        assertFalse("no playlist outside a room, so the choices stay", skipsItemChoices(inRoom = false, instantAdd = true))
        assertEquals(SinglePlaylistAdd.ADD, singlePlaylistAdd(added = true, instantPlay = false))
        assertEquals(SinglePlaylistAdd.ALREADY, singlePlaylistAdd(added = false, instantPlay = false))
    }

    @Test
    fun `instant play starts the added item while the choices dialog stays`() {
        assertFalse(skipsItemChoices(inRoom = true, instantAdd = false))
        assertEquals(SinglePlaylistAdd.PLAY, singlePlaylistAdd(added = true, instantPlay = true))
        assertEquals("already listed still starts", SinglePlaylistAdd.PLAY, singlePlaylistAdd(added = false, instantPlay = true))
    }

    @Test
    fun `both on skips the dialog and starts the item`() {
        assertTrue(skipsItemChoices(inRoom = true, instantAdd = true))
        assertEquals(SinglePlaylistAdd.PLAY, singlePlaylistAdd(added = true, instantPlay = true))
        assertEquals(SinglePlaylistAdd.PLAY, singlePlaylistAdd(added = false, instantPlay = true))
    }

    @Test
    fun `a server library video follows the same rule and a folder page is not this choice`() {
        var added = 0
        var opened = 0
        chooseServerLibraryVideo(inRoom = true, instantAdd = true, libraryId = "lib", add = { added++ }, openChoices = { opened++ })
        assertEquals(1, added)
        assertEquals(0, opened)

        chooseServerLibraryVideo(inRoom = true, instantAdd = true, libraryId = null, add = { added++ }, openChoices = { opened++ })
        assertEquals("no library to add into", 1, added)
        assertEquals(1, opened)

        chooseServerLibraryVideo(inRoom = false, instantAdd = true, libraryId = "lib", add = { added++ }, openChoices = { opened++ })
        assertEquals(1, added)
        assertEquals(2, opened)

        chooseServerLibraryVideo(inRoom = true, instantAdd = false, libraryId = "lib", add = { added++ }, openChoices = { opened++ })
        assertEquals(1, added)
        assertEquals(3, opened)
    }

    @Test
    fun `the two settings default off and save independently`() = runBlocking {
        val store = SettingsStore(
            PreferenceDataStoreFactory.createWithPath(
                produceFile = { tmp.newFolder("prefs").resolve("settings.preferences_pb").toOkioPath() },
            ),
        )
        val fresh = store.current()
        assertFalse(fresh.instantAddToPlaylist)
        assertFalse(fresh.instantPlayAfterAdd)

        store.saveInstantPlayAfterAdd(true)
        val playOnly = store.current()
        assertFalse(playOnly.instantAddToPlaylist)
        assertTrue(playOnly.instantPlayAfterAdd)

        store.saveInstantAddToPlaylist(true)
        store.saveInstantPlayAfterAdd(false)
        val addOnly = store.current()
        assertTrue(addOnly.instantAddToPlaylist)
        assertFalse(addOnly.instantPlayAfterAdd)

        store.saveInstantPlayAfterAdd(true)
        val both = store.current()
        assertTrue(both.instantAddToPlaylist)
        assertTrue(both.instantPlayAfterAdd)
    }
}
