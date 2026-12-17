package com.yarmiplaytv.search

import com.yarmiplaytv.libraries.ServerLibrary
import com.yarmiplaytv.libraries.ServerLibraryItem
import com.yarmiplaytv.libraries.ServerLibraryKind
import com.yarmiplaytv.libraries.ServerLibraryStyle
import com.yarmiplaytv.local.LocalFile
import com.yarmiplaytv.media.MediaItem
import com.yarmiplaytv.media.MediaItemType
import com.yarmiplaytv.network.NetworkEntry
import com.yarmiplaytv.ui.mobile.LibraryHubEntry
import com.yarmiplaytv.ui.mobile.libraryHubEntries
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GlobalSearchTest {
    private val library = ServerLibrary(id = "lib-1", name = "Catalog", searchable = true, style = ServerLibraryStyle.LIST)
    private val quiet = ServerLibrary(id = "lib-2", name = "Notes", searchable = false)

    private fun row(id: String, title: String, kind: ServerLibraryKind = ServerLibraryKind.VIDEO) = ServerLibraryItem(
        id = id,
        title = title,
        subtitle = "detail",
        imageUrl = null,
        kind = kind,
        durationSeconds = null,
    )

    @Test
    fun groupsStayInSourceOrderAndSkipEmptyOnes() {
        val media = MediaItem(id = "m", name = "Harbor", type = MediaItemType.MOVIE, isFolder = false, year = 1999, sourceKey = "jellyfin")
        val cached = librarySearchHits(quiet, listOf(row("n", "Harbor notes"), row("x", "Other")), "harbor", filter = true)
        val remote = librarySearchHits(library, listOf(row("s", "Harbor")), "harbor", filter = false)
        val device = deviceSearchHits(
            listOf(LocalFile("Harbor.flac", 10, "file://harbor"), LocalFile("Other.mkv", 10, "file://other")),
            "harbor",
        )
        val sections = assembleSearch(
            mediaSearchSections(null, listOf(media)) +
                SearchSection(library.name, remote) +
                SearchSection(quiet.name, cached) +
                SearchSection("On this device", device) +
                SearchSection("Network shares", emptyList()),
        )
        assertEquals(listOf("Media servers", "Catalog", "Notes", "On this device"), sections.map { it.title })
        assertEquals("Harbor", (sections[0].hits.single() as SearchHit.Media).item.name)
        assertEquals("s", (sections[1].hits.single() as SearchHit.Library).item.id)
        assertEquals("n", (sections[2].hits.single() as SearchHit.Library).item.id)
        assertTrue(sections[1].hits.single().let { (it as SearchHit.Library).opensFolder().not() })
        assertTrue((librarySearchHits(library, listOf(row("f", "Set", ServerLibraryKind.FOLDER)), "set", filter = false).single()).opensFolder())
    }

    @Test
    fun networkListingKeepsMatchingFilesAndTheFoldersUnderThem() {
        val (hits, folders) = networkSearchPage(
            "place",
            "Share",
            "",
            listOf(
                NetworkEntry("Harbor.mp3", directory = false, size = 4),
                NetworkEntry("Notes.txt", directory = false, size = 1),
                NetworkEntry("More", directory = true, size = 0),
            ),
            "harbor",
        )
        assertEquals(listOf("Harbor.mp3"), hits.map { it.title })
        assertEquals("Share", hits.single().place)
        assertEquals(listOf("More"), folders)
    }

    @Test
    fun libraryHubListsServerLibrariesThenDeviceAndNetwork() {
        val entries = libraryHubEntries(listOf(library, quiet))
        assertEquals(listOf("server:lib-1", "server:lib-2", "device", "network"), entries.map { it.key })
        assertTrue(entries[0] is LibraryHubEntry.Server)
        assertEquals("Catalog", entries[0].title)
        assertEquals(LibraryHubEntry.Device, entries[2])
        assertEquals(LibraryHubEntry.Network, entries[3])
    }
}
