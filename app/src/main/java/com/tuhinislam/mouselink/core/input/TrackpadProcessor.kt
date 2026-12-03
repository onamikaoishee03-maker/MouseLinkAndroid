package com.tuhinislam.mouselink.core.input

import com.tuhinislam.mouselink.core.protocol.InputEventMessage
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt

enum class PointerControlMode {
    DIRECT_TOUCH,
    TRACKPAD
}

/**
 * Ergonomic relative pointer acceleration curve with sub-pixel remainder preservation.
 * Slow movements preserve 1:1 precision; fast flicks sweep comfortably across 1080p/4K monitors.
 */
class TrackpadAcceleration {
    private var remX = 0.0
    private var remY = 0.0
    private var scrollAccX = 0.0
    private var scrollAccY = 0.0

    fun reset() {
        remX = 0.0
        remY = 0.0
        scrollAccX = 0.0
        scrollAccY = 0.0
    }

    fun computeMoveDelta(
        rawDxPx: Float,
        rawDyPx: Float,
        dtMs: Long,
        sensitivity: Float = 1.15f
    ): Pair<Int, Int> {
        val safeDt = dtMs.coerceIn(1L, 60L).toDouble()
        val dist = hypot(rawDxPx.toDouble(), rawDyPx.toDouble())
        if (dist < 0.01) return 0 to 0

        val speedPxPerMs = dist / safeDt
        // Smooth exponential velocity gain: ~1.0x at slow drag, up to ~4.0x on fast flick
        val curveGain = (0.95 + 1.15 * speedPxPerMs.pow(0.75)).coerceIn(0.85, 4.2)
        val scale = curveGain * sensitivity.coerceIn(0.4f, 2.5f).toDouble()

        val totalX = rawDxPx.toDouble() * scale + remX
        val totalY = rawDyPx.toDouble() * scale + remY

        val intX = totalX.roundToInt()
        val intY = totalY.roundToInt()
        remX = totalX - intX
        remY = totalY - intY
        return intX to intY
    }

    fun computeWheelDeltas(
        dxPx: Float,
        dyPx: Float,
        naturalScroll: Boolean,
        stepThresholdPx: Float = 18f
    ): List<Pair<Int, Boolean>> {
        val events = mutableListOf<Pair<Int, Boolean>>()
        val sign = if (naturalScroll) 1.0 else -1.0

        scrollAccY += dyPx.toDouble()
        while (abs(scrollAccY) >= stepThresholdPx) {
            val dir = if (scrollAccY > 0) 1 else -1
            // In Win32 MOUSEEVENTF_WHEEL, +120 scrolls UP, -120 scrolls DOWN
            val winDelta = (dir * sign * 120.0).roundToInt()
            events.add(winDelta to false)
            scrollAccY -= dir * stepThresholdPx
        }

        scrollAccX += dxPx.toDouble()
        while (abs(scrollAccX) >= stepThresholdPx) {
            val dir = if (scrollAccX > 0) 1 else -1
            val winDelta = (-dir * sign * 120.0).roundToInt()
            events.add(winDelta to true)
            scrollAccX -= dir * stepThresholdPx
        }

        return events
    }
}

/**
 * Pure input event translator used by both Direct Touch Cast mode and Precision Trackpad mode.
 */
class InputGestureTranslator(
    private val acceleration: TrackpadAcceleration = TrackpadAcceleration(),
    private val emit: (InputEventMessage) -> Unit
) {
    fun touchTap(normX: Double, normY: Double) {
        emit(InputEventMessage(action = "mouse_move_abs", normX = normX.coerceIn(0.0, 1.0), normY = normY.coerceIn(0.0, 1.0)))
        emit(InputEventMessage(action = "mouse_button", button = "left", down = true))
        emit(InputEventMessage(action = "mouse_button", button = "left", down = false))
    }

    fun touchRightClick(normX: Double, normY: Double) {
        emit(InputEventMessage(action = "mouse_move_abs", normX = normX.coerceIn(0.0, 1.0), normY = normY.coerceIn(0.0, 1.0)))
        emit(InputEventMessage(action = "mouse_button", button = "right", down = true))
        emit(InputEventMessage(action = "mouse_button", button = "right", down = false))
    }

    fun touchDragStart(normX: Double, normY: Double) {
        emit(InputEventMessage(action = "mouse_move_abs", normX = normX.coerceIn(0.0, 1.0), normY = normY.coerceIn(0.0, 1.0)))
        emit(InputEventMessage(action = "mouse_button", button = "left", down = true))
    }

    fun touchDragMove(normX: Double, normY: Double) {
        emit(InputEventMessage(action = "mouse_move_abs", normX = normX.coerceIn(0.0, 1.0), normY = normY.coerceIn(0.0, 1.0)))
    }

    fun touchDragEnd(normX: Double, normY: Double) {
        emit(InputEventMessage(action = "mouse_move_abs", normX = normX.coerceIn(0.0, 1.0), normY = normY.coerceIn(0.0, 1.0)))
        emit(InputEventMessage(action = "mouse_button", button = "left", down = false))
    }

    fun trackpadMove(dxPx: Float, dyPx: Float, dtMs: Long, sensitivity: Float) {
        val (dx, dy) = acceleration.computeMoveDelta(dxPx, dyPx, dtMs, sensitivity)
        if (dx != 0 || dy != 0) {
            emit(InputEventMessage(action = "mouse_move", dx = dx, dy = dy))
        }
    }

    fun trackpadLeftClick() {
        emit(InputEventMessage(action = "mouse_button", button = "left", down = true))
        emit(InputEventMessage(action = "mouse_button", button = "left", down = false))
    }

    fun trackpadRightClick() {
        emit(InputEventMessage(action = "mouse_button", button = "right", down = true))
        emit(InputEventMessage(action = "mouse_button", button = "right", down = false))
    }

    fun mouseButton(button: String, down: Boolean) {
        emit(InputEventMessage(action = "mouse_button", button = button, down = down))
    }

    fun scroll(dxPx: Float, dyPx: Float, naturalScroll: Boolean) {
        for ((delta, horiz) in acceleration.computeWheelDeltas(dxPx, dyPx, naturalScroll)) {
            emit(InputEventMessage(action = "mouse_wheel", delta = delta, horizontal = horiz))
        }
    }

    fun wakeWindowsLockScreen() {
        emit(InputEventMessage(action = "mouse_move_abs", normX = 0.5, normY = 0.5))
        emit(InputEventMessage(action = "mouse_button", button = "left", down = true))
        emit(InputEventMessage(action = "mouse_button", button = "left", down = false))
        emit(InputEventMessage(action = "key", vk = WindowsVirtualKeys.VK_SPACE, scan = 0x39, down = true, extended = false))
        emit(InputEventMessage(action = "key", vk = WindowsVirtualKeys.VK_SPACE, scan = 0x39, down = false, extended = false))
    }

    fun releaseModifiers() {
        emit(InputEventMessage(action = "release_modifiers"))
    }
}
