package com.yarmiplaytv.player

import java.io.File

/**
 * The hinted Roboto faces libass uses for regular, italic, bold, and bold italic.
 * Copied from https://github.com/googlefonts/roboto `src/hinted` and checked against [SHA256].
 */
object RobotoFonts {
    val fileNames: List<String> = listOf(
        "Roboto-Regular.ttf",
        "Roboto-Italic.ttf",
        "Roboto-Bold.ttf",
        "Roboto-BoldItalic.ttf",
    )

    const val FAMILY = "Roboto"

    /** Writes the four faces into [directory] when they are missing or the wrong size. */
    fun install(directory: File): File {
        directory.mkdirs()
        val loader = RobotoFonts::class.java.classLoader ?: error("Roboto fonts are not on the classpath")
        for (name in fileNames) {
            val bytes = loader.getResourceAsStream("fonts/$name")?.use { it.readBytes() }
                ?: error("Missing bundled font $name")
            val target = File(directory, name)
            if (target.isFile && target.length() == bytes.size.toLong()) continue
            val temp = File(directory, "$name.tmp")
            temp.writeBytes(bytes)
            if (!temp.renameTo(target)) {
                target.writeBytes(bytes)
                temp.delete()
            }
        }
        return directory
    }
}
