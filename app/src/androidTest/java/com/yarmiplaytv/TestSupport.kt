package com.yarmiplaytv

import android.content.ContentValues
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.yarmiplaytv.data.AppSettings
import kotlinx.coroutines.runBlocking

object TestSupport {
    const val CLIP_ASSET = "yarmiplaytv-test-clip.mp4"
    /** A minute long, for tests that need a clip still playing after slow steps (CI emulators). */
    const val LONG_CLIP_ASSET = "yarmiplaytv-sync-clip.mp4"

    val app: YarmiplayTvApp get() = ApplicationProvider.getApplicationContext()
    val container: AppContainer get() = app.container

    /** Copies a bundled clip into MediaStore (Movies/YarmiplayTV-tests) and returns its content:// URI. */
    fun insertClip(displayName: String, asset: String = CLIP_ASSET): Uri {
        val resolver = app.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/YarmiplayTV-tests")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = requireNotNull(resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)) { "MediaStore insert failed" }
        resolver.openOutputStream(uri)!!.use { out ->
            InstrumentationRegistry.getInstrumentation().context.assets.open(asset).use { it.copyTo(out) }
        }
        resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
        return uri
    }

    fun clipSize(): Long = InstrumentationRegistry.getInstrumentation().context.assets.open(CLIP_ASSET).use { it.readBytes().size.toLong() }

    /** A sine tone long enough to leave the player or background the app while it is still playing. */
    fun insertTone(displayName: String, seconds: Int = 20): Uri {
        val resolver = app.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/wav")
            put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/YarmiplayTV-tests")
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        val uri = requireNotNull(resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)) { "MediaStore insert failed" }
        resolver.openOutputStream(uri)!!.use { it.write(sineWav(seconds)) }
        resolver.update(uri, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
        return uri
    }

    private fun sineWav(seconds: Int, rate: Int = 22_050): ByteArray {
        val samples = rate * seconds
        val dataSize = samples * 2
        val out = ByteArray(44 + dataSize)
        fun ascii(at: Int, text: String) { text.forEachIndexed { i, c -> out[at + i] = c.code.toByte() } }
        fun le16(at: Int, value: Int) {
            out[at] = (value and 0xff).toByte()
            out[at + 1] = (value shr 8 and 0xff).toByte()
        }
        fun le32(at: Int, value: Int) {
            le16(at, value and 0xffff)
            le16(at + 2, value shr 16 and 0xffff)
        }
        ascii(0, "RIFF")
        le32(4, 36 + dataSize)
        ascii(8, "WAVE")
        ascii(12, "fmt ")
        le32(16, 16)
        le16(20, 1)
        le16(22, 1)
        le32(24, rate)
        le32(28, rate * 2)
        le16(32, 2)
        le16(34, 16)
        ascii(36, "data")
        le32(40, dataSize)
        for (i in 0 until samples) {
            val sample = (kotlin.math.sin(2.0 * Math.PI * 440.0 * i / rate) * 16_000).toInt()
            le16(44 + i * 2, sample and 0xffff)
        }
        return out
    }

    fun delete(uri: Uri) {
        runCatching { app.contentResolver.delete(uri, null, null) }
    }

    /** Disconnects from Syncplay for the duration of a test; returns a function restoring the previous state. */
    fun isolateFromRoom(): () -> Unit {
        val saved: AppSettings = container.settings.value
        val wasActive = container.sync.isActive
        container.sync.disconnect()
        return {
            runBlocking { container.settingsStore.saveSyncplay(saved.syncplay, saved.autoConnect) }
            if (wasActive) container.sync.connect(saved.syncplay.toConfig())
        }
    }
}
