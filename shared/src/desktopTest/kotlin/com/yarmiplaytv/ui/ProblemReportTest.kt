package com.yarmiplaytv.ui

import com.yarmiplaytv.ui.shared.problemReportUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI

class ProblemReportTest {
    private fun body(error: String?): String {
        val uri = URI(problemReportUrl("3.7.24", "Android 14, Sony BRAVIA (tv)", error))
        assertEquals("/Yarmiplay/YarmiplayTV/issues/new", uri.path)
        return uri.query.removePrefix("body=")
    }

    @Test
    fun `the form names the version, the device and the last error`() {
        val text = body("Connection   reset")
        assertTrue(text, "**Version:** YarmiplayTV 3.7.24" in text)
        assertTrue(text, "**Device:** Android 14, Sony BRAVIA (tv)" in text)
        assertTrue(text, "**Last playback error:** Connection reset" in text)
        assertFalse("nothing failed", "playback error" in body(null))
    }

    @Test
    fun `nothing in the error names a server, a file or a folder`() {
        val text = body(
            "https://jf.example.org/v?api_key=abc at 192.168.1.4:8096, home.duckdns.org's certificate, " +
                "C:\\Users\\Sam\\x, /home/sam/Videos, Secret.Show.S01E01.mkv",
        )
        // Windows and Unix paths with spaces, and what Java and Android say about a host they can't reach.
        val more = listOf(
            "C:\\Users\\Sam Smith\\My Show.mkv (Access is denied)", "/home/sam/My Show 1.mkv: No such file",
            "Unable to resolve host \"sams-pc\": No address", "Failed to connect to sams-pc/10.0.0.5:8096", "can't find 'sams-pc' here",
        ).map(::body)
        more.forEach { line -> listOf("Smith", "Show", "sams-pc", "10.0", "home/").forEach { assertFalse("$it in $line", it in line) } }
        assertTrue(more[3], "Failed to connect to (removed)" in more[3])
        assertTrue("an apostrophe isn't a quote", "Couldn't open it, it's gone" in body("Couldn't open it, it's gone"))
        listOf("example", "abc", "192.168", "duckdns", "Sam", "sam/", "Secret").forEach { assertFalse("$it in $text", it in text) }
    }
}
