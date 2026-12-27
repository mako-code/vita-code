package dev.mako.vita.code.live

import android.view.KeyCharacterMap
import android.view.KeyEvent

/** One key as a web page and as a USB keyboard would name it. */
internal class HardwareKey(val code: String, val name: String?, val virtual: Int, val usage: Int)

private val named: Map<Int, HardwareKey> = buildMap {
    fun key(android: Int, code: String, name: String?, virtual: Int, usage: Int) = put(android, HardwareKey(code, name, virtual, usage))
    for (i in 0 until 26) key(KeyEvent.KEYCODE_A + i, "Key${'A' + i}", null, 'A'.code + i, 0x04 + i)
    for (i in 1..9) key(KeyEvent.KEYCODE_0 + i, "Digit$i", null, '0'.code + i, 0x1e + i - 1)
    key(KeyEvent.KEYCODE_0, "Digit0", null, '0'.code, 0x27)
    key(KeyEvent.KEYCODE_ENTER, "Enter", "Enter", 13, 0x28)
    key(KeyEvent.KEYCODE_NUMPAD_ENTER, "NumpadEnter", "Enter", 13, 0x58)
    key(KeyEvent.KEYCODE_ESCAPE, "Escape", "Escape", 27, 0x29)
    key(KeyEvent.KEYCODE_DEL, "Backspace", "Backspace", 8, 0x2a)
    key(KeyEvent.KEYCODE_TAB, "Tab", "Tab", 9, 0x2b)
    key(KeyEvent.KEYCODE_SPACE, "Space", " ", 32, 0x2c)
    key(KeyEvent.KEYCODE_MINUS, "Minus", null, 189, 0x2d)
    key(KeyEvent.KEYCODE_EQUALS, "Equal", null, 187, 0x2e)
    key(KeyEvent.KEYCODE_LEFT_BRACKET, "BracketLeft", null, 219, 0x2f)
    key(KeyEvent.KEYCODE_RIGHT_BRACKET, "BracketRight", null, 221, 0x30)
    key(KeyEvent.KEYCODE_BACKSLASH, "Backslash", null, 220, 0x31)
    key(KeyEvent.KEYCODE_SEMICOLON, "Semicolon", null, 186, 0x33)
    key(KeyEvent.KEYCODE_APOSTROPHE, "Quote", null, 222, 0x34)
    key(KeyEvent.KEYCODE_GRAVE, "Backquote", null, 192, 0x35)
    key(KeyEvent.KEYCODE_COMMA, "Comma", null, 188, 0x36)
    key(KeyEvent.KEYCODE_PERIOD, "Period", null, 190, 0x37)
    key(KeyEvent.KEYCODE_SLASH, "Slash", null, 191, 0x38)
    for (i in 0 until 12) key(KeyEvent.KEYCODE_F1 + i, "F${i + 1}", "F${i + 1}", 112 + i, 0x3a + i)
    key(KeyEvent.KEYCODE_INSERT, "Insert", "Insert", 45, 0x49)
    key(KeyEvent.KEYCODE_MOVE_HOME, "Home", "Home", 36, 0x4a)
    key(KeyEvent.KEYCODE_PAGE_UP, "PageUp", "PageUp", 33, 0x4b)
    key(KeyEvent.KEYCODE_FORWARD_DEL, "Delete", "Delete", 46, 0x4c)
    key(KeyEvent.KEYCODE_MOVE_END, "End", "End", 35, 0x4d)
    key(KeyEvent.KEYCODE_PAGE_DOWN, "PageDown", "PageDown", 34, 0x4e)
    key(KeyEvent.KEYCODE_DPAD_RIGHT, "ArrowRight", "ArrowRight", 39, 0x4f)
    key(KeyEvent.KEYCODE_DPAD_LEFT, "ArrowLeft", "ArrowLeft", 37, 0x50)
    key(KeyEvent.KEYCODE_DPAD_DOWN, "ArrowDown", "ArrowDown", 40, 0x51)
    key(KeyEvent.KEYCODE_DPAD_UP, "ArrowUp", "ArrowUp", 38, 0x52)
    key(KeyEvent.KEYCODE_NUMPAD_DIVIDE, "NumpadDivide", null, 111, 0x54)
    key(KeyEvent.KEYCODE_NUMPAD_MULTIPLY, "NumpadMultiply", null, 106, 0x55)
    key(KeyEvent.KEYCODE_NUMPAD_SUBTRACT, "NumpadSubtract", null, 109, 0x56)
    key(KeyEvent.KEYCODE_NUMPAD_ADD, "NumpadAdd", null, 107, 0x57)
    for (i in 1..9) key(KeyEvent.KEYCODE_NUMPAD_0 + i, "Numpad$i", null, 96 + i, 0x59 + i - 1)
    key(KeyEvent.KEYCODE_NUMPAD_0, "Numpad0", null, 96, 0x62)
    key(KeyEvent.KEYCODE_NUMPAD_DOT, "NumpadDecimal", null, 110, 0x63)
    key(KeyEvent.KEYCODE_NUMPAD_EQUALS, "NumpadEqual", null, 187, 0x67)
    key(KeyEvent.KEYCODE_CTRL_LEFT, "ControlLeft", "Control", 17, 0xe0)
    key(KeyEvent.KEYCODE_SHIFT_LEFT, "ShiftLeft", "Shift", 16, 0xe1)
    key(KeyEvent.KEYCODE_ALT_LEFT, "AltLeft", "Alt", 18, 0xe2)
    key(KeyEvent.KEYCODE_META_LEFT, "MetaLeft", "Meta", 91, 0xe3)
    key(KeyEvent.KEYCODE_CTRL_RIGHT, "ControlRight", "Control", 17, 0xe4)
    key(KeyEvent.KEYCODE_SHIFT_RIGHT, "ShiftRight", "Shift", 16, 0xe5)
    key(KeyEvent.KEYCODE_ALT_RIGHT, "AltRight", "Alt", 18, 0xe6)
    key(KeyEvent.KEYCODE_META_RIGHT, "MetaRight", "Meta", 92, 0xe7)
}

internal fun hardwareKey(keyCode: Int): HardwareKey? = named[keyCode]

/** The character a key types right now, or null for one that types nothing. */
internal fun KeyEvent.character(): String? {
    val code = unicodeChar.takeIf { it != 0 } ?: getUnicodeChar(metaState and (KeyEvent.META_CTRL_MASK or KeyEvent.META_ALT_MASK or KeyEvent.META_META_MASK).inv())
    return if (code == 0 || code and KeyCharacterMap.COMBINING_ACCENT != 0 || Character.isISOControl(code)) null else String(Character.toChars(code))
}
