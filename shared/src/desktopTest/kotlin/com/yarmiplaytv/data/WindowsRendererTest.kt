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
    fun `opengl is the default and direct3d is the other choice`() {
        assertTrue(windowsRendererUsesOpenGl(WindowsRenderer.OPENGL))
        assertFalse(windowsRendererUsesOpenGl(WindowsRenderer.DIRECT3D))
        assertEquals("OPENGL", skiaRenderApiName(WindowsRenderer.OPENGL))
        assertEquals("DIRECT3D", skiaRenderApiName(WindowsRenderer.DIRECT3D))
        assertEquals("DIRECT3D", skiaRenderApiName(WindowsRenderer.OPENGL, openGlSupported = false))
        assertFalse(windowsOpenGlSupported("aarch64"))
        assertFalse(windowsOpenGlSupported("arm64"))
        assertTrue(windowsOpenGlSupported("amd64"))
    }

    @Test
    fun `a saved auto or on becomes opengl, and off becomes direct3d`() {
        assertEquals(WindowsRenderer.OPENGL, WindowsRenderer.fromKey(null))
        assertEquals(WindowsRenderer.OPENGL, WindowsRenderer.fromKey("auto"))
        assertEquals(WindowsRenderer.OPENGL, WindowsRenderer.fromKey("on"))
        assertEquals(WindowsRenderer.OPENGL, WindowsRenderer.fromKey("opengl"))
        assertEquals(WindowsRenderer.OPENGL, WindowsRenderer.fromKey("nope"))
        assertEquals(WindowsRenderer.DIRECT3D, WindowsRenderer.fromKey("off"))
        assertEquals(WindowsRenderer.DIRECT3D, WindowsRenderer.fromKey("direct3d"))
    }

    @Test
    fun `the log names the setting, and an environment override or windows arm`() {
        assertEquals(
            "Skiko OPENGL (setting OpenGL)",
            windowsRendererLog(WindowsRenderer.OPENGL, "OPENGL", openGlSupported = true, envOverride = null),
        )
        assertEquals(
            "Skiko DIRECT3D (setting Direct3D)",
            windowsRendererLog(WindowsRenderer.DIRECT3D, "DIRECT3D", openGlSupported = true, envOverride = ""),
        )
        val overridden = windowsRendererLog(WindowsRenderer.OPENGL, "OPENGL", openGlSupported = true, envOverride = "DIRECT3D")
        assertTrue(overridden.contains("setting OpenGL"))
        assertTrue(overridden.contains("SKIKO_RENDER_API=DIRECT3D overrides the property"))
        val arm = windowsRendererLog(WindowsRenderer.OPENGL, "DIRECT3D", openGlSupported = false, envOverride = null)
        assertTrue(arm.startsWith("Skiko DIRECT3D"))
        assertTrue(arm.contains("Windows ARM"))
    }

    @Test
    fun `a change that is already the running renderer does not ask for a restart`() {
        val same = windowsRendererMessages(WindowsRenderer.OPENGL, usingOpenGl = true, canRestart = true)
        assertNull(same.restart)
        assertEquals("This window is using OpenGL.", same.active)

        val off = windowsRendererMessages(WindowsRenderer.DIRECT3D, usingOpenGl = false, canRestart = true)
        assertNull(off.restart)
        assertEquals("This window is using Direct3D.", off.active)
    }

    @Test
    fun `a different renderer says to restart, or to quit when this process cannot relaunch`() {
        val packaged = windowsRendererMessages(WindowsRenderer.OPENGL, usingOpenGl = false, canRestart = true)
        assertTrue(packaged.restart!!.startsWith("Restart YarmiplayTV"))
        assertTrue(packaged.restart.contains("Direct3D"))
        assertNull(packaged.active)

        val dev = windowsRendererMessages(WindowsRenderer.DIRECT3D, usingOpenGl = true, canRestart = false)
        assertTrue(dev.restart!!.startsWith("Quit YarmiplayTV"))
        assertTrue(dev.restart.contains("OpenGL"))

        val arm = windowsRendererMessages(WindowsRenderer.OPENGL, usingOpenGl = false, canRestart = true, openGlSupported = false)
        assertNull(arm.restart)
        assertTrue(arm.active!!.contains("isn't available"))
    }

    @Test
    fun `the choice survives a restart and defaults to opengl`() = runBlocking {
        val dir = tmp.newFolder("renderer")
        val first = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val store = desktopSettingsStore(dir, first)
        assertEquals(WindowsRenderer.OPENGL, store.current().windowsRenderer)
        store.saveWindowsRenderer(WindowsRenderer.DIRECT3D)
        first.coroutineContext.job.cancelAndJoin()

        val second = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val loaded = desktopSettingsStore(dir, second).current().windowsRenderer
        second.cancel()
        assertEquals(WindowsRenderer.DIRECT3D, loaded)
    }
}
