package com.yarmiplaytv.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

class RobotoFontsTest {
    @Test
    fun bundledFacesMatchThePinnedSha256() {
        val loader = RobotoFonts::class.java.classLoader
        val expected = loader.getResourceAsStream("fonts/SHA256SUMS")!!.bufferedReader().use { reader ->
            reader.readLines().filter { it.isNotBlank() }.associate { line ->
                val (hash, name) = line.trim().split(Regex("\\s+"), limit = 2)
                name to hash
            }
        }
        assertEquals(RobotoFonts.fileNames.toSet(), expected.keys)
        for (name in RobotoFonts.fileNames) {
            val bytes = loader.getResourceAsStream("fonts/$name")!!.use { it.readBytes() }
            assertEquals(name, expected.getValue(name), sha256(bytes))
        }
        val license = loader.getResourceAsStream("fonts/LICENSE")!!.bufferedReader().use { it.readText() }
        assertTrue(license.contains("Apache License"))
        assertTrue(license.contains("Copyright 2015 Google Inc."))
    }

    @Test
    fun installWritesEachFaceOnce() {
        val dir = File(System.getProperty("java.io.tmpdir"), "yarmiplaytv-roboto-test-${System.nanoTime()}")
        try {
            RobotoFonts.install(dir)
            RobotoFonts.install(dir)
            for (name in RobotoFonts.fileNames) {
                val file = File(dir, name)
                assertTrue(file.isFile)
                assertTrue(file.length() > 100_000)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
