package com.yarmiplaytv.desktop

import androidx.compose.ui.graphics.Color
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import com.yarmiplaytv.ui.theme.AppTheme
import com.yarmiplaytv.ui.theme.Palette
import com.yarmiplaytv.ui.theme.Palettes
import java.awt.Window
import java.nio.charset.StandardCharsets

/**
 * Title bars that follow the app's theme. Windows gets a dark or light caption, and Classic / Classic Dark
 * also paint the caption, text and border in that palette so both Syncplay-style windows match. macOS uses
 * apple.awt.application.appearance ([macAppearance]); Linux asks GTK for a dark or light title bar.
 */
internal fun useTitleBarTheme(window: Window, palette: Palette) {
    val dark = !palette.isLight
    window.background = palette.awtBackground()
    when {
        isWindows -> windowsTitleBar(window, dark, palette)
        isLinux -> linuxTitleBar(window, dark)
        isMac -> macTitleBar(dark)
    }
}

/** macOS's window appearance for the saved [theme] (the value of apple.awt.application.appearance). */
internal fun macAppearance(theme: String): String = when (AppTheme.of(theme)) {
    AppTheme.LIGHT, AppTheme.CLASSIC -> "NSAppearanceNameAqua"
    AppTheme.SYSTEM -> "system"
    AppTheme.LILAC, AppTheme.DARK, AppTheme.NOIRE, AppTheme.MONOCHROME, AppTheme.EMBER, AppTheme.SNOW, AppTheme.GRASS, AppTheme.SKY, AppTheme.CLASSIC_DARK -> "NSAppearanceNameDarkAqua"
}

/** Apply the saved theme's macOS appearance, including after the first window if the theme changes. */
internal fun applyMacAppearance(theme: String) {
    if (!isMac) return
    System.setProperty("apple.awt.application.appearance", macAppearance(theme))
}

private fun windowsTitleBar(window: Window, dark: Boolean, palette: Palette) {
    runCatching {
        val hwnd = Native.getWindowPointer(window) ?: return
        val value = IntByReference(if (dark) 1 else 0)
        val dwm = Dwmapi.INSTANCE
        // Windows 10 before 20H1 knows the attribute by its pre-release number.
        if (dwm.DwmSetWindowAttribute(hwnd, DWMWA_USE_IMMERSIVE_DARK_MODE, value, 4) != 0) {
            dwm.DwmSetWindowAttribute(hwnd, DWMWA_USE_IMMERSIVE_DARK_MODE_OLD, value, 4)
        }
        val classic = palette == Palettes.Classic || palette == Palettes.ClassicDark
        val caption = IntByReference(if (classic) palette.colorRef(palette.background) else DWMWA_COLOR_DEFAULT)
        val text = IntByReference(if (classic) palette.colorRef(palette.text) else DWMWA_COLOR_DEFAULT)
        val border = IntByReference(if (classic) palette.colorRef(palette.background) else DWMWA_COLOR_DEFAULT)
        dwm.DwmSetWindowAttribute(hwnd, DWMWA_CAPTION_COLOR, caption, 4)
        dwm.DwmSetWindowAttribute(hwnd, DWMWA_TEXT_COLOR, text, 4)
        dwm.DwmSetWindowAttribute(hwnd, DWMWA_BORDER_COLOR, border, 4)
        // The frame is only redrawn in the new colours when told it changed.
        User32.INSTANCE.SetWindowPos(
            hwnd, null, 0, 0, 0, 0,
            User32.SWP_NOSIZE or User32.SWP_NOMOVE or User32.SWP_NOZORDER or SWP_NOACTIVATE or User32.SWP_FRAMECHANGED,
        )
    }
}

private fun linuxTitleBar(window: Window, dark: Boolean) {
    runCatching {
        val x11 = X11.INSTANCE ?: return
        val display = x11.XOpenDisplay(null) ?: return
        try {
            val xid = Native.getWindowID(window)
            if (xid == 0L) return
            val variant = x11.XInternAtom(display, "_GTK_THEME_VARIANT", false)
            val utf8 = x11.XInternAtom(display, "UTF8_STRING", false)
            val value = if (dark) "dark" else "light"
            val bytes = value.toByteArray(StandardCharsets.UTF_8)
            x11.XChangeProperty(display, xid, variant, utf8, 8, X11.PROP_MODE_REPLACE, bytes, bytes.size)
            x11.XFlush(display)
        } finally {
            x11.XCloseDisplay(display)
        }
    }
}

private fun macTitleBar(dark: Boolean) {
    System.setProperty(
        "apple.awt.application.appearance",
        if (dark) "NSAppearanceNameDarkAqua" else "NSAppearanceNameAqua",
    )
}

private fun Palette.awtBackground() = java.awt.Color(background.red, background.green, background.blue)

/** Windows COLORREF is 0x00BBGGRR. */
private fun Palette.colorRef(color: Color): Int {
    val r = (color.red * 255f).toInt().coerceIn(0, 255)
    val g = (color.green * 255f).toInt().coerceIn(0, 255)
    val b = (color.blue * 255f).toInt().coerceIn(0, 255)
    return r or (g shl 8) or (b shl 16)
}

@Suppress("FunctionName")
private interface Dwmapi : StdCallLibrary {
    fun DwmSetWindowAttribute(hwnd: Pointer, attribute: Int, value: IntByReference, size: Int): Int

    companion object {
        val INSTANCE: Dwmapi by lazy { Native.load("dwmapi", Dwmapi::class.java) }
    }
}

@Suppress("FunctionName")
private interface X11 : com.sun.jna.Library {
    fun XOpenDisplay(name: String?): Pointer?
    fun XCloseDisplay(display: Pointer): Int
    fun XInternAtom(display: Pointer, name: String, onlyIfExists: Boolean): Long
    fun XChangeProperty(
        display: Pointer,
        window: Long,
        property: Long,
        type: Long,
        format: Int,
        mode: Int,
        data: ByteArray,
        nElements: Int,
    ): Int
    fun XFlush(display: Pointer): Int

    companion object {
        const val PROP_MODE_REPLACE = 0
        val INSTANCE: X11? by lazy {
            runCatching {
                NativeLibrary.getInstance("X11")
                Native.load("X11", X11::class.java)
            }.getOrNull()
        }
    }
}

private const val DWMWA_USE_IMMERSIVE_DARK_MODE = 20
private const val DWMWA_USE_IMMERSIVE_DARK_MODE_OLD = 19
private const val DWMWA_BORDER_COLOR = 34
private const val DWMWA_CAPTION_COLOR = 35
private const val DWMWA_TEXT_COLOR = 36
private const val DWMWA_COLOR_DEFAULT = 0xFFFFFFFF.toInt()
private const val SWP_NOACTIVATE = 0x0010

internal val isLinux = System.getProperty("os.name").startsWith("Linux")
internal val isMac = System.getProperty("os.name").startsWith("Mac")
