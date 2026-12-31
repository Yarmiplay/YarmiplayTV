package com.yarmiplaytv.update

import com.yarmiplaytv.data.SettingsStore
import com.yarmiplaytv.data.desktopSettingsStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UpdatesTest {
    @get:Rule val tmp = TemporaryFolder()

    private val server = MockWebServer()
    private lateinit var scope: CoroutineScope
    private lateinit var store: SettingsStore

    @Before
    fun setUp() {
        server.start()
        scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        store = desktopSettingsStore(tmp.root, scope)
    }

    @After
    fun tearDown() {
        scope.cancel()
        server.shutdown()
    }

    private fun manifest(windows: String = "1.2.0") = """
        {"page": "./", "platforms": {
          "android": {"version": "1.1", "file": "YarmiplayTV.apk", "sha256": "aa"},
          "windows": {"version": "$windows", "file": "YarmiplayTV.msi", "sha256": "bb"}
        }}
    """.trimIndent()

    private fun manifestUrl() = server.url("/Comfyplay/version.json").toString()

    private fun updates(installer: UpdateInstaller? = null) =
        Updates(scope, store, "1.1.0", UpdateChecker(manifestUrl(), signingKey = null)).apply {
            platform = "windows"
            this.installer = installer
        }

    private fun awaitTrue(condition: () -> Boolean) = runBlocking { withTimeout(10_000) { while (!condition()) delay(20) } }

    @Test
    fun `compares versions numerically with missing parts as zero`() {
        assertTrue(AppVersions.isNewer("1.2", "1.1.0"))
        assertTrue(AppVersions.isNewer("1.10", "1.9"))
        assertTrue(AppVersions.isNewer("v2.0", "1.9.9"))
        assertFalse(AppVersions.isNewer("1.1", "1.1.0"))
        assertFalse(AppVersions.isNewer("1.0.9", "1.1"))
        assertFalse(AppVersions.isNewer("1.2", "dev"))
        assertFalse(AppVersions.isNewer("latest", "1.1"))
        assertFalse("a newer local test build is already up to date", AppVersions.isNewer("3.7.25", "3.8.0"))
        assertTrue(AppVersions.isNewer("3.8.0", "3.7.25"))
    }

    @Test
    fun `reads this platform's package with paths relative to the manifest`() {
        val update = UpdateChecker.parse(manifest(), "windows", "1.1.0", "https://tv.yarmiplay.com/version.json")
        assertEquals(Update("1.2.0", "https://tv.yarmiplay.com/", "https://tv.yarmiplay.com/YarmiplayTV.msi", "bb"), update)
        assertNull(UpdateChecker.parse(manifest(), "android", "1.1", manifestUrl()))
        assertNull(UpdateChecker.parse(manifest(), "linux", "1.1.0", manifestUrl()))
    }

    @Test
    fun `windows can name the branded setup beside the msi`() {
        val json = """
            {"page": "./", "platforms": {"windows": {
              "version": "1.2.0", "file": "YarmiplayTV.msi", "sha256": "bb",
              "setup": "YarmiplayTV.exe", "setupSha256": "cc"
            }}}
        """.trimIndent()
        val update = UpdateChecker.parse(json, "windows", "1.0.0", "https://tv.yarmiplay.com/version.json")
        assertEquals("https://tv.yarmiplay.com/YarmiplayTV.exe", update!!.setupUrl)
        assertEquals("cc", update.setupSha256)
        assertEquals("https://tv.yarmiplay.com/YarmiplayTV.msi", update.downloadUrl)
    }

    private val releaseKey = java.security.KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()

    private fun sign(text: String, key: java.security.PrivateKey = releaseKey.private): String =
        java.util.Base64.getEncoder().encodeToString(
            java.security.Signature.getInstance("SHA256withECDSA").run {
                initSign(key)
                update(text.toByteArray())
                sign()
            },
        )

    @Test
    fun `a signed manifest offers its update, and the signature is read beside it`() {
        val body = manifest()
        server.enqueue(MockResponse().setBody(body))
        server.enqueue(MockResponse().setBody(sign(body)))
        val update = runBlocking { UpdateChecker(manifestUrl(), signingKey = releaseKey.public).fetch("windows", "1.1.0") }
        assertEquals("1.2.0", update.getOrThrow()?.version)
        server.takeRequest()
        assertTrue(server.takeRequest().requestUrl.toString().endsWith("/Comfyplay/version.json.sig"))
    }

    @Test
    fun `an unsigned, changed or wrongly signed manifest offers nothing`() {
        val body = manifest()
        val other = java.security.KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
        val checker = UpdateChecker(manifestUrl(), signingKey = releaseKey.public)
        // No .sig at all.
        server.enqueue(MockResponse().setBody(body))
        server.enqueue(MockResponse().setResponseCode(404))
        // The package changed after signing (another file, another SHA-256).
        server.enqueue(MockResponse().setBody(body.replace("\"bb\"", "\"evil\"")))
        server.enqueue(MockResponse().setBody(sign(body)))
        // Signed by another key.
        server.enqueue(MockResponse().setBody(body))
        server.enqueue(MockResponse().setBody(sign(body, other.private)))
        // Not even base64.
        server.enqueue(MockResponse().setBody(body))
        server.enqueue(MockResponse().setBody("<html>"))
        runBlocking {
            repeat(4) {
                val result = checker.fetch("windows", "1.1.0")
                assertTrue("attempt $it must fail, got $result", result.isFailure)
            }
        }
    }

    @Test
    fun `the release key in the app checks what openssl signs in the Pages workflow`() {
        // `openssl dgst -sha256 -sign <release key> | base64 -w0` of this text, as pages.yml signs version.json.
        val signed = "{\"test\":1}\n".toByteArray()
        val signature = "MEQCIF38aPclYgMmltbGelFYeqbBVuwuuo+akLPc3l70k6zQAiA4h983WzQFqr9d0F/4s9abmBcBhbUAWpEVOcmeDeMdBA=="
        assertTrue(UpdateSignature.verifies(signed, signature, UpdateSignature.key()))
        assertFalse(UpdateSignature.verifies("{\"test\":2}\n".toByteArray(), signature, UpdateSignature.key()))
    }

    @Test
    fun `check returns null when the page is unreachable or broken`() {
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(MockResponse().setBody("<html>not json</html>"))
        val checker = UpdateChecker(manifestUrl(), signingKey = null)
        runBlocking {
            assertNull(checker.check("windows", "1.1.0"))
            assertNull(checker.check("windows", "1.1.0"))
        }
    }

    @Test
    fun `while the app runs it looks again, so a version released meanwhile shows too`() {
        server.enqueue(MockResponse().setBody(manifest(windows = "1.1.0")))
        server.enqueue(MockResponse().setBody(manifest(windows = "1.3.0")))
        val updates = Updates(scope, store, "1.1.0", UpdateChecker(manifestUrl(), signingKey = null), recheckMillis = 200).apply { platform = "windows" }
        updates.checkOnLaunch()
        awaitTrue { updates.state.value?.update?.version == "1.3.0" }
        assertTrue(server.requestCount >= 2)
    }

    @Test
    fun `a store's newer version shows on the home screen until put off`() {
        var updated = 0
        val play = object : StoreUpdates {
            override val name = "Google Play"
            override val pageUrl = "https://play.example/app"
            override suspend fun check() = true
            override fun update(): Boolean { updated++; return true }
        }
        val updates = Updates(scope, store, "1.1.0", UpdateChecker(manifestUrl(), signingKey = null), recheckMillis = 100).apply { this.store = play }
        updates.checkOnLaunch()
        awaitTrue { updates.storeUpdate.value === play }
        assertEquals("the download page isn't asked", 0, server.requestCount)
        updates.updateFromStore { error("Play's own update ran") }
        assertEquals(1, updated)
        updates.dismissStoreUpdate()
        runBlocking { delay(400) }
        assertNull("put off until the app starts again", updates.storeUpdate.value)
    }

    @Test
    fun `shows a newer version and remembers when it's dismissed`() {
        server.enqueue(MockResponse().setBody(manifest()))
        val first = updates()
        first.checkOnLaunch()
        awaitTrue { first.state.value != null }
        assertEquals(UpdateState.Available(UpdateChecker.parse(manifest(), "windows", "1.1.0", manifestUrl())!!), first.state.value)
        assertTrue(server.takeRequest().requestUrl.toString().endsWith("/Comfyplay/version.json"))

        first.dismiss()
        assertNull(first.state.value)
        awaitTrue { runBlocking { store.current().dismissedUpdate } == "1.2.0" }

        server.enqueue(MockResponse().setBody(manifest()))
        val second = updates()
        second.checkOnLaunch()
        awaitTrue { server.requestCount == 2 }
        runBlocking { delay(300) }
        assertNull(second.state.value)
    }

    @Test
    fun `doesn't contact the page when checking is off`() {
        runBlocking { store.saveUpdatePrefs(check = false, installOnLaunch = false) }
        val updates = updates()
        updates.checkOnLaunch()
        runBlocking { delay(500) }
        assertEquals(0, server.requestCount)
        assertNull(updates.state.value)
    }

    @Test
    fun `with Automatic updates on, the check in the app only shows the notice`() {
        runBlocking { store.saveUpdatePrefs(check = true, installOnLaunch = true) }
        server.enqueue(MockResponse().setBody(manifest()))
        val installer = FakeInstaller()
        val updates = updates(installer)
        updates.checkOnLaunch()
        awaitTrue { updates.state.value != null }
        runBlocking { delay(300) }
        assertTrue(updates.state.value is UpdateState.Available)
        assertNull(installer.downloaded)

        updates.onExit()
        assertNull(installer.relaunch)
    }

    @Test
    fun `after a failed install the notice says so, even for a dismissed version`() {
        runBlocking { store.saveDismissedUpdate("1.2.0") }
        server.enqueue(MockResponse().setBody(manifest()))
        val updates = updates(FakeInstaller())
        updates.checkOnLaunch(failedInstall = "1.2.0")
        awaitTrue { updates.state.value != null }
        assertEquals(Updates.INSTALL_FAILED, (updates.state.value as UpdateState.Failed).message)
    }

    @Test
    fun `a failed install with exit detail shows the reason`() {
        server.enqueue(MockResponse().setBody(manifest()))
        val updates = updates(FakeInstaller())
        updates.checkOnLaunch(failedInstall = "1.2.0|exit=5|Access denied")
        awaitTrue { updates.state.value != null }
        val message = (updates.state.value as UpdateState.Failed).message
        assertTrue(message.contains("exit code 5"))
        assertTrue(message.contains("Access denied"))
        assertTrue(message.contains("The installer didn't finish"))
    }

    @Test
    fun `a stored failure names the step and still shows when the page is down`() {
        server.enqueue(MockResponse().setBody(manifest()))
        val updates = updates(FakeInstaller())
        updates.checkOnLaunch(failedInstall = "1.2.0|stage=replace|exit=5|Access is denied")
        awaitTrue { updates.state.value is UpdateState.Failed }
        val message = (updates.state.value as UpdateState.Failed).message
        assertTrue(message.contains("Couldn't replace the app's files"))
        assertTrue(message.contains("exit code 5"))
        assertTrue(message.contains("Access is denied"))

        server.enqueue(MockResponse().setResponseCode(503))
        val offline = updates()
        offline.checkOnLaunch(failedInstall = "1.2.0|stage=replace|exit=5|Access is denied")
        awaitTrue { offline.problem.value?.contains("Access is denied") == true }
        assertTrue(offline.problem.value!!.contains("Couldn't replace the app's files"))
    }

    @Test
    fun `starting the installer is not success when the helper cannot start`() {
        var exited = false
        val updates = updates(object : UpdateInstaller {
            override suspend fun download(update: Update, progress: (Float?) -> Unit) = Unit
            override fun installAfterExit(relaunch: Boolean) {
                throw UpdateFailedException("launch", "powershell.exe: The system cannot find the file specified")
            }
        }).apply { exitApp = { exited = true } }
        updates.show(Update("1.2.0", "https://tv.yarmiplay.com/", "https://tv.yarmiplay.com/YarmiplayTV.msi", null))
        updates.download(thenRestart = true)
        awaitTrue { updates.state.value is UpdateState.Failed }
        val message = (updates.state.value as UpdateState.Failed).message
        assertTrue(message.contains("Couldn't start the installer"))
        assertTrue(message.contains("cannot find the file specified"))
        assertFalse(exited)
    }

    @Test
    fun `check for updates names an http failure and drops secrets`() {
        server.enqueue(MockResponse().setResponseCode(503))
        val updates = updates()
        val result = runBlocking { updates.checkNow() } as UpdateCheck.Failed
        assertTrue(result.message.contains("Couldn't check for updates"))
        assertTrue(result.message.contains("HTTP 503"))
        val leaked = Updates.downloadFailed(
            java.io.IOException("https://files.example/YarmiplayTV.msi?token=supersecret&sig=abcdef Bearer deadbeef password=hunter2"),
        )
        assertFalse(leaked.contains("supersecret"))
        assertFalse(leaked.contains("abcdef"))
        assertFalse(leaked.contains("deadbeef"))
        assertFalse(leaked.contains("hunter2"))
        assertTrue(leaked.contains("Couldn't download the update"))
        assertTrue(leaked.contains("https://files.example/YarmiplayTV.msi"))
    }

    @Test
    fun `a failed download keeps the notice with the error`() {
        server.enqueue(MockResponse().setBody(manifest()))
        val updates = updates(FakeInstaller(failWith = "checksum mismatch"))
        updates.checkOnLaunch()
        awaitTrue { updates.state.value != null }
        updates.download(thenRestart = true)
        awaitTrue { updates.state.value is UpdateState.Failed }
        val message = (updates.state.value as UpdateState.Failed).message
        assertTrue(message.contains("Couldn't download the update"))
        assertTrue(message.contains("checksum mismatch"))
    }

    @Test
    fun `an unknown length is not shown as zero, and a known one moves the notice`() {
        assertEquals(0, reportByteProgress(1, -1, -1) { assertNull(it) })
        assertEquals(0, reportByteProgress(50, -1, 0) { error("already reported") })
        assertEquals(0, reportByteProgress(0, 200, -1) { assertEquals(0f, it) })
        assertEquals(50, reportByteProgress(100, 200, 0) { assertEquals(0.5f, it) })
        assertEquals(100, reportByteProgress(200, 200, 50) { assertEquals(1f, it) })

        val gate = CompletableDeferred<Unit>()
        val updates = updates(object : UpdateInstaller {
            override suspend fun download(update: Update, progress: (Float?) -> Unit) {
                progress(null)
                progress(0.4f)
                gate.await()
            }
            override fun installAfterExit(relaunch: Boolean) = Unit
        })
        updates.show(Update("1.2.0", "", "", null))
        updates.download(thenRestart = false)
        awaitTrue { (updates.state.value as? UpdateState.Downloading)?.progress == 0.4f }
        gate.complete(Unit)
        awaitTrue { updates.state.value is UpdateState.Ready }
    }

    @Test
    fun `installation progress stays on the notice when the installer runs in the app`() {
        var exited = false
        val updates = updates(object : UpdateInstaller {
            override val installsNow = true
            override suspend fun download(update: Update, progress: (Float?) -> Unit) = Unit
            override suspend fun install(progress: (Float?) -> Unit) { progress(0.25f) }
            override fun installAfterExit(relaunch: Boolean) = error("the in-app installer reports its own progress")
        }).apply { exitApp = { exited = true } }
        updates.show(Update("1.2.0", "", "", null))
        updates.download(thenRestart = true)
        awaitTrue { (updates.state.value as? UpdateState.Installing)?.progress == 0.25f }
        assertFalse(exited)
        updates.installCancelled(updates.state.value!!.update)
        assertTrue(updates.state.value is UpdateState.Ready)
    }

    @Test
    fun `restart installs right away and closes the app`() {
        server.enqueue(MockResponse().setBody(manifest()))
        val installer = FakeInstaller()
        var exited = false
        val updates = updates(installer).apply { exitApp = { exited = true } }
        updates.checkOnLaunch()
        awaitTrue { updates.state.value != null }
        updates.download(thenRestart = true)
        awaitTrue { exited }
        assertEquals(true, installer.relaunch)
        installer.relaunch = null
        updates.onExit()
        assertNull("installs once", installer.relaunch)
    }

    private class FakeInstaller(private val failWith: String? = null) : UpdateInstaller {
        @Volatile var downloaded: Update? = null
        @Volatile var relaunch: Boolean? = null

        override suspend fun download(update: Update, progress: (Float?) -> Unit) {
            progress(0.5f)
            failWith?.let { error(it) }
            downloaded = update
        }

        override fun installAfterExit(relaunch: Boolean) {
            this.relaunch = relaunch
        }
    }
}
