package com.yarmiplaytv.desktop

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Structure
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Reads controllers without touching the UI thread. Every call fails open: a missing `/dev/input`,
 * a denied open, or an unplugged pad yields an empty snapshot.
 */
internal interface GamepadSource {
    fun poll(): PadSnapshot
    fun close()
}

internal fun openGamepadSource(
    osName: String = System.getProperty("os.name").orEmpty(),
): GamepadSource {
    val os = osName.lowercase()
    return when {
        os.contains("linux") || os.contains("nux") -> LinuxJsSource()
        os.startsWith("windows") -> WindowsXInputSource()
        else -> EmptyGamepadSource
    }
}

internal object EmptyGamepadSource : GamepadSource {
    override fun poll(): PadSnapshot = PadSnapshot.EMPTY
    override fun close() = Unit
}

/**
 * Linux joystick API (`/dev/input/js*`), opened `O_NONBLOCK`. Discovery lists the directory with a
 * short timeout on this source's own thread; a missing or unreadable `/dev/input` is ignored.
 */
internal class LinuxJsSource(
    private val inputDir: File = File("/dev/input"),
    private val libc: LinuxInputLib = LinuxInputLib.loadOrNull() ?: LinuxInputLib.Unavailable,
    private val listTimeoutMs: Long = IO_TIMEOUT_MS,
    private val openTimeoutMs: Long = IO_TIMEOUT_MS,
    private val listNames: () -> List<String> = {
        inputDir.list { _, name -> name.startsWith("js") }?.toList().orEmpty()
    },
) : GamepadSource {
    private val devices = mutableMapOf<String, JsDevice>()
    private var lastScan = 0L

    override fun poll(): PadSnapshot {
        scanIfDue()
        val snaps = mutableListOf<PadSnapshot>()
        val gone = mutableListOf<String>()
        for ((path, device) in devices) {
            val snap = runCatching { device.drain() }.getOrNull()
            if (snap == null) gone += path else snaps += snap
        }
        gone.forEach { path -> devices.remove(path)?.close() }
        return mergeSnapshots(snaps)
    }

    override fun close() {
        devices.values.forEach { runCatching { it.close() } }
        devices.clear()
    }

    private fun scanIfDue() {
        val now = System.currentTimeMillis()
        if (now - lastScan < SCAN_MS && devices.isNotEmpty()) return
        lastScan = now
        val names = runIoWithTimeout(listTimeoutMs, emptyList()) {
            runCatching { listNames() }.getOrDefault(emptyList())
        }
        val wanted = names.map { File(inputDir, it).path }.toSet()
        devices.keys.filter { it !in wanted }.forEach { path -> devices.remove(path)?.close() }
        for (path in wanted) {
            if (path in devices) continue
            val opened = runCatching { JsDevice.open(path, libc, openTimeoutMs) }.getOrNull() ?: continue
            devices[path] = opened
        }
    }

    companion object {
        private const val SCAN_MS = 1500L
        const val IO_TIMEOUT_MS = 200L
    }
}

internal class JsDevice(
    private val fd: Int,
    private val libc: LinuxInputLib,
) {
    private val buttons = BooleanArray(16)
    private val axes = FloatArray(8)
    private val buffer = ByteArray(JS_EVENT_SIZE)

    fun drain(): PadSnapshot? {
        while (true) {
            val n = libc.read(fd, buffer, buffer.size)
            if (n == JS_EVENT_SIZE) {
                apply(buffer)
                continue
            }
            if (n < 0) {
                val err = Native.getLastError()
                // EAGAIN / EWOULDBLOCK: nothing more to read.
                if (err == EAGAIN || err == EWOULDBLOCK) break
                return null
            }
            if (n == 0) return null
            break
        }
        return snapshot()
    }

    fun close() {
        runCatching { libc.close(fd) }
    }

    private fun apply(event: ByteArray) {
        val value = ((event[5].toInt() and 0xFF) shl 8) or (event[4].toInt() and 0xFF)
        val signed = if (value >= 0x8000) value - 0x10000 else value
        val type = event[6].toInt() and 0x7F
        val number = event[7].toInt() and 0xFF
        when (type) {
            JS_EVENT_BUTTON -> if (number in buttons.indices) buttons[number] = signed != 0
            JS_EVENT_AXIS -> if (number in axes.indices) axes[number] = (signed / 32767f).coerceIn(-1f, 1f)
        }
    }

    private fun snapshot(): PadSnapshot {
        val pressed = mutableSetOf<PadButton>()
        fun down(index: Int, button: PadButton) {
            if (index in buttons.indices && buttons[index]) pressed += button
        }
        down(0, PadButton.A)
        down(1, PadButton.B)
        down(2, PadButton.X)
        down(3, PadButton.Y)
        down(4, PadButton.LB)
        down(5, PadButton.RB)
        down(6, PadButton.SELECT)
        down(7, PadButton.START)
        down(11, PadButton.DPAD_UP)
        down(12, PadButton.DPAD_RIGHT)
        down(13, PadButton.DPAD_DOWN)
        down(14, PadButton.DPAD_LEFT)
        val hatX = axes.getOrElse(6) { 0f }
        val hatY = axes.getOrElse(7) { 0f }
        if (hatX <= -0.5f) pressed += PadButton.DPAD_LEFT
        if (hatX >= 0.5f) pressed += PadButton.DPAD_RIGHT
        if (hatY <= -0.5f) pressed += PadButton.DPAD_UP
        if (hatY >= 0.5f) pressed += PadButton.DPAD_DOWN
        val lt = ((axes.getOrElse(2) { -1f } + 1f) / 2f).coerceIn(0f, 1f)
        val rt = ((axes.getOrElse(5) { -1f } + 1f) / 2f).coerceIn(0f, 1f)
        if (lt >= 0.55f) pressed += PadButton.LT
        if (rt >= 0.55f) pressed += PadButton.RT
        return PadSnapshot(
            buttons = pressed,
            leftX = axes.getOrElse(0) { 0f },
            leftY = axes.getOrElse(1) { 0f },
            leftTrigger = lt,
            rightTrigger = rt,
        )
    }

    companion object {
        const val JS_EVENT_SIZE = 8
        const val JS_EVENT_BUTTON = 0x01
        const val JS_EVENT_AXIS = 0x02
        const val EAGAIN = 11
        const val EWOULDBLOCK = 11
        const val O_RDONLY = 0
        const val O_NONBLOCK = 0x800

        fun open(path: String, libc: LinuxInputLib, timeoutMs: Long = LinuxJsSource.IO_TIMEOUT_MS): JsDevice? {
            val fd = openNonBlocking(path, libc, timeoutMs)
            if (fd < 0) return null
            return JsDevice(fd, libc)
        }
    }
}

internal interface LinuxInputLib {
    fun open(path: String, flags: Int): Int
    fun close(fd: Int): Int
    fun read(fd: Int, buf: ByteArray, count: Int): Int

    object Unavailable : LinuxInputLib {
        override fun open(path: String, flags: Int) = -1
        override fun close(fd: Int) = 0
        override fun read(fd: Int, buf: ByteArray, count: Int) = -1
    }

    companion object {
        fun loadOrNull(): LinuxInputLib? = runCatching {
            val libc = Native.load("c", LibC::class.java)
            object : LinuxInputLib {
                override fun open(path: String, flags: Int) = libc.open(path, flags)
                override fun close(fd: Int) = libc.close(fd)
                override fun read(fd: Int, buf: ByteArray, count: Int) = libc.read(fd, buf, count)
            }
        }.getOrNull()
    }

    @Suppress("FunctionName")
    private interface LibC : Library {
        fun open(pathname: String, flags: Int): Int
        fun close(fd: Int): Int
        fun read(fd: Int, buf: ByteArray, count: Int): Int
    }
}

/** XInput is non-blocking: a missing pad returns immediately. */
internal class WindowsXInputSource(
    private val xinput: XInputLib = XInputLib.loadOrNull() ?: XInputLib.Unavailable,
) : GamepadSource {
    override fun poll(): PadSnapshot {
        val snaps = (0 until 4).mapNotNull { index -> runCatching { xinput.state(index) }.getOrNull() }
        return mergeSnapshots(snaps)
    }

    override fun close() = Unit
}

internal interface XInputLib {
    fun state(index: Int): PadSnapshot?

    object Unavailable : XInputLib {
        override fun state(index: Int): PadSnapshot? = null
    }

    companion object {
        fun loadOrNull(): XInputLib? = runCatching {
            val names = listOf("xinput1_4", "xinput1_3", "xinput9_1_0")
            val lib = names.firstNotNullOf { name ->
                runCatching { Native.load(name, NativeXInput::class.java) }.getOrNull()
            } ?: return null
            object : XInputLib {
                override fun state(index: Int): PadSnapshot? {
                    val raw = XInputState()
                    if (lib.XInputGetState(index, raw) != 0) return null
                    raw.read()
                    return fromXInput(raw.wButtons.toInt() and 0xFFFF, raw.leftX, raw.leftY, raw.leftTrigger, raw.rightTrigger)
                }
            }
        }.getOrNull()

        fun fromXInput(buttons: Int, leftX: Short, leftY: Short, lt: Byte, rt: Byte): PadSnapshot {
            val pressed = mutableSetOf<PadButton>()
            fun bit(mask: Int, button: PadButton) {
                if (buttons and mask != 0) pressed += button
            }
            bit(0x1000, PadButton.A)
            bit(0x2000, PadButton.B)
            bit(0x4000, PadButton.X)
            bit(0x8000, PadButton.Y)
            bit(0x0100, PadButton.LB)
            bit(0x0200, PadButton.RB)
            bit(0x0020, PadButton.SELECT)
            bit(0x0010, PadButton.START)
            bit(0x0001, PadButton.DPAD_UP)
            bit(0x0002, PadButton.DPAD_DOWN)
            bit(0x0004, PadButton.DPAD_LEFT)
            bit(0x0008, PadButton.DPAD_RIGHT)
            val ltf = (lt.toInt() and 0xFF) / 255f
            val rtf = (rt.toInt() and 0xFF) / 255f
            if (ltf >= 0.55f) pressed += PadButton.LT
            if (rtf >= 0.55f) pressed += PadButton.RT
            // XInput Y is up-positive; our snapshot uses screen Y (up is negative) like the Linux hat.
            return PadSnapshot(
                buttons = pressed,
                leftX = (leftX / 32767f).coerceIn(-1f, 1f),
                leftY = (-leftY / 32767f).coerceIn(-1f, 1f),
                leftTrigger = ltf,
                rightTrigger = rtf,
            )
        }
    }

    @Suppress("FunctionName")
    private interface NativeXInput : Library {
        fun XInputGetState(dwUserIndex: Int, pState: XInputState): Int
    }

    @Structure.FieldOrder("packet", "wButtons", "leftTrigger", "rightTrigger", "leftX", "leftY", "rightX", "rightY")
    class XInputState : Structure() {
        @JvmField var packet: Int = 0
        @JvmField var wButtons: Short = 0
        @JvmField var leftTrigger: Byte = 0
        @JvmField var rightTrigger: Byte = 0
        @JvmField var leftX: Short = 0
        @JvmField var leftY: Short = 0
        @JvmField var rightX: Short = 0
        @JvmField var rightY: Short = 0
    }
}

/**
 * Runs [block] on a daemon thread and returns [fallback] if it has not finished in [timeoutMs].
 * A hung `/dev/input` listing or `open` therefore cannot stall the gamepad loop or shutdown.
 */
internal fun <T> runIoWithTimeout(timeoutMs: Long, fallback: T, block: () -> T): T {
    val box = AtomicReference(fallback)
    val done = AtomicBoolean(false)
    val worker = Thread({
        try {
            box.set(block())
        } catch (_: Throwable) {
            box.set(fallback)
        } finally {
            done.set(true)
        }
    }, "yarmiplaytv-gamepad-io")
    worker.isDaemon = true
    worker.start()
    worker.join(timeoutMs.coerceAtLeast(1L))
    return if (done.get()) box.get() else fallback
}

/** Opens [path] with `O_NONBLOCK`, giving up after [timeoutMs] so a stuck device cannot stall the reader. */
internal fun openNonBlocking(path: String, libc: LinuxInputLib, timeoutMs: Long): Int {
    val fd = AtomicInteger(Int.MIN_VALUE)
    val worker = Thread({
        val opened = runCatching { libc.open(path, JsDevice.O_RDONLY or JsDevice.O_NONBLOCK) }.getOrDefault(-1)
        if (!fd.compareAndSet(Int.MIN_VALUE, opened) && opened >= 0) {
            runCatching { libc.close(opened) }
        }
    }, "yarmiplaytv-gamepad-open")
    worker.isDaemon = true
    worker.start()
    worker.join(timeoutMs.coerceAtLeast(1L))
    val opened = fd.get()
    if (opened == Int.MIN_VALUE) {
        fd.set(-1)
        return -1
    }
    return opened
}

/**
 * Background daemon that polls [source] and hands mapped actions to [onActions]. Start never waits
 * and never opens `/dev/input` on the caller; [stop] never joins for long. A missing source fails open.
 */
internal class GamepadService(
    private val source: GamepadSource? = null,
    private val mapper: GamepadMapper = GamepadMapper(),
    private val playerShowing: () -> Boolean,
    private val onActions: (List<PadAction>) -> Unit,
    private val pollMs: Long = 16,
    private val sourceFactory: () -> GamepadSource = { openGamepadSource() },
) {
    private val running = AtomicBoolean(false)
    @Volatile private var thread: Thread? = null

    fun start() {
        if (!running.compareAndSet(false, true)) return
        val worker = Thread({
            val active = source ?: runCatching { sourceFactory() }.getOrDefault(EmptyGamepadSource)
            try {
                while (running.get()) {
                    val snap = runCatching { active.poll() }.getOrDefault(PadSnapshot.EMPTY)
                    val actions = runCatching {
                        mapper.map(snap, runCatching { playerShowing() }.getOrDefault(false), System.currentTimeMillis())
                    }.getOrDefault(emptyList())
                    if (actions.isNotEmpty()) {
                        runCatching { onActions(actions) }
                    }
                    try {
                        Thread.sleep(pollMs)
                    } catch (_: InterruptedException) {
                        break
                    }
                }
            } finally {
                runCatching { active.close() }
            }
        }, "yarmiplaytv-gamepad")
        worker.isDaemon = true
        thread = worker
        worker.start()
    }

    fun stop() {
        running.set(false)
        thread?.interrupt()
        // Never stall shutdown: the worker is a daemon and I/O is non-blocking.
        runCatching { thread?.join(200) }
        thread = null
        mapper.reset()
    }
}
