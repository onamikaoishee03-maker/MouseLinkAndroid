package com.tuhinislam.mouselink.core.input

import com.tuhinislam.mouselink.core.protocol.InputEventMessage

data class WinKeyStroke(
    val vk: Int,
    val scan: Int = 0,
    val extended: Boolean = false,
    val needsShift: Boolean = false
)

object WindowsVirtualKeys {
    const val VK_BACK = 0x08
    const val VK_TAB = 0x09
    const val VK_RETURN = 0x0D
    const val VK_SHIFT = 0x10
    const val VK_CONTROL = 0x11
    const val VK_MENU = 0x12 // Alt
    const val VK_CAPITAL = 0x14
    const val VK_ESCAPE = 0x1B
    const val VK_SPACE = 0x20
    const val VK_PRIOR = 0x21 // Page Up
    const val VK_NEXT = 0x22  // Page Down
    const val VK_END = 0x23
    const val VK_HOME = 0x24
    const val VK_LEFT = 0x25
    const val VK_UP = 0x26
    const val VK_RIGHT = 0x27
    const val VK_DOWN = 0x28
    const val VK_SNAPSHOT = 0x2C
    const val VK_INSERT = 0x2D
    const val VK_DELETE = 0x2E
    const val VK_LWIN = 0x5B
    const val VK_LSHIFT = 0xA0
    const val VK_RSHIFT = 0xA1
    const val VK_LCONTROL = 0xA2
    const val VK_RCONTROL = 0xA3
    const val VK_LMENU = 0xA4
    const val VK_RMENU = 0xA5

    const val VK_F1 = 0x70
    const val VK_F2 = 0x71
    const val VK_F3 = 0x72
    const val VK_F4 = 0x73
    const val VK_F5 = 0x74
    const val VK_F6 = 0x75
    const val VK_F7 = 0x76
    const val VK_F8 = 0x77
    const val VK_F9 = 0x78
    const val VK_F10 = 0x79
    const val VK_F11 = 0x7A
    const val VK_F12 = 0x7B

    private val shiftedDigits = mapOf(
        '!' to '1', '@' to '2', '#' to '3', '$' to '4', '%' to '5',
        '^' to '6', '&' to '7', '*' to '8', '(' to '9', ')' to '0'
    )

    private val oemUnshifted = mapOf(
        ';' to 0xBA, '=' to 0xBB, ',' to 0xBC, '-' to 0xBD,
        '.' to 0xBE, '/' to 0xBF, '`' to 0xC0, '[' to 0xDB,
        '\\' to 0xDC, ']' to 0xDD, '\'' to 0xDE
    )

    private val oemShifted = mapOf(
        ':' to 0xBA, '+' to 0xBB, '<' to 0xBC, '_' to 0xBD,
        '>' to 0xBE, '?' to 0xBF, '~' to 0xC0, '{' to 0xDB,
        '|' to 0xDC, '}' to 0xDD, '"' to 0xDE
    )

    fun mapChar(ch: Char): WinKeyStroke? {
        return when {
            ch == '\n' || ch == '\r' -> WinKeyStroke(VK_RETURN, scan = 0x1C)
            ch == '\t' -> WinKeyStroke(VK_TAB, scan = 0x0F)
            ch == ' ' -> WinKeyStroke(VK_SPACE, scan = 0x39)
            ch in 'a'..'z' -> WinKeyStroke(vk = ch.uppercaseChar().code)
            ch in 'A'..'Z' -> WinKeyStroke(vk = ch.code, needsShift = true)
            ch in '0'..'9' -> WinKeyStroke(vk = ch.code)
            shiftedDigits.containsKey(ch) -> {
                val base = shiftedDigits.getValue(ch)
                WinKeyStroke(vk = base.code, needsShift = true)
            }
            oemUnshifted.containsKey(ch) -> WinKeyStroke(vk = oemUnshifted.getValue(ch))
            oemShifted.containsKey(ch) -> WinKeyStroke(vk = oemShifted.getValue(ch), needsShift = true)
            else -> null
        }
    }

    fun toInputEventsForChar(ch: Char, activeModifiers: Set<Int> = emptySet()): List<InputEventMessage> {
        val stroke = mapChar(ch) ?: return emptyList()
        val events = mutableListOf<InputEventMessage>()
        val shiftAlreadyHeld = (VK_LSHIFT in activeModifiers || VK_RSHIFT in activeModifiers || VK_SHIFT in activeModifiers)
        val nonShiftModHeld = (VK_LCONTROL in activeModifiers || VK_LMENU in activeModifiers || VK_LWIN in activeModifiers)
        // When user presses Shift+key via soft keyboard while Win/Ctrl/Alt is active, only add Shift if uppercase
        if (stroke.needsShift && !shiftAlreadyHeld && !nonShiftModHeld) {
            events.add(InputEventMessage(action = "key", vk = VK_LSHIFT, scan = 0x2A, down = true, extended = false))
        }
        events.add(InputEventMessage(action = "key", vk = stroke.vk, scan = stroke.scan, down = true, extended = stroke.extended))
        events.add(InputEventMessage(action = "key", vk = stroke.vk, scan = stroke.scan, down = false, extended = stroke.extended))
        if (stroke.needsShift && !shiftAlreadyHeld && !nonShiftModHeld) {
            events.add(InputEventMessage(action = "key", vk = VK_LSHIFT, scan = 0x2A, down = false, extended = false))
        }
        return events
    }

    fun tapKey(vk: Int, scan: Int = 0, extended: Boolean = false): List<InputEventMessage> = listOf(
        InputEventMessage(action = "key", vk = vk, scan = scan, down = true, extended = extended),
        InputEventMessage(action = "key", vk = vk, scan = scan, down = false, extended = extended)
    )

    fun combo(modifierVk: Int, modifierExt: Boolean, targetVk: Int, targetExt: Boolean = false): List<InputEventMessage> =
        multiCombo(listOf(modifierVk to modifierExt), targetVk, targetExt)

    fun multiCombo(
        modifiers: List<Pair<Int, Boolean>>,
        targetVk: Int,
        targetExt: Boolean = false,
        targetScan: Int = 0
    ): List<InputEventMessage> {
        val events = mutableListOf<InputEventMessage>()
        for ((modVk, modExt) in modifiers) {
            events.add(InputEventMessage(action = "key", vk = modVk, scan = 0, down = true, extended = modExt))
        }
        events.add(InputEventMessage(action = "key", vk = targetVk, scan = targetScan, down = true, extended = targetExt))
        events.add(InputEventMessage(action = "key", vk = targetVk, scan = targetScan, down = false, extended = targetExt))
        for ((modVk, modExt) in modifiers.asReversed()) {
            events.add(InputEventMessage(action = "key", vk = modVk, scan = 0, down = false, extended = modExt))
        }
        return events
    }

    fun winKeyCombo(letterOrVk: Int, targetExt: Boolean = false): List<InputEventMessage> =
        combo(VK_LWIN, modifierExt = true, targetVk = letterOrVk, targetExt = targetExt)

    fun functionKeyVk(index1To12: Int): Int = VK_F1 + (index1To12.coerceIn(1, 12) - 1)
}

/**
 * Translates Android IME soft keyboard text edits (including swipe typing & backspace)
 * into clean Windows Virtual-Key sequences without losing cursor sync.
 */
class ImeTextTranslator {
    fun computeEvents(previous: String, current: String, activeModifiers: Set<Int> = emptySet()): List<InputEventMessage> {
        if (previous == current) return emptyList()
        var common = 0
        val minLen = minOf(previous.length, current.length)
        while (common < minLen && previous[common] == current[common]) {
            common++
        }
        val deletions = previous.length - common
        val additions = current.substring(common)

        val events = mutableListOf<InputEventMessage>()
        repeat(deletions) {
            events.addAll(WindowsVirtualKeys.tapKey(WindowsVirtualKeys.VK_BACK, scan = 0x0E))
        }
        for (ch in additions) {
            events.addAll(WindowsVirtualKeys.toInputEventsForChar(ch, activeModifiers))
        }
        return events
    }
}
