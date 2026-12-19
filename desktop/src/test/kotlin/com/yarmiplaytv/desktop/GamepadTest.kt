package com.yarmiplaytv.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicReference

class GamepadTest {
    @Test
    fun uiMappingMovesFocusConfirmsAndGoesBack() {
        val mapper = GamepadMapper()
        val pressA = PadSnapshot(buttons = setOf(PadButton.A))
        assertEquals(listOf(PadAction.Activate), mapper.map(pressA, playerShowing = false, timeMs = 0))
        mapper.map(PadSnapshot.EMPTY, playerShowing = false, timeMs = 10)

        val pressB = PadSnapshot(buttons = setOf(PadButton.B))
        assertEquals(listOf(PadAction.Back), mapper.map(pressB, playerShowing = false, timeMs = 20))
        mapper.map(PadSnapshot.EMPTY, playerShowing = false, timeMs = 30)

        val right = PadSnapshot(buttons = setOf(PadButton.DPAD_RIGHT))
        assertEquals(listOf(PadAction.Focus(1, 0)), mapper.map(right, playerShowing = false, timeMs = 40))
        mapper.map(PadSnapshot.EMPTY, false, 50)

        assertEquals(listOf(PadAction.CycleSection(-1)), mapper.map(PadSnapshot(buttons = setOf(PadButton.LB)), false, 60))
        mapper.map(PadSnapshot.EMPTY, false, 70)
        assertEquals(listOf(PadAction.CycleSection(1)), mapper.map(PadSnapshot(buttons = setOf(PadButton.RB)), false, 80))
        mapper.map(PadSnapshot.EMPTY, false, 90)
        assertEquals(listOf(PadAction.PlayPause), mapper.map(PadSnapshot(buttons = setOf(PadButton.START)), false, 100))
    }

    @Test
    fun playerMappingSeeksVolumeAndTracks() {
        val mapper = GamepadMapper()
        assertEquals(listOf(PadAction.PlayPause), mapper.map(PadSnapshot(buttons = setOf(PadButton.A)), true, 0))
        mapper.map(PadSnapshot.EMPTY, true, 10)
        assertEquals(listOf(PadAction.Seek(-5.0)), mapper.map(PadSnapshot(buttons = setOf(PadButton.DPAD_LEFT)), true, 20))
        mapper.map(PadSnapshot.EMPTY, true, 30)
        assertEquals(listOf(PadAction.Seek(5.0)), mapper.map(PadSnapshot(rightTrigger = 1f, buttons = setOf(PadButton.RT)), true, 40))
        mapper.map(PadSnapshot.EMPTY, true, 50)
        assertEquals(listOf(PadAction.Volume(5.0)), mapper.map(PadSnapshot(buttons = setOf(PadButton.DPAD_UP)), true, 60))
        mapper.map(PadSnapshot.EMPTY, true, 70)
        assertEquals(listOf(PadAction.Volume(-5.0)), mapper.map(PadSnapshot(buttons = setOf(PadButton.DPAD_DOWN)), true, 80))
        mapper.map(PadSnapshot.EMPTY, true, 90)
        assertEquals(listOf(PadAction.CycleSubtitles), mapper.map(PadSnapshot(buttons = setOf(PadButton.Y)), true, 100))
        mapper.map(PadSnapshot.EMPTY, true, 110)
        assertEquals(listOf(PadAction.CycleAudio), mapper.map(PadSnapshot(buttons = setOf(PadButton.X)), true, 120))
        mapper.map(PadSnapshot.EMPTY, true, 130)
        assertEquals(listOf(PadAction.ToggleOverlay), mapper.map(PadSnapshot(buttons = setOf(PadButton.SELECT)), true, 140))
        mapper.map(PadSnapshot.EMPTY, true, 150)
        assertEquals(listOf(PadAction.Back), mapper.map(PadSnapshot(buttons = setOf(PadButton.B)), true, 160))
    }

    @Test
    fun leftStickMovesFocusPastTheDeadzone() {
        val mapper = GamepadMapper()
        assertEquals(emptyList<PadAction>(), mapper.map(PadSnapshot(leftX = 0.2f), false, 0))
        assertEquals(listOf(PadAction.Focus(1, 0)), mapper.map(PadSnapshot(leftX = 0.9f), false, 10))
    }

    @Test
    fun missingInputDirectoryFailsOpen() {
        val source = LinuxJsSource(inputDir = File("/no/such/yarmiplaytv-input"), libc = LinuxInputLib.Unavailable)
        assertEquals(PadSnapshot.EMPTY, source.poll())
        source.close()
        val service = GamepadService(
            source = source,
            playerShowing = { false },
            onActions = { error("no actions without a pad") },
            pollMs = 5,
        )
        service.start()
        Thread.sleep(40)
        service.stop()
    }

    @Test
    fun hungDiscoveryAndOpenFailOpenWithoutBlockingTheCaller() {
        val hungList = LinuxJsSource(
            inputDir = File("/tmp"),
            libc = LinuxInputLib.Unavailable,
            listTimeoutMs = 40,
            listNames = {
                Thread.sleep(5_000)
                listOf("js0")
            },
        )
        val listStarted = System.nanoTime()
        assertEquals(PadSnapshot.EMPTY, hungList.poll())
        assertTrue("listing /dev/input must time out", (System.nanoTime() - listStarted) / 1_000_000 < 500)
        hungList.close()

        val hungOpen = object : LinuxInputLib {
            override fun open(path: String, flags: Int): Int {
                Thread.sleep(5_000)
                return 7
            }
            override fun close(fd: Int) = 0
            override fun read(fd: Int, buf: ByteArray, count: Int) = -1
        }
        val openStarted = System.nanoTime()
        assertEquals(-1, openNonBlocking("/dev/input/js0", hungOpen, timeoutMs = 40))
        assertTrue("opening a pad must time out", (System.nanoTime() - openStarted) / 1_000_000 < 500)
    }

    @Test
    fun startAndStopNeverWaitOnAHungController() {
        val hung = object : GamepadSource {
            override fun poll(): PadSnapshot {
                Thread.sleep(60_000)
                return PadSnapshot.EMPTY
            }
            override fun close() = Unit
        }
        val openedOn = AtomicReference<String?>(null)
        val service = GamepadService(
            source = hung,
            playerShowing = { false },
            onActions = {},
            pollMs = 5,
            sourceFactory = {
                openedOn.set(Thread.currentThread().name)
                hung
            },
        )
        val startAt = System.nanoTime()
        service.start()
        assertTrue("start must not wait for the pad", (System.nanoTime() - startAt) / 1_000_000 < 200)
        Thread.sleep(30)
        val stopAt = System.nanoTime()
        service.stop()
        assertTrue("stop must not join a hung reader", (System.nanoTime() - stopAt) / 1_000_000 < 500)
    }

    @Test
    fun productionSourceOpensOnTheGamepadThread() {
        val openedOn = AtomicReference<String?>(null)
        val service = GamepadService(
            playerShowing = { false },
            onActions = {},
            pollMs = 5,
            sourceFactory = {
                openedOn.set(Thread.currentThread().name)
                EmptyGamepadSource
            },
        )
        service.start()
        val deadline = System.currentTimeMillis() + 500
        while (openedOn.get() == null && System.currentTimeMillis() < deadline) Thread.sleep(10)
        service.stop()
        assertEquals("yarmiplaytv-gamepad", openedOn.get())
    }

    @Test
    fun xinputButtonsMatchTheStandardLayout() {
        val snap = XInputLib.fromXInput(0x1000 or 0x0008, 0.toShort(), 0.toShort(), 0.toByte(), 0.toByte())
        assertTrue(snap.pressed(PadButton.A))
        assertTrue(snap.pressed(PadButton.DPAD_RIGHT))
        assertFalse(snap.pressed(PadButton.B))
    }

    @Test
    fun mergeTakesPressedButtonsFromEitherPad() {
        val merged = mergeSnapshots(
            listOf(
                PadSnapshot(buttons = setOf(PadButton.A), leftX = 0.1f),
                PadSnapshot(buttons = setOf(PadButton.B), leftX = -0.8f),
            ),
        )
        assertTrue(merged.pressed(PadButton.A) && merged.pressed(PadButton.B))
        assertEquals(-0.8f, merged.leftX)
    }
}
