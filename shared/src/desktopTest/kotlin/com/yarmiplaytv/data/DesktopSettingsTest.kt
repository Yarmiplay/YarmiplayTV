package com.yarmiplaytv.data

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.yarmiplaytv.media.jellyfin.JellyfinSession
import com.yarmiplaytv.media.jellyfin.JellyfinSource
import com.yarmiplaytv.media.mal.MalMapping
import com.yarmiplaytv.media.plex.PlexSession
import com.yarmiplaytv.media.plex.PlexSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DesktopSettingsTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `config directory follows each platform's convention`() {
        val env = mapOf("APPDATA" to "C:\\Users\\sam\\AppData\\Roaming")
        assertEquals(
            File("C:\\Users\\sam\\AppData\\Roaming", "Comfyplay"),
            DesktopPaths.configDir("Windows 11", env::get, "C:\\Users\\sam"),
        )
        assertEquals(
            File("/Users/sam", "Library/Application Support/Comfyplay"),
            DesktopPaths.configDir("Mac OS X", { null }, "/Users/sam"),
        )
        assertEquals(File("/home/sam/.config", "comfyplay"), DesktopPaths.configDir("Linux", { null }, "/home/sam"))
        assertEquals(
            File("/tmp/xdg", "comfyplay"),
            DesktopPaths.configDir("Linux", mapOf("XDG_CONFIG_HOME" to "/tmp/xdg")::get, "/home/sam"),
        )
    }

    @Test
    fun `portable app keeps its settings next to its launcher`() {
        val launcher = File(tmp.root, "Comfyplay/Comfyplay.exe").path
        assertEquals(File(tmp.root, "Comfyplay/data"), DesktopPaths.portableDir("true", launcher))
        assertNull("installed app", DesktopPaths.portableDir(null, launcher))
        assertNull("run from Gradle", DesktopPaths.portableDir("true", null))
    }

    @Test
    fun `settings survive a restart`() = runBlocking {
        val dir = tmp.newFolder("Comfyplay")
        val profile = SyncplayProfile(host = "syncplay.example.org", port = 8999, username = "Sam", room = "movie-night", useTls = false)
        val den = PlexSession("https://10-0-0-5.abc.plex.direct:32400", "Benny", "mid", "sam", "srvtok", "acct")
        val office = PlexSession("https://10-0-0-9.def.plex.direct:32400", "Office", "mid2", "sam", "srvtok2", "acct")
        val living = JellyfinSession("http://192.168.1.20:8096", "Living Room", "srv1", "u1", "sam", "tok1")
        // http:// entries get preferHttps on read (2.9.2: ambiguous with 2.9.1 HTTPS→HTTP rewrites).
        val livingLoaded = living.copy(preferHttps = true)
        val firstRun = CoroutineScope(Dispatchers.IO + SupervisorJob())
        desktopSettingsStore(dir, firstRun).apply {
            saveSyncplay(profile, autoConnect = true)
            saveLocalFolders(listOf("file:///C:/Videos/", "file:///D:/Shows/"))
            saveServers(listOf(living), listOf(den, office))
            saveServerPrefs(preferredServer = PlexSource.keyOf(office), reportPlayback = false)
            saveDownloadDirectory("file:///D:/Downloads/")
            saveScreenshotDirectory("file:///D:/Screenshots/")
        }
        firstRun.coroutineContext.job.cancelAndJoin()

        val secondRun = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val settings = desktopSettingsStore(dir, secondRun).current()
        secondRun.cancel()
        assertEquals(profile, settings.syncplay)
        assertEquals(true, settings.autoConnect)
        assertEquals(listOf("file:///C:/Videos/", "file:///D:/Shows/"), settings.localFolders)
        assertEquals(listOf(livingLoaded), settings.jellyfinServers)
        assertEquals(listOf(den, office), settings.plexServers)
        assertEquals("plex:mid2", settings.preferredServer)
        assertEquals(false, settings.reportPlayback)
        assertEquals("file:///D:/Downloads/", settings.downloadDirectory)
        assertEquals("file:///D:/Screenshots/", settings.screenshotDirectory)
    }

    @Test
    fun `single-server settings from older versions become one-item lists`() = runBlocking {
        val dataStore = desktopPreferencesDataStore(tmp.newFolder("legacy").resolve("settings.preferences_pb"))
        dataStore.edit {
            it[stringPreferencesKey("jf_url")] = "http://192.168.1.20:8096"
            it[stringPreferencesKey("jf_server_name")] = "Living Room"
            it[stringPreferencesKey("jf_server_id")] = "srv1"
            it[stringPreferencesKey("jf_user_id")] = "u1"
            it[stringPreferencesKey("jf_user_name")] = "sam"
            it[stringPreferencesKey("jf_token")] = "tok1"
            it[stringPreferencesKey("px_url")] = "https://10-0-0-5.abc.plex.direct:32400"
            it[stringPreferencesKey("px_server_name")] = "Benny"
            it[stringPreferencesKey("px_machine_id")] = "mid"
            it[stringPreferencesKey("px_user_name")] = "sam"
            it[stringPreferencesKey("px_server_token")] = "srvtok"
            it[stringPreferencesKey("px_account_token")] = "acct"
            it[stringPreferencesKey("preferred_server")] = "plex"
        }
        val store = SettingsStore(dataStore)
        val living = JellyfinSession("http://192.168.1.20:8096", "Living Room", "srv1", "u1", "sam", "tok1", preferHttps = true)
        val benny = PlexSession("https://10-0-0-5.abc.plex.direct:32400", "Benny", "mid", "sam", "srvtok", "acct")

        val migrated = store.current()
        assertEquals(listOf(living), migrated.jellyfinServers)
        assertEquals(listOf(benny), migrated.plexServers)
        assertEquals("plex:mid", migrated.preferredServer)

        val second = living.copy(serverName = "Attic", serverId = "srv2", serverUrl = "http://192.168.1.30:8096")
        store.saveServers(migrated.jellyfinServers + second, migrated.plexServers)
        val saved = dataStore.data.first()
        assertNull(saved[stringPreferencesKey("jf_token")])
        assertNull(saved[stringPreferencesKey("px_server_token")])
        assertEquals("plex:mid", saved[stringPreferencesKey("preferred_server")])
        assertEquals(listOf(living, second), store.current().jellyfinServers)

        store.saveServers(listOf(second), emptyList())
        assertEquals(listOf(second), store.current().jellyfinServers)
        assertTrue(store.current().plexServers.isEmpty())
    }

    @Test
    fun `a fresh store defaults to lilac without writing a theme`() = runBlocking {
        val store = desktopSettingsStore(tmp.newFolder("fresh-theme"))
        store.pinThemeForExistingInstall()
        assertEquals("lilac", store.current().theme)
    }

    @Test
    fun `an existing install with no theme is pinned to dark`() = runBlocking {
        val dir = tmp.newFolder("existing-theme")
        val store = desktopSettingsStore(dir)
        store.deviceId()
        store.pinThemeForExistingInstall()
        assertEquals("dark", store.current().theme)
        store.saveTheme("lilac")
        store.pinThemeForExistingInstall()
        assertEquals("lilac", store.current().theme)
        store.saveTheme("noire")
        assertEquals("lilac", store.current().theme)
    }

    @Test
    fun `settings from before the rename move to the new folder once`() {
        assertEquals(
            File("/home/sam/.config", "syncplaytv"),
            DesktopPaths.legacyConfigDir("Linux", { null }, "/home/sam"),
        )
        val legacy = tmp.newFolder("SyncplayTV").apply { resolve("settings.preferences_pb").writeText("old") }
        val target = File(tmp.root, "Comfyplay")
        assertEquals(target, DesktopPaths.migrateLegacyConfig(target, legacy = File(tmp.root, "missing-yarmi"), older = legacy))
        assertEquals("old", target.resolve("settings.preferences_pb").readText())
        assertTrue("copy leaves the old folder", legacy.exists())

        val stale = tmp.newFolder("SyncplayTV-stale").apply { resolve("settings.preferences_pb").writeText("stale") }
        DesktopPaths.migrateLegacyConfig(target, legacy = File(tmp.root, "missing-yarmi"), older = stale)
        assertEquals("old", target.resolve("settings.preferences_pb").readText())
        assertTrue(stale.exists())
    }

    @Test
    fun `YarmiplayTV settings are copied and the old folder is left untouched`() {
        val old = tmp.newFolder("YarmiplayTV").apply {
            resolve("settings.preferences_pb").writeText("from-yarmi")
            resolve("keep.txt").writeText("stay")
        }
        val target = File(tmp.root, "Comfyplay-copy")
        DesktopPaths.migrateLegacyConfig(target, legacy = old, older = File(tmp.root, "no-syncplay"))
        assertEquals("from-yarmi", target.resolve("settings.preferences_pb").readText())
        assertEquals("from-yarmi", old.resolve("settings.preferences_pb").readText())
        assertEquals("stay", old.resolve("keep.txt").readText())
        old.resolve("settings.preferences_pb").writeText("changed-after")
        assertEquals("from-yarmi", target.resolve("settings.preferences_pb").readText())
    }

    @Test
    fun `the settings folder and file are the owner's alone on macOS and Linux`() {
        val posix = java.nio.file.FileSystems.getDefault().supportedFileAttributeViews().contains("posix")
        val fresh = File(tmp.root, "fresh/Comfyplay")
        val freshFile = File(fresh, "settings.preferences_pb")
        makeSettingsPrivate(fresh, freshFile)
        assertTrue(fresh.isDirectory)
        org.junit.Assume.assumeTrue("POSIX permissions only", posix)
        fun perms(f: File) = java.nio.file.attribute.PosixFilePermissions.toString(java.nio.file.Files.getPosixFilePermissions(f.toPath()))
        assertEquals("rwx------", perms(fresh))

        // An install from before: a 755 folder and a 644 file.
        val old = tmp.newFolder("old")
        val oldFile = File(old, "settings.preferences_pb").apply { writeText("x") }
        java.nio.file.Files.setPosixFilePermissions(old.toPath(), java.nio.file.attribute.PosixFilePermissions.fromString("rwxr-xr-x"))
        java.nio.file.Files.setPosixFilePermissions(oldFile.toPath(), java.nio.file.attribute.PosixFilePermissions.fromString("rw-r--r--"))
        makeSettingsPrivate(old, oldFile)
        assertEquals("rwx------", perms(old))
        assertEquals("rw-------", perms(oldFile))
        assertEquals("x", oldFile.readText())
    }

    @Test
    fun `device id is generated once`() = runBlocking {
        val store = desktopSettingsStore(tmp.newFolder("ids"))
        assertEquals(store.deviceId(), store.deviceId())
    }

    @Test
    fun `jellyfin preferred and MAL keys migrate from ServerId to URL`() = runBlocking {
        val dir = tmp.newFolder("jf-keys")
        val lan = JellyfinSession("http://192.168.1.20:8096", "Living Room", "srv1", "u1", "sam", "tok1")
        val remote = JellyfinSession("https://home.duckdns.org:8920", "Living Room", "srv1", "u1", "sam", "tok1")
        val lanLoaded = lan.copy(preferHttps = true)
        val firstRun = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val store = desktopSettingsStore(dir, firstRun)
        store.saveServers(listOf(lan, remote), emptyList())
        // Simulate pre-2.8.7 keys written while only one entry existed.
        store.saveServerPrefs(preferredServer = "jellyfin:srv1", reportPlayback = true)
        store.saveMalMapping("jellyfin:srv1/series-1|1", MalMapping(malId = 42, offset = 0))
        store.saveMalIgnored(setOf("jellyfin:srv1/series-2"), mapOf("jellyfin:srv1/series-2" to "Show"))
        firstRun.coroutineContext.job.cancelAndJoin()

        val secondRun = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val next = desktopSettingsStore(dir, secondRun)
        val settings = next.current()
        assertEquals(listOf(lanLoaded, remote), settings.jellyfinServers)
        assertEquals(JellyfinSource.keyOf(lanLoaded), settings.preferredServer)
        assertEquals(MalMapping(42, 0), settings.malMappings["${JellyfinSource.keyOf(lanLoaded)}/series-1|1"])
        assertTrue(settings.malIgnored.contains("${JellyfinSource.keyOf(lanLoaded)}/series-2"))
        assertEquals("Show", settings.malIgnoredNames["${JellyfinSource.keyOf(lanLoaded)}/series-2"])

        next.migrateJellyfinKeysIfNeeded()
        assertEquals(JellyfinSource.keyOf(lanLoaded), next.current().preferredServer)
        secondRun.cancel()
    }

    @Test
    fun `two jellyfin URLs with the same ServerId stay as separate saved servers`() = runBlocking {
        val store = desktopSettingsStore(tmp.newFolder("jf-multi"))
        val lan = JellyfinSession("http://192.168.1.20:8096", "Home LAN", "srv", "u1", "sam", "tok-lan")
        val remote = JellyfinSession("https://home.duckdns.org:8920", "Home remote", "srv", "u1", "sam", "tok-remote")
        store.saveServers(listOf(lan, remote), emptyList())
        val saved = store.current().jellyfinServers
        assertEquals(2, saved.size)
        assertEquals(lan.accessToken, saved.first { it.serverUrl == lan.serverUrl }.accessToken)
        assertEquals(remote.accessToken, saved.first { it.serverUrl == remote.serverUrl }.accessToken)
        assertNotEquals(JellyfinSource.keyOf(lan), JellyfinSource.keyOf(remote))
    }

    @Test
    fun `defaults for TV vs phone and tablet`() = runBlocking {
        val tvFile = tmp.newFolder("tv").resolve("settings.preferences_pb")
        val tvStore = SettingsStore(desktopPreferencesDataStore(tvFile), isTv = true)

        val phoneFile = tmp.newFolder("phone").resolve("settings.preferences_pb")
        val phoneStore = SettingsStore(desktopPreferencesDataStore(phoneFile), isTv = false)

        val tvSettings = tvStore.current()
        assertFalse("TV PiP should be off by default", tvSettings.playback.pictureInPicture)
        assertFalse("TV stay connected should be off by default", tvSettings.playback.stayConnectedMinimized)

        val phoneSettings = phoneStore.current()
        assertTrue("Phone/tablet PiP should be on by default", phoneSettings.playback.pictureInPicture)
        assertTrue("Phone/tablet stay connected should be on by default", phoneSettings.playback.stayConnectedMinimized)
        assertFalse("TV Player tab stays off by default", tvSettings.showPlayerTab)
        assertFalse("Phone/tablet Player tab stays off by default", phoneSettings.showPlayerTab)
        assertFalse("Phone/tablet labels start off", phoneSettings.iconLabels)
        assertFalse("Phone/tablet seek buttons start off", phoneSettings.playback.showSeekButtons)
        assertFalse("Phone/tablet screenshot button starts off", phoneSettings.playback.showScreenshotButton)
        assertFalse("TV download button starts off", tvSettings.playback.showDownloadButton)
        assertFalse("Phone/tablet download button starts off", phoneSettings.playback.showDownloadButton)
        assertTrue("TV Advanced mode starts off", tvSettings.playback.simpleMode)
        assertTrue("TV previous and next start on", tvSettings.playback.showPrevNextButtons)
        assertTrue("Phone/tablet Advanced mode starts off", phoneSettings.playback.simpleMode)
        assertTrue("Phone/tablet previous and next start on", phoneSettings.playback.showPrevNextButtons)

        // Overrides persist
        tvStore.savePlayback(tvSettings.playback.copy(pictureInPicture = true, stayConnectedMinimized = true))
        assertTrue("TV PiP override persisted", tvStore.current().playback.pictureInPicture)
        assertTrue("TV stay connected override persisted", tvStore.current().playback.stayConnectedMinimized)
    }

    @Test
    fun `Advanced mode extras and previous next persist independently on TV and phone`() = runBlocking {
        for (isTv in listOf(true, false)) {
            val folder = tmp.newFolder(if (isTv) "tv_advanced_mode" else "phone_advanced_mode")
            val first = CoroutineScope(Dispatchers.IO + SupervisorJob())
            val file = folder.resolve("settings.preferences_pb")
            val store = SettingsStore(desktopPreferencesDataStore(file, first), isTv = isTv)
            val defaults = store.current()
            assertTrue(defaults.playback.simpleMode)
            assertFalse(defaults.playback.showSeekButtons)
            assertFalse(defaults.playback.showDownloadButton)
            assertTrue(defaults.playback.showPrevNextButtons)

            store.saveAdvancedMode(true)
            store.savePlayback(store.current().playback.copy(showPrevNextButtons = false, showScreenshotButton = false))
            first.coroutineContext.job.cancelAndJoin()

            val second = CoroutineScope(Dispatchers.IO + SupervisorJob())
            val saved = SettingsStore(desktopPreferencesDataStore(file, second), isTv = isTv).current()
            assertTrue(saved.playback.showSeekButtons)
            assertFalse(saved.playback.showScreenshotButton)
            assertTrue(saved.playback.showDownloadButton)
            assertTrue(saved.playback.showPipButton)
            assertTrue(saved.iconLabels)
            assertFalse(saved.playback.showPrevNextButtons)
            second.cancel()
        }
    }

    @Test
    fun `older Android Simple mode on keeps extras and labels hidden`() = runBlocking {
        val folder = tmp.newFolder("legacy_simple_on")
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val file = folder.resolve("settings.preferences_pb")
        val dataStore = desktopPreferencesDataStore(file, scope)
        dataStore.edit {
            it[booleanPreferencesKey("pb_simple_mode")] = true
            it[booleanPreferencesKey("icon_labels")] = true
            it[booleanPreferencesKey("pb_show_prev_next")] = true
        }
        val settings = SettingsStore(dataStore, isTv = false).current()
        assertFalse(settings.playback.showSeekButtons)
        assertFalse(settings.playback.showScreenshotButton)
        assertFalse(settings.playback.showDownloadButton)
        assertFalse(settings.playback.showPipButton)
        assertFalse(settings.iconLabels)
        assertTrue(settings.playback.showPrevNextButtons)
        assertTrue(settings.playback.simpleMode)
        scope.cancel()
    }

    @Test
    fun `older Android Simple mode off restores extras and labels`() = runBlocking {
        val folder = tmp.newFolder("legacy_simple_off")
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val file = folder.resolve("settings.preferences_pb")
        val dataStore = desktopPreferencesDataStore(file, scope)
        dataStore.edit {
            it[booleanPreferencesKey("pb_simple_mode")] = false
            it[booleanPreferencesKey("pb_show_prev_next")] = true
        }
        val settings = SettingsStore(dataStore, isTv = false).current()
        assertTrue(settings.playback.showSeekButtons)
        assertTrue(settings.playback.showScreenshotButton)
        assertTrue(settings.playback.showDownloadButton)
        assertTrue(settings.playback.showPipButton)
        assertTrue(settings.iconLabels)
        assertTrue(settings.playback.showPrevNextButtons)
        assertFalse(settings.playback.simpleMode)
        scope.cancel()
    }

    @Test
    fun `older Android Simple mode on hides extras even when unused button keys were saved on`() = runBlocking {
        val folder = tmp.newFolder("legacy_simple_saved_extras")
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val file = folder.resolve("settings.preferences_pb")
        val dataStore = desktopPreferencesDataStore(file, scope)
        dataStore.edit {
            it[booleanPreferencesKey("pb_simple_mode")] = true
            it[booleanPreferencesKey("icon_labels")] = true
            it[booleanPreferencesKey("pb_show_seek_buttons")] = true
            it[booleanPreferencesKey("pb_show_screenshot_button")] = true
            it[booleanPreferencesKey("pb_show_pip_button")] = true
        }
        val settings = SettingsStore(dataStore, isTv = true).current()
        assertFalse(settings.playback.showSeekButtons)
        assertFalse(settings.playback.showScreenshotButton)
        assertFalse(settings.playback.showDownloadButton)
        assertFalse(settings.playback.showPipButton)
        assertFalse(settings.iconLabels)
        scope.cancel()
    }

    @Test
    fun `3_7_19 Advanced mode on keeps the download button with the other extras`() = runBlocking {
        val folder = tmp.newFolder("upgrade_advanced_on")
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val file = folder.resolve("settings.preferences_pb")
        val dataStore = desktopPreferencesDataStore(file, scope)
        dataStore.edit {
            it[booleanPreferencesKey("pb_chrome_v2")] = true
            it[booleanPreferencesKey("pb_simple_mode")] = false
            it[booleanPreferencesKey("icon_labels")] = true
            it[booleanPreferencesKey("pb_show_seek_buttons")] = true
            it[booleanPreferencesKey("pb_show_screenshot_button")] = true
            it[booleanPreferencesKey("pb_show_pip_button")] = true
            it[booleanPreferencesKey("pb_show_prev_next")] = true
        }
        val settings = SettingsStore(dataStore, isTv = false).current()
        assertTrue(settings.playback.showDownloadButton)
        assertTrue(settings.playback.showSeekButtons)
        assertTrue(settings.iconLabels)
        assertFalse(settings.playback.simpleMode)
        scope.cancel()
    }

    @Test
    fun `3_7_19 Advanced mode off hides the download button`() = runBlocking {
        val folder = tmp.newFolder("upgrade_advanced_off")
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val file = folder.resolve("settings.preferences_pb")
        val dataStore = desktopPreferencesDataStore(file, scope)
        dataStore.edit {
            it[booleanPreferencesKey("pb_chrome_v2")] = true
            it[booleanPreferencesKey("pb_simple_mode")] = true
            it[booleanPreferencesKey("icon_labels")] = false
            it[booleanPreferencesKey("pb_show_seek_buttons")] = false
            it[booleanPreferencesKey("pb_show_screenshot_button")] = false
            it[booleanPreferencesKey("pb_show_pip_button")] = false
            it[booleanPreferencesKey("pb_show_prev_next")] = true
        }
        val settings = SettingsStore(dataStore, isTv = true).current()
        assertFalse(settings.playback.showDownloadButton)
        assertFalse(settings.playback.showSeekButtons)
        assertTrue(settings.playback.showPrevNextButtons)
        assertTrue(settings.playback.simpleMode)
        scope.cancel()
    }

    @Test
    fun `a saved download switch stays independent of Advanced mode`() = runBlocking {
        val folder = tmp.newFolder("saved_download")
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val store = SettingsStore(desktopPreferencesDataStore(folder.resolve("settings.preferences_pb"), scope), isTv = false)
        store.saveAdvancedMode(false)
        store.savePlayback(store.current().playback.copy(showDownloadButton = true))
        val settings = store.current()
        assertTrue(settings.playback.showDownloadButton)
        assertFalse(settings.playback.showSeekButtons)
        assertTrue(settings.playback.simpleMode)
        store.saveAdvancedMode(true)
        store.savePlayback(store.current().playback.copy(showDownloadButton = false))
        val mixed = store.current()
        assertFalse(mixed.playback.showDownloadButton)
        assertTrue(mixed.playback.showSeekButtons)
        assertTrue(mixed.iconLabels)
        scope.cancel()
    }

    @Test
    fun `persisted seek positions can be retrieved with allSeekPositions`() = runBlocking {
        val folder = tmp.newFolder("seek_positions")
        val store = desktopSettingsStore(folder)

        store.saveSeekPosition("ep1.mkv", 123.4)
        store.saveSeekPosition("ep2.mkv", 456.7)

        val positions = store.allSeekPositions()
        assertEquals(123.4, positions["ep1.mkv"] ?: 0.0, 0.01)
        assertEquals(456.7, positions["ep2.mkv"] ?: 0.0, 0.01)
    }

    @Test
    fun `tv player scale default and persistence`() = runBlocking {
        val folder = tmp.newFolder("player_scale")
        val store = desktopSettingsStore(folder)

        assertEquals(0.85f, store.current().playback.tvPlayerScale, 0.001f)

        store.saveTvPlayerScale(0.75f)
        assertEquals(0.75f, store.current().playback.tvPlayerScale, 0.001f)

        val updated = store.current().playback.copy(tvPlayerScale = 1.0f)
        store.savePlayback(updated)
        assertEquals(1.0f, store.current().playback.tvPlayerScale, 0.001f)
    }

    @Test
    fun `desktop player buttons and labels start off and persist when turned on`() = runBlocking {
        val folder = tmp.newFolder("desktop_controls")
        val first = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val store = desktopSettingsStore(folder, first)
        val defaults = store.current()
        assertFalse("desktop labels start off", defaults.iconLabels)
        assertTrue("desktop Advanced mode starts off", defaults.playback.simpleMode)
        assertFalse(defaults.playback.showSeekButtons)
        assertFalse(defaults.playback.showScreenshotButton)
        assertFalse(defaults.playback.showDownloadButton)
        assertFalse(defaults.playback.showHideControlsButton)
        assertFalse(defaults.playback.showPipButton)
        assertFalse("desktop previous and next start off", defaults.playback.showPrevNextButtons)
        assertFalse(defaults.playback.showReadyOnPlayer)
        assertFalse(defaults.playback.showVoiceOnPlayer)
        assertFalse(defaults.playback.showRoomStatus)
        assertFalse(defaults.playback.labelBackground)

        store.saveIconLabels(true)
        store.savePlayback(
            defaults.playback.copy(
                showSeekButtons = true,
                showScreenshotButton = true,
                showDownloadButton = true,
                showHideControlsButton = true,
                showPipButton = true,
                showReadyOnPlayer = true,
                showVoiceOnPlayer = true,
                showRoomStatus = true,
                labelBackground = true,
            ),
        )
        first.coroutineContext.job.cancelAndJoin()

        val second = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val saved = desktopSettingsStore(folder, second).current()
        assertTrue(saved.iconLabels)
        assertTrue(saved.playback.showSeekButtons)
        assertTrue(saved.playback.showScreenshotButton)
        assertTrue(saved.playback.showDownloadButton)
        assertTrue(saved.playback.showHideControlsButton)
        assertTrue(saved.playback.showPipButton)
        assertTrue(saved.playback.showReadyOnPlayer)
        assertTrue(saved.playback.showVoiceOnPlayer)
        assertTrue(saved.playback.showRoomStatus)
        assertTrue(saved.playback.labelBackground)
        second.cancel()
    }

    @Test
    fun `show player tab is on for desktop until it is saved off`() = runBlocking {
        val folder = tmp.newFolder("player_tab")
        val first = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val store = desktopSettingsStore(folder, first)
        assertTrue(store.current().showPlayerTab)
        store.saveShowPlayerTab(false)
        assertFalse(store.current().showPlayerTab)
        first.coroutineContext.job.cancelAndJoin()

        val second = CoroutineScope(Dispatchers.IO + SupervisorJob())
        assertFalse(desktopSettingsStore(folder, second).current().showPlayerTab)
        second.cancel()
    }

    @Test
    fun `merge room sidebar is off until it is saved`() = runBlocking {
        val folder = tmp.newFolder("merge_room_sidebar")
        val first = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val store = desktopSettingsStore(folder, first)
        assertFalse(store.current().mergeRoomSidebar)
        store.saveMergeRoomSidebar(true)
        assertTrue(store.current().mergeRoomSidebar)
        first.coroutineContext.job.cancelAndJoin()

        val second = CoroutineScope(Dispatchers.IO + SupervisorJob())
        assertTrue(desktopSettingsStore(folder, second).current().mergeRoomSidebar)
        second.cancel()
    }

    @Test
    fun `saved playlists keep entry paths and support rename`() = runBlocking {
        val folder = tmp.newFolder("saved_playlists")
        val store = desktopSettingsStore(folder)
        val entries = listOf("file:///Videos/Show - 01.mkv", "Show - 02.mkv")

        assertEquals("2026-11-03 · Show - 01.mkv", defaultSavedPlaylistName(entries, today = "2026-11-03"))
        val saved = store.savePlaylist(defaultSavedPlaylistName(entries, today = "2026-11-03"), entries)
        assertEquals(entries, saved.entries)
        assertEquals(listOf(saved), store.savedPlaylists.first())

        assertTrue(store.renameSavedPlaylist(saved.id, "Watch later"))
        val renamed = store.savedPlaylists.first().single()
        assertEquals("Watch later", renamed.name)
        assertEquals(entries, renamed.entries)
        assertTrue(formatSavedPlaylistDate(renamed.createdAt).isNotEmpty())

        store.deleteSavedPlaylist(saved.id)
        assertTrue(store.savedPlaylists.first().isEmpty())
    }

    @Test
    fun `concurrent reads and writes do not fail the settings file replace`() = runBlocking {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val store = desktopSettingsStore(tmp.newFolder("concurrent"), scope)
        // deviceId writes the file first, matching AppContainer startup before a later save.
        store.deviceId()
        coroutineScope {
            val collector = launch { store.settings.collect { } }
            List(8) {
                async(Dispatchers.IO) {
                    repeat(40) { i ->
                        store.current()
                        store.saveShowPlayerTab(i % 2 == 0)
                        store.saveLastSeenVersion("3.7.15")
                        store.current()
                    }
                }
            }.awaitAll()
            collector.cancel()
        }
        assertEquals("3.7.15", store.current().lastSeenVersion)
        scope.coroutineContext.job.cancelAndJoin()
    }
}
