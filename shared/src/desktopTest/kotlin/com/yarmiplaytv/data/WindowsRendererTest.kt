package com.yarmiplaytv.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WindowsRendererTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `auto uses opengl only when g-sync is reported on`() {
        assertTrue(windowsRendererUsesOpenGl(WindowsRenderer.AUTO, GsyncReport.ON))
        assertFalse(windowsRendererUsesOpenGl(WindowsRenderer.AUTO, GsyncReport.OFF))
        assertFalse(windowsRendererUsesOpenGl(WindowsRenderer.AUTO, GsyncReport.UNKNOWN))
        assertTrue(windowsRendererUsesOpenGl(WindowsRenderer.OPENGL, GsyncReport.OFF))
        assertFalse(windowsRendererUsesOpenGl(WindowsRenderer.DIRECT3D, GsyncReport.ON))
        assertEquals("OPENGL", skiaRenderApiName(WindowsRenderer.AUTO, GsyncReport.ON))
        assertEquals("DIRECT3D", skiaRenderApiName(WindowsRenderer.AUTO, GsyncReport.UNKNOWN))
        assertEquals("OPENGL", skiaRenderApiName(WindowsRenderer.OPENGL, GsyncReport.UNKNOWN))
        assertEquals("DIRECT3D", skiaRenderApiName(WindowsRenderer.DIRECT3D, GsyncReport.ON))
        assertEquals("DIRECT3D", skiaRenderApiName(WindowsRenderer.OPENGL, GsyncReport.ON, openGlSupported = false))
        assertFalse(windowsOpenGlSupported("aarch64"))
        assertFalse(windowsOpenGlSupported("arm64"))
        assertTrue(windowsOpenGlSupported("amd64"))
    }

    @Test
    fun `an unknown saved value stays on auto`() {
        assertEquals(WindowsRenderer.AUTO, WindowsRenderer.fromKey(null))
        assertEquals(WindowsRenderer.AUTO, WindowsRenderer.fromKey("nope"))
        assertEquals(WindowsRenderer.OPENGL, WindowsRenderer.fromKey("opengl"))
    }

    @Test
    fun `a change that is already the running renderer does not ask for a restart`() {
        val same = windowsRendererMessages(WindowsRenderer.AUTO, GsyncReport.ON, usingOpenGl = true, canRestart = true)
        assertNull(same.restart)
        assertEquals("This window is using OpenGL.", same.active)
        assertTrue(same.gsync.contains("G-SYNC is on"))

        val off = windowsRendererMessages(WindowsRenderer.AUTO, GsyncReport.OFF, usingOpenGl = false, canRestart = true)
        assertNull(off.restart)
        assertTrue(off.gsync.contains("not on"))

        val unknown = windowsRendererMessages(WindowsRenderer.AUTO, GsyncReport.UNKNOWN, usingOpenGl = false, canRestart = false)
        assertNull(unknown.restart)
        assertTrue(unknown.gsync.contains("Couldn't tell"))
        assertTrue(unknown.gsync.contains("Choose On"))
    }

    @Test
    fun `a different renderer says to restart, or to quit when this process cannot relaunch`() {
        val packaged = windowsRendererMessages(WindowsRenderer.OPENGL, GsyncReport.OFF, usingOpenGl = false, canRestart = true)
        assertTrue(packaged.restart!!.startsWith("Restart YarmiplayTV"))
        assertTrue(packaged.restart.contains("Direct3D"))
        assertNull(packaged.active)

        val dev = windowsRendererMessages(WindowsRenderer.DIRECT3D, GsyncReport.ON, usingOpenGl = true, canRestart = false)
        assertTrue(dev.restart!!.startsWith("Quit YarmiplayTV"))
        assertTrue(dev.restart.contains("OpenGL"))

        val arm = windowsRendererMessages(WindowsRenderer.OPENGL, GsyncReport.ON, usingOpenGl = false, canRestart = true, openGlSupported = false)
        assertNull(arm.restart)
        assertTrue(arm.active!!.contains("isn't available"))
    }

    @Test
    fun `the choice survives a restart and defaults to auto`() = runBlocking {
        val dir = tmp.newFolder("renderer")
        val first = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val store = desktopSettingsStore(dir, first)
        assertEquals(WindowsRenderer.AUTO, store.current().windowsRenderer)
        store.saveWindowsRenderer(WindowsRenderer.DIRECT3D)
        first.coroutineContext.job.cancelAndJoin()

        val second = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val loaded = desktopSettingsStore(dir, second).current().windowsRenderer
        second.cancel()
        assertEquals(WindowsRenderer.DIRECT3D, loaded)
    }
}
