package com.yarmiplaytv.desktop

import com.yarmiplaytv.AppContainer
import com.yarmiplaytv.data.desktopSettingsStore
import com.yarmiplaytv.local.FileLocalLibrary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.setMain
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.Executors

/**
 * The Windows desktop job failed RoomPanelUiTest in setMain because the previous test reset Main
 * while an app container was still reading it. The saved failure is thrown from the next setMain.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DesktopTestMainTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `a main reader is finished before the next test sets Dispatchers Main`() {
        repeat(40) {
            val main = Executors.newSingleThreadExecutor { Thread(it, "main") }.asCoroutineDispatcher()
            Dispatchers.setMain(main)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
            scope.launch {
                while (isActive) {
                    Dispatchers.Main.immediate
                }
            }
            releaseDesktopTestMain(main, listOf(scope))
        }
    }

    @Test
    fun `an app container is released before the next test sets Dispatchers Main`() {
        repeat(20) {
            val main = Executors.newSingleThreadExecutor { Thread(it, "main") }.asCoroutineDispatcher()
            Dispatchers.setMain(main)
            val storeScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
            val app = AppContainer(
                settingsStore = desktopSettingsStore(tmp.newFolder(), storeScope),
                deviceName = "test",
                appVersion = "3.7.7",
                createPlayer = { IdlePlayer() },
                createLocalLibrary = { s, scope, folders -> FileLocalLibrary(s, scope, folders, watchForChanges = false) },
            )
            releaseDesktopTestMain(main, listOf(app.scope, storeScope))
        }
    }
}
