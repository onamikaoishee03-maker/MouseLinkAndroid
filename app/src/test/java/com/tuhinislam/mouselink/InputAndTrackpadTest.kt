package com.tuhinislam.mouselink

import com.tuhinislam.mouselink.core.input.ImeTextTranslator
import com.tuhinislam.mouselink.core.input.InputGestureTranslator
import com.tuhinislam.mouselink.core.input.TrackpadAcceleration
import com.tuhinislam.mouselink.core.input.WindowsVirtualKeys
import com.tuhinislam.mouselink.core.protocol.InputEventMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InputAndTrackpadTest {

    @Test
    fun `touch tap, right click, trackpad move, and scroll emit exact protocol events`() {
        val emitted = mutableListOf<InputEventMessage>()
        val translator = InputGestureTranslator(TrackpadAcceleration()) { emitted.add(it) }

        translator.touchTap(0.25, 0.75)
        assertEquals("mouse_move_abs", emitted[0].action)
        assertEquals(0.25, emitted[0].normX ?: -1.0, 0.0001)
        assertEquals(0.75, emitted[0].normY ?: -1.0, 0.0001)
        assertEquals("mouse_button", emitted[1].action)
        assertEquals("left", emitted[1].button)
        assertEquals(true, emitted[1].down)
        assertEquals(false, emitted[2].down)

        emitted.clear()
        translator.touchRightClick(0.5, 0.5)
        assertEquals("right", emitted[1].button)
        assertEquals(true, emitted[1].down)
        assertEquals(false, emitted[2].down)

        emitted.clear()
        translator.trackpadMove(20f, -10f, dtMs = 16L, sensitivity = 1.0f)
        assertEquals("mouse_move", emitted[0].action)
        assertTrue((emitted[0].dx ?: 0) > 0)
        assertTrue((emitted[0].dy ?: 0) < 0)

        emitted.clear()
        translator.scroll(dxPx = 0f, dyPx = 40f, naturalScroll = true)
        assertTrue(emitted.isNotEmpty())
        assertTrue(emitted.all { it.action == "mouse_wheel" && it.horizontal == false && it.delta == 120 })
    }

    @Test
    fun `trackpad acceleration preserves slow sub-pixel steps and scales fast flicks`() {
        val acc = TrackpadAcceleration()
        var totalSlowDx = 0
        repeat(10) {
            val (dx, _) = acc.computeMoveDelta(0.4f, 0f, dtMs = 16L, sensitivity = 1.0f)
            totalSlowDx += dx
        }
        assertTrue("Slow sub-pixel moves should accumulate", totalSlowDx >= 3)

        acc.reset()
        val (fastDx, _) = acc.computeMoveDelta(120f, 0f, dtMs = 8L, sensitivity = 1.2f)
        assertTrue("Fast flick should scale beyond raw delta (got $fastDx)", fastDx > 150)
    }

    @Test
    fun `windows VK mapper and IME text translator handle typing, shifted symbols, and backspace`() {
        val upperA = WindowsVirtualKeys.toInputEventsForChar('A')
        assertEquals(4, upperA.size) // LShift down, A down, A up, LShift up
        assertEquals(WindowsVirtualKeys.VK_LSHIFT, upperA[0].vk)
        assertEquals(true, upperA[0].down)
        assertEquals('A'.code, upperA[1].vk)

        val atSign = WindowsVirtualKeys.toInputEventsForChar('@')
        assertEquals(4, atSign.size) // LShift + '2'
        assertEquals('2'.code, atSign[1].vk)

        val ime = ImeTextTranslator()
        val diffEvents = ime.computeEvents(previous = " hello", current = " help!")
        // Deletes 'l','o' (2 backspaces * 2 events = 4) + types 'p' (2) + '!' (4) = 10 events
        val backCount = diffEvents.count { it.vk == WindowsVirtualKeys.VK_BACK && it.down == true }
        assertEquals(2, backCount)
        assertTrue(diffEvents.any { it.vk == 'P'.code && it.down == true })
        assertTrue(diffEvents.any { it.vk == '1'.code && it.down == true })

        // Win + R combo verification
        val winR = WindowsVirtualKeys.winKeyCombo('R'.code)
        assertEquals(4, winR.size)
        assertEquals(WindowsVirtualKeys.VK_LWIN, winR[0].vk)
        assertEquals(true, winR[0].extended)
        assertEquals(true, winR[0].down)
        assertEquals('R'.code, winR[1].vk)
        assertEquals(true, winR[1].down)
        assertEquals(false, winR[2].down)
        assertEquals(WindowsVirtualKeys.VK_LWIN, winR[3].vk)
        assertEquals(false, winR[3].down)

        // Ctrl + Shift + Esc & Alt + F4 verification
        val taskMgr = WindowsVirtualKeys.multiCombo(
            listOf(WindowsVirtualKeys.VK_LCONTROL to false, WindowsVirtualKeys.VK_LSHIFT to false),
            WindowsVirtualKeys.VK_ESCAPE
        )
        assertEquals(6, taskMgr.size)
        assertEquals(0x73, WindowsVirtualKeys.functionKeyVk(4))
        assertEquals(0x7B, WindowsVirtualKeys.functionKeyVk(12))
    }
}
