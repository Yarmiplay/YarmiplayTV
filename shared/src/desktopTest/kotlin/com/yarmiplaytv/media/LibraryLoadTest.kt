package com.yarmiplaytv.media

import com.yarmiplaytv.ui.mobile.loadLibrarySections
import com.yarmiplaytv.ui.shared.recentByServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class LibraryLoadTest {
    @Test
    fun `cancellation is not a library load error`() {
        val cancel = CancellationException("The coroutine scope left the composition")
        try {
            libraryLoadFailure(cancel)
            fail("cancellation should propagate")
        } catch (thrown: CancellationException) {
            assertSame(cancel, thrown)
        }
        try {
            catchingLoad<String> { throw cancel }
            fail("cancellation should propagate")
        } catch (thrown: CancellationException) {
            assertSame(cancel, thrown)
        }
        val epoch = LoadEpoch()
        val ticket = epoch.open()
        try {
            applyLoad(ticket, epoch, Result.failure<String>(cancel), "")
            fail("cancellation should propagate")
        } catch (thrown: CancellationException) {
            assertSame(cancel, thrown)
        }
    }

    @Test
    fun `a stale load cannot replace a library list that already arrived`() {
        val epoch = LoadEpoch()
        val older = epoch.open()
        val newer = epoch.open()
        assertNull(applyLoad(older, epoch, Result.failure<String>(IOException("down")), "kept"))
        assertNull(applyLoad(older, epoch, Result.success("stale"), "kept"))
        val failed = applyLoad(newer, epoch, Result.failure<String>(IOException("down")), "kept")
        assertEquals("kept", failed?.value)
        assertEquals("Couldn't load libraries: down", failed?.error)
        val loaded = applyLoad(newer, epoch, Result.success("Shows"), "kept")
        assertEquals("Shows", loaded?.value)
        assertNull(loaded?.error)
    }

    @Test
    fun `a cancelled library fetch is not stored as a row error`() = runBlocking {
        val library = MediaItem("lib", "Shows", MediaItemType.LIBRARY, isFolder = true)
        val source = object : MediaSource {
            override val key = "test"
            override val kind = "test"
            override val displayName = "Test"
            override suspend fun libraries() = listOf(library)
            override suspend fun children(parent: MediaItem): List<MediaItem> =
                throw CancellationException("The coroutine scope left the composition")
            override suspend fun search(query: String, limit: Int) = emptyList<MediaItem>()
            override suspend fun recent(limit: Int): List<MediaItem> =
                throw CancellationException("The coroutine scope left the composition")
            override suspend fun playable(item: MediaItem) = error("unused")
            override suspend fun resolveByFilename(fileName: String) = error("unused")
            override suspend fun findExact(fileName: String): ResolveResult.Found? = null
            override fun imageUrl(item: MediaItem, maxWidth: Int) = null
        }
        try {
            loadLibrarySections(source)
            fail("cancellation should propagate")
        } catch (thrown: CancellationException) {
            assertEquals("The coroutine scope left the composition", thrown.message)
        }
        try {
            recentByServer(listOf(source))
            fail("cancellation should propagate")
        } catch (thrown: CancellationException) {
            assertEquals("The coroutine scope left the composition", thrown.message)
        }
    }
}
