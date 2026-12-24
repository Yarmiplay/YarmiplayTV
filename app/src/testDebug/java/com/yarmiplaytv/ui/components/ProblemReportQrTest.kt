package com.yarmiplaytv.ui.components

import com.yarmiplaytv.ui.shared.problemReportUrl
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProblemReportQrTest {
    @Test
    fun `the longest report still makes a code a phone can scan off the TV`() {
        val modules = qrModules(problemReportUrl("10.10.100", "Android 14, " + "Manufacturer Model ".repeat(3) + "(tv)", "Couldn't open the file. ".repeat(40)))
        assertNotNull(modules)
        // 280 dp for the code and its margin: at least 2 dp (4 pixels on a 1080p TV) a square.
        assertTrue("${modules!!.size} squares wide", modules.size + 8 <= 140)
    }
}
