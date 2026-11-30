package com.yarmiplaytv.player

import android.content.ContentValues
import android.content.Context
import android.hardware.display.DisplayManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.view.Display
import java.io.File
import java.io.IOException
import kotlin.concurrent.thread

/**
 * Follows this app's own logcat (Android lets an app read its own process's log without any permission), so debug
 * mode can show on screen what `adb logcat` would: mpv, AudioTrack, MediaCodec and the app's lines alike. It starts
 * with the newest [BACKLOG] lines already in the log, so what happened before debug mode was turned on is there too.
 */
internal class LogcatTail(private val onLine: (String) -> Unit) {
    @Volatile private var process: Process? = null

    val running: Boolean get() = process?.isAlive == true

    /** False when logcat couldn't be started; the caller then keeps mpv's own log instead. */
    fun start(): Boolean {
        if (running) return true
        val started = runCatching {
            ProcessBuilder("logcat", "-v", "time", "--pid=${android.os.Process.myPid()}", "-T", BACKLOG.toString())
                .redirectErrorStream(true)
                .start()
        }.getOrElse { return false }
        process = started
        thread(isDaemon = true, name = "debug-logcat") {
            runCatching { started.inputStream.bufferedReader().forEachLine(onLine) }
        }
        return true
    }

    fun stop() {
        process?.destroy()
        process = null
    }

    private companion object {
        const val BACKLOG = 500
    }
}

/** What the device says about its audio and display, for the debug panel; read once when debug mode starts. */
internal object DeviceDebugFacts {
    fun read(context: Context): List<Pair<String, String>> = buildList {
        add("Device" to "${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
        add("Android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.DISPLAY}, ${Build.SUPPORTED_ABIS.joinToString(",")}")
        add("Surround setting" to surroundSetting(context))
        add("HDMI bitstreams" to runCatching { HdmiAudio.describe(HdmiAudio.reportedEncodings(context)) }.getOrElse { "? (${it.message})" })
        val audio = context.getSystemService(AudioManager::class.java)
        if (audio != null) {
            add(
                "Mixer" to "${audio.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE) ?: "?"} Hz, " +
                    "${audio.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER) ?: "?"} frames/buffer",
            )
            // Phone-call routes can't play media; the rest is where the sound can go.
            audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                .filterNot { it.type == AudioDeviceInfo.TYPE_TELEPHONY || it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
                .forEachIndexed { i, device -> add("Output ${i + 1}" to describe(device)) }
        }
        add("Display" to display(context))
    }

    /** Android TV's Settings > Sound > Surround sound choice; it decides which bitstreams the system lets through. */
    private fun surroundSetting(context: Context): String {
        val value = runCatching { Settings.Global.getInt(context.contentResolver, "encoded_surround_output", -1) }.getOrDefault(-1)
        val name = when (value) {
            0 -> "auto"
            1 -> "never"
            2 -> "always"
            3 -> "manual"
            else -> "not set"
        }
        val manual = runCatching { Settings.Global.getString(context.contentResolver, "encoded_surround_output_enabled_formats") }.getOrNull()
        return if (value == 3 && !manual.isNullOrEmpty()) "$name ($manual)" else name
    }

    private fun describe(device: AudioDeviceInfo): String {
        val parts = mutableListOf(typeName(device.type))
        device.productName?.toString()?.takeIf { it.isNotBlank() }?.let { parts += "\"$it\"" }
        device.channelCounts.takeIf { it.isNotEmpty() }?.let { parts += "ch ${it.distinct().sorted().joinToString("/")}" }
        device.sampleRates.takeIf { it.isNotEmpty() }?.let { parts += "${it.distinct().sorted().joinToString("/")} Hz" }
        device.encodings.takeIf { it.isNotEmpty() }?.let { parts += "enc ${it.distinct().joinToString("/") { e -> encodingName(e) }}" }
        return parts.joinToString(", ")
    }

    private fun typeName(type: Int): String = when (type) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "speaker"
        AudioDeviceInfo.TYPE_HDMI -> "HDMI"
        AudioDeviceInfo.TYPE_HDMI_ARC -> "HDMI ARC"
        29 -> "HDMI eARC"
        AudioDeviceInfo.TYPE_LINE_DIGITAL -> "S/PDIF"
        AudioDeviceInfo.TYPE_LINE_ANALOG -> "line out"
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "headphones"
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> "headset"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth"
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> "USB"
        AudioDeviceInfo.TYPE_TELEPHONY -> "telephony"
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "earpiece"
        else -> "type $type"
    }

    private fun encodingName(encoding: Int): String = when (encoding) {
        2 -> "pcm16"
        3 -> "pcm8"
        4 -> "float"
        5 -> "ac3"
        6 -> "eac3"
        7 -> "dts"
        8 -> "dts-hd"
        13 -> "iec61937"
        14 -> "truehd"
        17 -> "ac4"
        18 -> "eac3-joc"
        21 -> "pcm24"
        22 -> "pcm32"
        else -> "#$encoding"
    }

    private fun display(context: Context): String = runCatching {
        val display = context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY) ?: return "?"
        val mode = display.mode
        val modes = display.supportedModes.map { "%.2f".format(it.refreshRate) }.distinct().joinToString("/")
        "${mode.physicalWidth}x${mode.physicalHeight} @ ${"%.2f".format(mode.refreshRate)} Hz (modes $modes)"
    }.getOrElse { "? (${it.message})" }
}

/**
 * Saves a debug report where the user can get at it without adb: Download/YarmiplayTV through MediaStore on
 * Android 10 and later (no permission needed), otherwise the app's own folder on shared storage
 * (Android/data/<package>/files/debug), which file managers on older versions can open.
 */
internal object DebugReportFile {
    fun save(context: Context, name: String, text: String): String {
        val bytes = text.toByteArray()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/YarmiplayTV")
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("Downloads didn't take the file")
            try {
                (resolver.openOutputStream(uri) ?: throw IOException("can't write $uri")).use { it.write(bytes) }
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
            return "${Environment.DIRECTORY_DOWNLOADS}/YarmiplayTV/$name"
        }
        val dir = File(context.getExternalFilesDir(null) ?: context.filesDir, "debug").apply { mkdirs() }
        val file = File(dir, name)
        file.writeBytes(bytes)
        return file.path
    }
}
