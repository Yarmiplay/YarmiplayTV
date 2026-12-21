package com.yarmiplaytv.desktop

import org.junit.Assert.assertEquals
import org.junit.Test

class TitleBarThemeTest {
    @Test
    fun `Classic Dark uses a dark macOS title bar, Classic a light one`() {
        assertEquals("NSAppearanceNameDarkAqua", macAppearance("classic-dark"))
        assertEquals("NSAppearanceNameAqua", macAppearance("classic"))
        assertEquals("NSAppearanceNameDarkAqua", macAppearance("dark"))
        assertEquals("NSAppearanceNameAqua", macAppearance("light"))
    }
}
