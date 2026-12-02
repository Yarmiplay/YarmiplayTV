package com.yarmiplaytv.desktop

import com.yarmiplaytv.data.GsyncReport
import com.yarmiplaytv.data.WindowsRenderer
import com.yarmiplaytv.data.WindowsRendererRuntime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NvidiaGsyncTest {
    @Test
    fun `vrr info matches NVIDIA's NV_GET_VRR_INFO_V1`() {
        // sizeof(NV_GET_VRR_INFO_V1) is 24; the version word is sizeof | (1 << 16).
        assertEquals(0x00010018, NV_GET_VRR_INFO_VERSION)
        assertEquals(24, NV_GET_VRR_INFO_BYTES)
        assertTrue(vrrEnabledFlag(1))
        assertTrue(vrrEnabledFlag(0x80000001.toInt()))
        assertFalse(vrrEnabledFlag(0))
        assertFalse(vrrEnabledFlag(2))
    }

    @Test
    fun `missing driver is unknown, not off`() {
        assertEquals(GsyncReport.UNKNOWN, gsyncFromSession(null))
    }

    @Test
    fun `a failed initialize is unknown and the session is closed`() {
        var closed = false
        val session = object : NvapiSession {
            override fun initialize() = -6
            override fun displayVrr(index: Int) = error("not enumerated")
            override fun close() { closed = true }
        }
        assertEquals(GsyncReport.UNKNOWN, gsyncFromSession(session))
        assertTrue(closed)
    }

    @Test
    fun `one enabled display means g-sync is on`() {
        assertEquals(GsyncReport.ON, gsyncFromSession(scripted(DisplayVrr.Read(false), DisplayVrr.Read(true))))
    }

    @Test
    fun `every answered display off means g-sync is off`() {
        assertEquals(GsyncReport.OFF, gsyncFromSession(scripted(DisplayVrr.Read(false), DisplayVrr.Read(false))))
    }

    @Test
    fun `no successful read stays unknown`() {
        assertEquals(GsyncReport.UNKNOWN, gsyncFromSession(scripted()))
        assertEquals(GsyncReport.UNKNOWN, gsyncFromSession(scripted(DisplayVrr.Unreadable, DisplayVrr.Unreadable)))
    }

    @Test
    fun `apply sets the skiko property on windows and leaves other systems alone`() {
        val gsync = WindowsRendererRuntime.gsync
        val openGl = WindowsRendererRuntime.usingOpenGl
        val supported = WindowsRendererRuntime.openGlSupported
        val before = System.getProperty("skiko.renderApi")
        try {
            var probed = false
            applyWindowsSkiaRenderer(
                WindowsRenderer.OPENGL,
                windows = false,
                probe = { probed = true; GsyncReport.ON },
            )
            assertFalse(probed)
            assertEquals(before, System.getProperty("skiko.renderApi"))

            val props = mutableListOf<Pair<String, String>>()
            val set: (String, String) -> String? = { key, value -> props += key to value; null }
            applyWindowsSkiaRenderer(WindowsRenderer.AUTO, windows = true, probe = { GsyncReport.ON }, setProperty = set)
            assertEquals(listOf("skiko.renderApi" to "OPENGL"), props)
            assertEquals(GsyncReport.ON, WindowsRendererRuntime.gsync)
            assertTrue(WindowsRendererRuntime.usingOpenGl)

            props.clear()
            applyWindowsSkiaRenderer(WindowsRenderer.AUTO, windows = true, probe = { GsyncReport.UNKNOWN }, setProperty = set)
            assertEquals("DIRECT3D", props.single().second)
            assertFalse(WindowsRendererRuntime.usingOpenGl)

            props.clear()
            applyWindowsSkiaRenderer(WindowsRenderer.DIRECT3D, windows = true, probe = { GsyncReport.ON }, setProperty = set)
            assertEquals("DIRECT3D", props.single().second)

            props.clear()
            applyWindowsSkiaRenderer(WindowsRenderer.AUTO, windows = true, probe = { error("probe failed") }, setProperty = set)
            assertEquals("DIRECT3D", props.single().second)
            assertEquals(GsyncReport.UNKNOWN, WindowsRendererRuntime.gsync)

            props.clear()
            applyWindowsSkiaRenderer(WindowsRenderer.OPENGL, windows = true, probe = { error("probe failed") }, setProperty = set)
            assertEquals("OPENGL", props.single().second)

            props.clear()
            applyWindowsSkiaRenderer(WindowsRenderer.OPENGL, windows = true, arch = "aarch64", probe = { GsyncReport.ON }, setProperty = set)
            assertEquals("DIRECT3D", props.single().second)
            assertFalse(WindowsRendererRuntime.openGlSupported)
        } finally {
            WindowsRendererRuntime.gsync = gsync
            WindowsRendererRuntime.usingOpenGl = openGl
            WindowsRendererRuntime.openGlSupported = supported
            if (before == null) System.clearProperty("skiko.renderApi") else System.setProperty("skiko.renderApi", before)
        }
    }

    private fun scripted(vararg displays: DisplayVrr) = object : NvapiSession {
        override fun initialize() = 0
        override fun displayVrr(index: Int): DisplayVrr = displays.getOrNull(index) ?: DisplayVrr.End
        override fun close() = Unit
    }
}
