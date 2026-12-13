package com.yarmiplaytv.desktop

import com.yarmiplaytv.data.AppSettings
import com.yarmiplaytv.data.desktopSettingsStore
import com.yarmiplaytv.media.SharedHttp
import com.yarmiplaytv.update.Update
import com.yarmiplaytv.update.UpdateFailedException
import com.yarmiplaytv.update.UpdateInstaller
import com.yarmiplaytv.update.Updates
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.TimeUnit

class LaunchUpdateTest {
    @get:Rule val tmp = TemporaryFolder()

    private val update = Update("1.2.0", "https://tv.yarmiplay.com/", "https://tv.yarmiplay.com/YarmiplayTV.msi", "bb")
    private val automatic = AppSettings(checkForUpdates = true, installUpdatesOnLaunch = true)

    private class FakeUi(private val skipRightAway: Boolean = false) : LaunchUpdateUi {
        @Volatile var shown: Update? = null
        @Volatile var progress: Float? = -1f
        @Volatile var closed = false

        override fun show(update: Update, skip: () -> Unit) {
            shown = update
            if (skipRightAway) skip()
        }

        override fun progress(fraction: Float?) {
            progress = fraction
        }

        override fun close() {
            closed = true
        }
    }

    private class FakeInstaller(private val download: suspend ((Float?) -> Unit) -> Unit = { it(1f) }) : UpdateInstaller {
        @Volatile var downloads = 0

        override suspend fun download(update: Update, progress: (Float?) -> Unit) {
            downloads++
            download(progress)
        }

        override fun installAfterExit(relaunch: Boolean) = Unit
    }

    private fun decide(
        settings: AppSettings = automatic,
        installer: UpdateInstaller? = FakeInstaller(),
        failedInstall: String? = null,
        ui: LaunchUpdateUi = FakeUi(),
        found: Update? = update,
        checked: () -> Unit = {},
    ) = runBlocking {
        withTimeout(10_000) { updateBeforeLaunch(settings, installer, failedInstall, ui) { checked(); found } }
    }

    @Test
    fun opensRightAwayUnlessAutomaticUpdatesCanInstall() {
        var checks = 0
        assertEquals(LaunchUpdate.None, decide(settings = AppSettings(checkForUpdates = true, installUpdatesOnLaunch = false)) { checks++ })
        assertEquals(LaunchUpdate.None, decide(settings = AppSettings(checkForUpdates = false, installUpdatesOnLaunch = true)) { checks++ })
        assertEquals("portable, store or not Windows", LaunchUpdate.None, decide(installer = null) { checks++ })
        assertEquals(0, checks)
    }

    @Test
    fun aFailedInstallDoesNotTryAgainOnTheNextStart() {
        val installer = FakeInstaller()
        var checks = 0
        assertEquals(LaunchUpdate.None, decide(installer = installer, failedInstall = "1.2.0") { checks++ })
        assertEquals(0, checks)
        assertEquals(0, installer.downloads)
    }

    @Test
    fun opensWithoutAWindowWhenUpToDate() {
        val ui = FakeUi()
        assertEquals(LaunchUpdate.None, decide(ui = ui, found = null))
        assertEquals(null, ui.shown)
    }

    @Test
    fun downloadsWithProgressAndInstalls() {
        val ui = FakeUi()
        assertEquals(LaunchUpdate.Install(update), decide(ui = ui))
        assertEquals(update, ui.shown)
        assertEquals(1f, ui.progress)
        assertTrue(ui.closed)
    }

    @Test
    fun skipOpensTheAppWithoutWaitingForTheDownload() {
        val ui = FakeUi(skipRightAway = true)
        assertEquals(LaunchUpdate.Postponed(update), decide(installer = FakeInstaller { awaitCancellation() }, ui = ui))
        assertTrue(ui.closed)
    }

    @Test
    fun aFailedCheckOpensTheAppWithTheError() {
        val result = runBlocking {
            withTimeout(10_000) {
                updateBeforeLaunch(automatic, FakeInstaller(), null, FakeUi()) {
                    throw UpdateFailedException("check", "the download page answered HTTP 503")
                }
            }
        }
        assertTrue(result is LaunchUpdate.CheckFailed)
        val message = (result as LaunchUpdate.CheckFailed).error.message.orEmpty()
        assertTrue(message.contains("Couldn't check for updates"))
        assertTrue(message.contains("HTTP 503"))
    }

    @Test
    fun aFailedDownloadOpensTheAppWithTheError() {
        val ui = FakeUi()
        val result = decide(installer = FakeInstaller { error("checksum mismatch") }, ui = ui)
        assertTrue(result is LaunchUpdate.Postponed)
        assertEquals("checksum mismatch", (result as LaunchUpdate.Postponed).error?.message)
        assertTrue(ui.closed)
    }

    @Test
    fun relaunchKeepsTheArguments() {
        assertEquals("--room movie-night", windowsCommandLine(listOf("--room", "movie-night")))
        assertEquals(
            "--name \"Living room\" \"C:\\Videos\\My film.mkv\" \"C:\\My Clips\\\\\" \"say \\\"hi\\\"\" \"\"",
            windowsCommandLine(listOf("--name", "Living room", "C:\\Videos\\My film.mkv", "C:\\My Clips\\", "say \"hi\"", "")),
        )
        assertEquals("C:\\a\\b.mkv", windowsCommandLine(listOf("C:\\a\\b.mkv")))
        assertEquals("", windowsCommandLine(emptyList()))
        val spaced = listOf("--silent", "--dir", "C:\\Users\\Dor Farhi\\AppData\\Local\\YarmiplayTV")
        assertEquals(spaced, splitWindowsCommandLine(windowsCommandLine(spaced)))
        assertEquals(
            listOf("--name", "Living room", "C:\\Videos\\My film.mkv", "C:\\My Clips\\", "say \"hi\"", ""),
            splitWindowsCommandLine(windowsCommandLine(listOf("--name", "Living room", "C:\\Videos\\My film.mkv", "C:\\My Clips\\", "say \"hi\"", ""))),
        )
    }

    @Test
    fun startupCheckWaitsFifteenSecondsAndRechecksAfterSixHours() {
        assertEquals(15L, LAUNCH_CHECK_TIMEOUT_SECONDS)
        assertEquals(1_500L, LAUNCH_CHECK_RETRY_DELAY_MS)
        assertEquals(6L * 60 * 60 * 1000, LAUNCH_UPDATE_RECHECK_MS)
        assertEquals(15_000, launchCheckClient().callTimeoutMillis)
    }

    /**
     * A cold fetch that blows the old 5s budget still completes on the startup client.
     * That old timeout is what the banner used to quote.
     */
    @Test
    fun aColdFetchPastFiveSecondsSucceedsWithinFifteen() {
        val slow = MockWebServer()
        slow.start()
        try {
            slow.enqueue(MockResponse().setHeadersDelay(6, TimeUnit.SECONDS).setBody("late"))
            val old = SharedHttp.base.newBuilder().callTimeout(5, TimeUnit.SECONDS).build()
            val started = System.nanoTime()
            val timedOut = runCatching {
                old.newCall(Request.Builder().url(slow.url("/version.json")).build()).execute().use { it.body?.string() }
            }
            val elapsedMs = (System.nanoTime() - started) / 1_000_000
            assertTrue(timedOut.isFailure)
            assertTrue("elapsed ${elapsedMs}ms, error ${timedOut.exceptionOrNull()?.message}", elapsedMs in 4_000L..8_000L)
            assertTrue(timedOut.exceptionOrNull()?.message.orEmpty().contains("timeout", ignoreCase = true))
        } finally {
            slow.shutdown()
        }

        val warmed = MockWebServer()
        warmed.start()
        try {
            warmed.enqueue(MockResponse().setHeadersDelay(6, TimeUnit.SECONDS).setBody("late"))
            val started = System.nanoTime()
            launchCheckClient().newCall(Request.Builder().url(warmed.url("/version.json")).build()).execute().use { response ->
                assertEquals(200, response.code)
                assertEquals("late", response.body?.string())
            }
            val elapsedMs = (System.nanoTime() - started) / 1_000_000
            assertTrue("elapsed ${elapsedMs}ms", elapsedMs in 5_500L..12_000L)
        } finally {
            warmed.shutdown()
        }
    }

    @Test
    fun aFailedStartupCheckShowsNoBannerWhenTheRetrySucceeds() = runBlocking {
        val (updates, scope) = testUpdates()
        try {
            val first = updateBeforeLaunch(automatic, FakeInstaller(), null, FakeUi()) {
                throw UpdateFailedException("check", "timeout")
            }
            assertTrue(first is LaunchUpdate.CheckFailed)
            var rechecks = 0
            retryFailedLaunchCheck(
                delayMillis = 0,
                recheckMillis = 0,
                retry = { null },
                showProblem = updates::showProblem,
                showUpdate = { updates.show(it) },
                startBackgroundRecheck = { rechecks++ },
            )
            assertNull(updates.problem.value)
            assertNull(updates.state.value)
            assertEquals(1, rechecks)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun aFailedStartupCheckShowsTheUpdateInsteadOfTheBannerWhenTheRetryFindsOne() = runBlocking {
        val (updates, scope) = testUpdates()
        try {
            retryFailedLaunchCheck(
                delayMillis = 0,
                recheckMillis = 0,
                retry = { update },
                showProblem = updates::showProblem,
                showUpdate = { updates.show(it) },
                startBackgroundRecheck = {},
            )
            assertNull(updates.problem.value)
            assertEquals(update, updates.state.value?.update)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun aDismissedUpdateFromTheRetryStaysHidden() = runBlocking {
        var shown = false
        var problem: String? = null
        retryFailedLaunchCheck(
            delayMillis = 0,
            recheckMillis = 0,
            retry = { update },
            dismissedVersion = { update.version },
            showProblem = { problem = it },
            showUpdate = { shown = true },
            startBackgroundRecheck = {},
        )
        assertNull(problem)
        assertFalse(shown)
    }

    @Test
    fun bothAttemptsFailingShowsTheBannerAfterTheRetryAndKeepsTheRecheck() = runBlocking {
        val (updates, scope) = testUpdates()
        val events = mutableListOf<String>()
        val retryEntered = kotlinx.coroutines.CompletableDeferred<Unit>()
        val releaseRetry = kotlinx.coroutines.CompletableDeferred<Unit>()
        try {
            val job = launch {
                retryFailedLaunchCheck(
                    delayMillis = 0,
                    recheckMillis = 0,
                    retry = {
                        events += "retry"
                        retryEntered.complete(Unit)
                        releaseRetry.await()
                        throw UpdateFailedException("check", "timeout")
                    },
                    showProblem = {
                        events += "banner"
                        updates.showProblem(it)
                    },
                    showUpdate = { updates.show(it) },
                    startBackgroundRecheck = { events += "recheck" },
                )
            }
            withTimeout(5_000) { retryEntered.await() }
            assertEquals(listOf("retry"), events.toList())
            assertNull(updates.problem.value)
            releaseRetry.complete(Unit)
            job.join()
            assertEquals(listOf("retry", "banner", "recheck"), events)
            assertEquals("Couldn't check for updates: timeout", updates.problem.value)
            assertNull(updates.state.value)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun cancellingTheRetryDoesNotShowTheBanner() = runBlocking {
        var banner = false
        var rechecks = 0
        val job = launch {
            retryFailedLaunchCheck(
                delayMillis = 5_000,
                recheckMillis = 0,
                retry = { null },
                showProblem = { banner = true },
                showUpdate = { banner = true },
                startBackgroundRecheck = { rechecks++ },
            )
        }
        delay(40)
        job.cancel()
        job.join()
        assertFalse(banner)
        assertEquals(0, rechecks)
    }

    private fun testUpdates(): Pair<Updates, CoroutineScope> {
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val store = desktopSettingsStore(tmp.newFolder("settings"), scope)
        return Updates(scope, store, "3.7.6") to scope
    }
}
