package com.yarmiplaytv.update

import com.yarmiplaytv.DeviceKind
import com.yarmiplaytv.data.SettingsStore

/** The home screen's "What's new" card, shown once after an update. */
object WhatsNew {
    /** The version whose notes the card shows, or null: after an update from [lastSeen], when [current] has notes. */
    fun cardVersion(lastSeen: String, current: String, notes: (String) -> ReleaseNote? = ReleaseNotes::of): String? =
        current.takeIf { lastSeen.isNotEmpty() && AppVersions.isNewer(current, lastSeen) && notes(current) != null }

    /** A fresh install has nothing new to tell: it only remembers this version, without a card. */
    suspend fun onLaunch(store: SettingsStore, current: String) {
        if (store.current().lastSeenVersion.isEmpty()) store.saveLastSeenVersion(current)
    }

    /** Every name a paragraph's label can use; whatsNew.ts has the same ones. */
    private val LABELS = setOf("android", "android tv", "phones", "tablets", "computers", "windows", "macos", "linux", "web")

    /** The labels that mean this device. */
    fun labels(kind: DeviceKind, osName: String = System.getProperty("os.name").orEmpty()): Set<String> = when (kind) {
        DeviceKind.TV -> setOf("android", "android tv")
        DeviceKind.PHONE -> setOf("android", "phones")
        DeviceKind.TABLET -> setOf("android", "tablets")
        DeviceKind.DESKTOP -> setOf(
            "computers",
            when {
                osName.startsWith("Windows", ignoreCase = true) -> "windows"
                osName.startsWith("Mac", ignoreCase = true) -> "macos"
                else -> "linux"
            },
        )
    }

    /**
     * The [paragraphs] about a device with these [labels], for the card. One that starts with a label ("Linux: …",
     * "Windows and Linux: …") is only about those devices, and loses the label; any other is about every device.
     */
    fun forDevice(paragraphs: List<String>, labels: Set<String>): List<String> = paragraphs.mapNotNull { text ->
        val names = text.substringBefore(": ", "").lowercase().split(", ", " and ").toSet()
        when {
            names.isEmpty() || !LABELS.containsAll(names) -> text
            names.any { it in labels } -> text.substringAfter(": ").replaceFirstChar(Char::uppercase)
            else -> null
        }
    }
}
