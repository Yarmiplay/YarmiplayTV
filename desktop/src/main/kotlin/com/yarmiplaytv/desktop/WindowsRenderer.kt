package com.yarmiplaytv.desktop

import com.sun.jna.Function
import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.yarmiplaytv.Logger
import com.yarmiplaytv.data.DesktopPaths
import com.yarmiplaytv.data.GsyncReport
import com.yarmiplaytv.data.WindowsRenderer
import com.yarmiplaytv.data.WindowsRendererRuntime
import com.yarmiplaytv.data.desktopSettingsStore
import com.yarmiplaytv.data.skiaRenderApiName
import com.yarmiplaytv.data.windowsOpenGlSupported
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import java.io.File

/**
 * Sets `skiko.renderApi` before any Compose window. Skiko reads it lazily when the first window's
 * Skia layer is created, and every later window in the process (home, classic room, classic player,
 * picture-in-picture) uses that choice. Skiko 0.9.22 prefers a `SKIKO_RENDER_API` environment
 * variable over this property. On macOS and Linux this does nothing: their defaults stay.
 *
 * [probe] is NVIDIA's NvAPI. A failure leaves [GsyncReport.UNKNOWN], and Auto then keeps Direct3D.
 */
internal fun applyWindowsSkiaRenderer(
    choice: WindowsRenderer,
    windows: Boolean = isWindows,
    // A test can pretend to be Windows without being a Windows ARM machine. The host arch only
    // matters on a real Windows process: GitHub's macOS runners are ARM, and Skiko's Windows
    // OpenGL rejection is about the Windows build, not the machine running the test.
    arch: String = if (isWindows) System.getProperty("os.arch").orEmpty() else "amd64",
    probe: () -> GsyncReport = { detectNvidiaGsync() },
    setProperty: (String, String) -> String? = System::setProperty,
) {
    if (!windows) return
    val gsync = runCatching(probe).getOrDefault(GsyncReport.UNKNOWN)
    val openGlSupported = windowsOpenGlSupported(arch)
    val api = skiaRenderApiName(choice, gsync, openGlSupported)
    setProperty("skiko.renderApi", api)
    WindowsRendererRuntime.gsync = gsync
    WindowsRendererRuntime.usingOpenGl = api == "OPENGL"
    WindowsRendererRuntime.openGlSupported = openGlSupported
    Logger.i("renderer", "Skiko $api (choice ${choice.key}, G-SYNC ${gsync.name.lowercase()})")
}

/** The saved choice, for a process that opens a Compose window without going through [runApp] (the benchmark). */
internal fun applySavedWindowsSkiaRenderer() {
    if (!isWindows) return
    val choice = runCatching {
        val dir = DesktopPaths.portableDir() ?: DesktopPaths.migrateLegacyConfig()
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            runBlocking { desktopSettingsStore(dir, scope).current().windowsRenderer }
        } finally {
            scope.cancel()
        }
    }.getOrDefault(WindowsRenderer.AUTO)
    applyWindowsSkiaRenderer(choice)
}

/** Starts the packaged launcher. The caller quits this process after a true result. */
internal fun startPackagedApp(launcher: File): Boolean = runCatching {
    ProcessBuilder(launcher.absolutePath)
        .directory(launcher.parentFile)
        .redirectOutput(ProcessBuilder.Redirect.DISCARD)
        .redirectError(ProcessBuilder.Redirect.DISCARD)
        .start()
    true
}.getOrDefault(false)

/**
 * One enumerated NVIDIA display's variable-refresh flag.
 * [End] stops the walk. [Unreadable] means this display didn't answer; others may still.
 */
internal sealed class DisplayVrr {
    data object End : DisplayVrr()
    data object Unreadable : DisplayVrr()
    data class Read(val enabled: Boolean) : DisplayVrr()
}

/** A live NvAPI session. [close] drops the library refcount when [initialize] succeeded. */
internal interface NvapiSession : AutoCloseable {
    fun initialize(): Int
    fun displayVrr(index: Int): DisplayVrr
}

/**
 * G-SYNC / G-SYNC Compatible as NVIDIA reports it.
 *
 * [session] null means `nvapi64.dll` (the driver-installed, NVIDIA-signed library) isn't there or a
 * required call is missing. That is [GsyncReport.UNKNOWN]: AMD FreeSync and Intel Adaptive Sync are
 * not visible here, and an NVIDIA driver older than the R525 `NvAPI_Disp_GetVRRInfo` entry isn't either.
 * Auto then keeps Direct3D. No display successfully read is also [GsyncReport.UNKNOWN], not "off".
 */
internal fun gsyncFromSession(session: NvapiSession?): GsyncReport {
    if (session == null) return GsyncReport.UNKNOWN
    session.use { api ->
        if (api.initialize() != NVAPI_OK) return GsyncReport.UNKNOWN
        val reads = mutableListOf<Boolean>()
        for (index in 0 until MAX_DISPLAYS) {
            when (val display = api.displayVrr(index)) {
                DisplayVrr.End -> break
                DisplayVrr.Unreadable -> Unit
                is DisplayVrr.Read -> reads += display.enabled
            }
        }
        if (reads.isEmpty()) return GsyncReport.UNKNOWN
        return if (reads.any { it }) GsyncReport.ON else GsyncReport.OFF
    }
}

internal fun detectNvidiaGsync(): GsyncReport = gsyncFromSession(openNvapiSession())

/** `NV_GET_VRR_INFO_V1` is 24 bytes; NvAPI's version word is `sizeof | (version << 16)`. */
internal const val NV_GET_VRR_INFO_BYTES = 24

/** Version 1 of `NV_GET_VRR_INFO_V1` from NVIDIA's nvapi.h. */
internal const val NV_GET_VRR_INFO_VERSION: Int = NV_GET_VRR_INFO_BYTES or (1 shl 16)

/** `bIsVRREnabled` is the low bit of the flags word. Documented as "VRR mode is currently enabled". */
internal fun vrrEnabledFlag(flags: Int): Boolean = flags and 1 != 0

private const val NVAPI_OK = 0

/** `NVAPI_END_ENUMERATION` from nvapi.h. */
private const val NVAPI_END_ENUMERATION = -7

private const val NVAPI_SHORT_STRING_MAX = 64
private const val MAX_DISPLAYS = 32

// QueryInterface ids from NVIDIA's nvapi_interface.h (github.com/NVIDIA/nvapi). The driver DLL
// exports only nvapi_QueryInterface; these ids select the documented functions. They are not stable
// guesses: Initialize 0x0150E828 is the id NVIDIA's own samples pass to nvapi_QueryInterface.
private const val ID_INITIALIZE = 0x0150E828
private val ID_UNLOAD = 0xD22BDD7E.toInt()
private val ID_ENUM_DISPLAY = 0x9ABDD40D.toInt()
private const val ID_DISPLAY_NAME = 0x22A78B05
private val ID_DISPLAY_ID = 0xAE457190.toInt()
private val ID_VRR_INFO = 0xDF8FDA57.toInt()

private interface NvapiLibrary : Library {
    fun nvapi_QueryInterface(id: Int): Pointer?
}

private class NvapiSessionImpl(
    private val initializeFn: Pointer,
    private val unloadFn: Pointer?,
    private val enumFn: Pointer,
    private val nameFn: Pointer,
    private val idFn: Pointer,
    private val vrrFn: Pointer,
) : NvapiSession {
    private var initialized = false

    override fun initialize(): Int {
        val status = invoke(initializeFn)
        initialized = status == NVAPI_OK
        return status
    }

    override fun displayVrr(index: Int): DisplayVrr {
        val handleBuf = Memory(Native.POINTER_SIZE.toLong())
        val enumStatus = invoke(enumFn, index, handleBuf)
        if (enumStatus == NVAPI_END_ENUMERATION || enumStatus != NVAPI_OK) return DisplayVrr.End
        val handle = handleBuf.getPointer(0) ?: return DisplayVrr.Unreadable
        val name = Memory(NVAPI_SHORT_STRING_MAX.toLong())
        name.clear()
        if (invoke(nameFn, handle, name) != NVAPI_OK || name.getByte(0).toInt() == 0) return DisplayVrr.Unreadable
        val idBuf = Memory(4)
        if (invoke(idFn, name, idBuf) != NVAPI_OK) return DisplayVrr.Unreadable
        val info = Memory(NV_GET_VRR_INFO_BYTES.toLong())
        info.clear()
        info.setInt(0, NV_GET_VRR_INFO_VERSION)
        if (invoke(vrrFn, idBuf.getInt(0), info) != NVAPI_OK) return DisplayVrr.Unreadable
        return DisplayVrr.Read(vrrEnabledFlag(info.getInt(4)))
    }

    override fun close() {
        val unload = unloadFn
        if (initialized && unload != null) runCatching { invoke(unload) }
    }
}

/**
 * Loads `%SystemRoot%\System32\nvapi64.dll` by its absolute path and resolves the VRR calls.
 * Null when the file or any required function is missing. Nothing is bundled: the DLL is the one
 * the NVIDIA driver installed.
 */
internal fun openNvapiSession(): NvapiSession? = runCatching {
    val dll = nvapi64Path()
    if (!dll.isFile) return null
    val library = Native.load(dll.absolutePath, NvapiLibrary::class.java)
    fun lookup(id: Int): Pointer? = library.nvapi_QueryInterface(id)
    val initializeFn = lookup(ID_INITIALIZE) ?: return null
    val enumFn = lookup(ID_ENUM_DISPLAY) ?: return null
    val nameFn = lookup(ID_DISPLAY_NAME) ?: return null
    val idFn = lookup(ID_DISPLAY_ID) ?: return null
    val vrrFn = lookup(ID_VRR_INFO) ?: return null
    NvapiSessionImpl(initializeFn, lookup(ID_UNLOAD), enumFn, nameFn, idFn, vrrFn)
}.getOrNull()

internal fun nvapi64Path(): File {
    val root = System.getenv("SystemRoot") ?: System.getenv("WINDIR") ?: "C:\\Windows"
    return File(root, "System32${File.separator}nvapi64.dll")
}

private fun invoke(function: Pointer, vararg args: Any?): Int =
    Function.getFunction(function, Function.C_CONVENTION).invokeInt(args)
