package com.yarmiplaytv.desktop

import com.yarmiplaytv.data.WindowsRenderer
import com.yarmiplaytv.data.WindowsRendererRuntime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowsSkiaRendererTest {
    @Test
    fun `apply sets the skiko property on windows and leaves other systems alone`() {
        val openGl = WindowsRendererRuntime.usingOpenGl
        val supported = WindowsRendererRuntime.openGlSupported
        val before = System.getProperty("skiko.renderApi")
        try {
            applyWindowsSkiaRenderer(WindowsRenderer.OPENGL, windows = false)
            assertEquals(before, System.getProperty("skiko.renderApi"))

            val props = mutableListOf<Pair<String, String>>()
            val set: (String, String) -> String? = { key, value -> props += key to value; null }
            applyWindowsSkiaRenderer(WindowsRenderer.OPENGL, windows = true, setProperty = set)
            assertEquals(listOf("skiko.renderApi" to "OPENGL"), props)
            assertTrue(WindowsRendererRuntime.usingOpenGl)

            props.clear()
            applyWindowsSkiaRenderer(WindowsRenderer.DIRECT3D, windows = true, setProperty = set)
            assertEquals("DIRECT3D", props.single().second)
            assertFalse(WindowsRendererRuntime.usingOpenGl)

            props.clear()
            applyWindowsSkiaRenderer(WindowsRenderer.OPENGL, windows = true, arch = "aarch64", setProperty = set)
            assertEquals("DIRECT3D", props.single().second)
            assertFalse(WindowsRendererRuntime.openGlSupported)
            assertFalse(WindowsRendererRuntime.usingOpenGl)
        } finally {
            WindowsRendererRuntime.usingOpenGl = openGl
            WindowsRendererRuntime.openGlSupported = supported
            if (before == null) System.clearProperty("skiko.renderApi") else System.setProperty("skiko.renderApi", before)
        }
    }
}
