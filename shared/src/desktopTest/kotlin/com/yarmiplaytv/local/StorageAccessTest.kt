package com.yarmiplaytv.local

import com.yarmiplaytv.media.subtitleSiblings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StorageAccessTest {
    @Test
    fun `play build picks a folder and the website apk scans volumes`() {
        assertEquals(StorageAccess.FolderPicker, StorageAccessPolicy.forBuild(declaresAllFilesAccess = false))
        assertEquals(StorageAccess.AllFiles, StorageAccessPolicy.forBuild(declaresAllFilesAccess = true))
        assertEquals("Choose a folder or USB drive", StorageAccessPolicy.actionLabel(StorageAccess.FolderPicker))
        assertEquals("Scan USB and internal storage", StorageAccessPolicy.actionLabel(StorageAccess.AllFiles))
    }

    @Test
    fun `a device without a documents ui keeps a way in through the network`() {
        val note = StorageAccessPolicy.NO_DOCUMENTS_UI
        assertTrue(note.contains("FTP"))
        assertTrue(note.contains("SMB"))
        assertTrue(note.contains("Syncplay"))
        assertTrue(note.contains("no folder picker"))
    }

    @Test
    fun `tree labels name the folder or the usb volume`() {
        assertEquals("Movies", documentTreeLabel("primary:Movies"))
        assertEquals("Season 1", documentTreeLabel("primary:Shows/Season 1"))
        assertEquals("Internal storage", documentTreeLabel("primary:"))
        assertEquals("ABCD-1234", documentTreeLabel("ABCD-1234:"))
        assertEquals("primary", documentTreeLabel("primary"))
    }

    @Test
    fun `browsing a granted tree finds videos and keeps sidecars beside them`() {
        val tree = mapOf(
            "root" to listOf(
                dir("hidden", ".thumbnails"),
                dir("season", "Season 1"),
                file("notes", "notes.txt", "text/plain"),
                file("root-video", "Loose.mkv", "video/x-matroska", size = 50),
            ),
            "hidden" to listOf(file("secret", "Secret.mkv", "video/mp4")),
            "season" to listOf(
                file("ep", "Show.mkv", "video/x-matroska", size = 100, modified = 20),
                file("srt", "Show.en.srt", "application/x-subrip"),
                file("idx", "Show.idx", "application/octet-stream"),
                file("sub", "Show.sub", "application/octet-stream"),
                file("song", "Theme.mp3", "audio/mpeg", size = 8),
            ),
        )
        val found = browseSaf("root") { tree[it].orEmpty() }
        assertEquals(listOf("Loose.mkv", "Show.mkv", "Theme.mp3"), found.map { it.name })
        val episode = found.first { it.name == "Show.mkv" }
        assertEquals("Season 1", episode.directory)
        assertEquals(100L, episode.size)
        assertEquals(20L, episode.modified)
        val beside = tree.getValue("season").map { it.name }
        assertEquals(listOf("Show.en.srt", "Show.idx"), subtitleSiblings("Show.mkv", beside))
    }

    @Test
    fun `a hidden directory is not walked and the file cap is kept`() {
        assertNull(classifySafEntry(dir("x", ".cache"), ""))
        assertNull(classifySafEntry(SafEntry("x", "", SAF_DIRECTORY_MIME), ""))
        assertNull(classifySafEntry(file("r", "readme.txt", "text/plain"), ""))
        val tree = mapOf("root" to (1..5).map { file("v$it", "Clip $it.mp4", "video/mp4") })
        val found = browseSaf("root", childrenOf = { tree[it].orEmpty() }, maxFiles = 2)
        assertEquals(listOf("Clip 1.mp4", "Clip 2.mp4"), found.map { it.name })
    }

    @Test
    fun `a document id is decoded before the parent folder is taken`() {
        assertEquals("ABCD-1234:Movies", safParentDocumentId("ABCD-1234:Movies/Show.mkv", "ABCD-1234:"))
        assertEquals("ABCD-1234:Movies", safParentDocumentId("ABCD-1234:Movies%2FShow.mkv", "ABCD-1234:"))
        assertEquals("primary:", safParentDocumentId("primary:Show.mkv", "primary:"))
        assertEquals("Show.mkv", safFileName(null, "ABCD-1234:Movies/Show.mkv"))
        assertEquals("Show.mkv", safFileName("ABCD-1234:Movies%2FShow.mkv", "ABCD-1234:Movies%2FShow.mkv"))
        assertEquals("Show.mkv", safFileName("Show.mkv", "ABCD-1234:Movies/Show.mkv"))
    }

    @Test
    fun `siblings are listed from the folder that holds the video`() {
        val tree = mapOf(
            "primary:" to listOf(dir("primary:Movies", "Movies")),
            "primary:Movies" to listOf(
                file("video", "[Local] Amrum 2025.mkv", "video/x-matroska"),
                file("srt", "[Local] Amrum 2025.srt", "application/x-subrip"),
                file("ass", "[Local] Amrum 2025.ass", "text/plain"),
            ),
        )
        assertEquals("primary:Movies", safFolderContaining("primary:", "[Local] Amrum 2025.mkv") { tree[it].orEmpty() })
        val folder = safFolderContaining("primary:", "[Local] Amrum 2025.mkv") { tree[it].orEmpty() }!!
        val names = tree.getValue(folder).map { it.name }
        assertEquals(listOf("[Local] Amrum 2025.srt", "[Local] Amrum 2025.ass"), subtitleSiblings("[Local] Amrum 2025.mkv", names))
    }

    @Test
    fun `a usb document id points at the storage mount and the media_rw mount`() {
        assertEquals(
            listOf("/storage/ABCD-1234/Movies/Show.mkv", "/mnt/media_rw/ABCD-1234/Movies/Show.mkv"),
            storagePathCandidates("ABCD-1234:Movies/Show.mkv"),
        )
        assertEquals(
            listOf("/storage/ABCD-1234/Movies/Show.mkv", "/mnt/media_rw/ABCD-1234/Movies/Show.mkv"),
            storagePathCandidates("ABCD-1234:Movies%2FShow.mkv"),
        )
        assertEquals(
            listOf("/storage/emulated/0/Movies/Show.mkv", "/sdcard/Movies/Show.mkv", "/storage/self/primary/Movies/Show.mkv"),
            storagePathCandidates("primary:Movies/Show.mkv"),
        )
        assertEquals(emptyList<String>(), storagePathCandidates("ABCD-1234:Movies/../../etc/passwd"))
        assertEquals(emptyList<String>(), storagePathCandidates("not a document"))
        assertEquals(emptyList<String>(), storagePathCandidates("video:123"))
    }

    @Test
    fun `a sibling document id stays in the video folder`() {
        assertEquals("ABCD-1234:Movies/Show.srt", siblingDocumentId("ABCD-1234:Movies/Show.mkv", "Show.srt"))
        assertEquals("ABCD-1234:Movies/Show.en.ass", siblingDocumentId("ABCD-1234:Movies%2FShow.mkv", "Show.en.ass"))
        assertEquals("primary:Show.srt", siblingDocumentId("primary:Show.mkv", "Show.srt"))
        assertNull(siblingDocumentId("ABCD-1234:Movies/Show.mkv", "../Show.srt"))
        assertNull(siblingDocumentId("ABCD-1234:Movies/Show.mkv", "nested/Show.srt"))
    }

    @Test
    fun `probe names are the subtitle files beside the video`() {
        val names = sidecarProbeNames("Show.mkv", "en")
        assertTrue(names.contains("Show.srt"))
        assertTrue(names.contains("Show.ass"))
        assertTrue(names.contains("Show.ssa"))
        assertTrue(names.contains("Show.en.srt"))
        assertFalse(names.any { it.contains("/") || it.contains("..") })
        assertTrue(sidecarProbeNames("../etc/passwd").isEmpty())
    }

    @Test
    fun `the folder is the one that actually contains the video`() {
        val files = listOf(
            "/storage/emulated/0/Movies/Show.mkv",
            "/storage/ABCD-1234/Movies/Show.mkv",
        )
        val listed = mapOf(
            "/storage/emulated/0/Movies" to listOf("Other.mkv"),
            "/storage/ABCD-1234/Movies" to listOf("Show.mkv", "Show.srt", "Show.ass"),
        )
        assertEquals(
            "/storage/ABCD-1234/Movies",
            firstReadableVideoDirectory(files, "Show.mkv") { listed[it] },
        )
        assertNull(firstReadableVideoDirectory(files, "Show.mkv") { null })
    }

    @Test
    fun `the tv stub and the system chooser are not document activities`() {
        assertFalse(isRealDocumentActivity("com.google.android.tv.frameworkpackagestubs", "com.google.android.tv.frameworkpackagestubs.Stubs\$Documents"))
        assertFalse(isRealDocumentActivity("android", "com.android.internal.app.ResolverActivity"))
        assertFalse(isRealDocumentActivity("android", "com.android.internal.app.ChooserActivity"))
        assertTrue(isRealDocumentActivity("com.android.documentsui", "com.android.documentsui.picker.PickActivity"))
        assertFalse(
            hasRealDocumentActivity(
                listOf("com.google.android.tv.frameworkpackagestubs" to "com.google.android.tv.frameworkpackagestubs.Stubs\$Documents"),
            ),
        )
        assertTrue(
            hasRealDocumentActivity(
                listOf(
                    "com.google.android.tv.frameworkpackagestubs" to "com.google.android.tv.frameworkpackagestubs.Stubs\$Documents",
                    "com.android.documentsui" to "com.android.documentsui.picker.PickActivity",
                ),
            ),
        )
    }

    @Test
    fun `a tv without a folder picker asks for the subtitle file instead`() {
        val prompt = sidecarPrompt(canPickFolder = false, canPickSubtitle = true, canBrowseStorage = false)
        assertEquals(SidecarAction.ChooseSubtitle, prompt.positive)
        assertNull(prompt.neutral)
        assertTrue(prompt.message.contains("no folder picker"))
        assertTrue(prompt.message.contains("subtitle file"))
        assertFalse(prompt.message.contains("You don't have an app"))
        assertEquals("Choose subtitle", sidecarActionLabel(prompt.positive))
    }

    @Test
    fun `emulated storage that cannot be listed is not a browser`() {
        assertFalse(storageVolumeBrowsable(listOf("0" to true)) { null })
        assertTrue(storageVolumeBrowsable(listOf("Movies" to true)) { listOf("Show.mkv") })
        assertTrue(storageVolumeBrowsable(listOf("Show.mkv" to false)) { null })
    }

    @Test
    fun `a readable usb volume is browsed in the app and a missing picker still plays`() {
        val browsed = sidecarPrompt(canPickFolder = false, canPickSubtitle = true, canBrowseStorage = true)
        assertEquals(SidecarAction.BrowseStorage, browsed.positive)
        assertEquals(SidecarAction.ChooseSubtitle, browsed.neutral)
        val none = sidecarPrompt(canPickFolder = false, canPickSubtitle = false, canBrowseStorage = false)
        assertEquals(SidecarAction.PlayWithout, none.positive)
        assertTrue(none.message.contains("no file picker"))
        assertFalse(none.message.contains("You don't have an app"))
        val folder = sidecarPrompt(canPickFolder = true, canPickSubtitle = true, canBrowseStorage = false)
        assertEquals(SidecarAction.ChooseFolder, folder.positive)
        assertEquals(SidecarAction.ChooseSubtitle, folder.neutral)
    }

    private fun dir(id: String, name: String) = SafEntry(id, name, SAF_DIRECTORY_MIME)

    private fun file(id: String, name: String, mime: String, size: Long = 0, modified: Long = 0) =
        SafEntry(id, name, mime, size, modified)
}
