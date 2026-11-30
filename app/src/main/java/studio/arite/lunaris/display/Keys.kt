package studio.arite.lunaris.display

import android.view.KeyCharacterMap
import android.view.KeyEvent

/** Translates Android key events to Linux evdev key codes, which is what wl_keyboard carries. */
internal object Keys {
    const val LEFT_SHIFT = 42

    class Key(val code: Int, val shifted: Boolean = false)

    private val letters = intArrayOf(
        30, 48, 46, 32, 18, 33, 34, 35, 23, 36, 37, 38, 50,
        49, 24, 25, 16, 19, 31, 20, 22, 47, 17, 45, 21, 44,
    )
    private val digits = intArrayOf(11, 2, 3, 4, 5, 6, 7, 8, 9, 10)
    private val functions = intArrayOf(59, 60, 61, 62, 63, 64, 65, 66, 67, 68, 87, 88)

    private val table = mapOf(
        KeyEvent.KEYCODE_ESCAPE to 1,
        KeyEvent.KEYCODE_MINUS to 12,
        KeyEvent.KEYCODE_EQUALS to 13,
        KeyEvent.KEYCODE_DEL to 14,
        KeyEvent.KEYCODE_TAB to 15,
        KeyEvent.KEYCODE_LEFT_BRACKET to 26,
        KeyEvent.KEYCODE_RIGHT_BRACKET to 27,
        KeyEvent.KEYCODE_ENTER to 28,
        KeyEvent.KEYCODE_CTRL_LEFT to 29,
        KeyEvent.KEYCODE_SEMICOLON to 39,
        KeyEvent.KEYCODE_APOSTROPHE to 40,
        KeyEvent.KEYCODE_GRAVE to 41,
        KeyEvent.KEYCODE_SHIFT_LEFT to LEFT_SHIFT,
        KeyEvent.KEYCODE_BACKSLASH to 43,
        KeyEvent.KEYCODE_COMMA to 51,
        KeyEvent.KEYCODE_PERIOD to 52,
        KeyEvent.KEYCODE_SLASH to 53,
        KeyEvent.KEYCODE_SHIFT_RIGHT to 54,
        KeyEvent.KEYCODE_NUMPAD_MULTIPLY to 55,
        KeyEvent.KEYCODE_ALT_LEFT to 56,
        KeyEvent.KEYCODE_SPACE to 57,
        KeyEvent.KEYCODE_CAPS_LOCK to 58,
        KeyEvent.KEYCODE_NUM_LOCK to 69,
        KeyEvent.KEYCODE_SCROLL_LOCK to 70,
        KeyEvent.KEYCODE_NUMPAD_7 to 71,
        KeyEvent.KEYCODE_NUMPAD_8 to 72,
        KeyEvent.KEYCODE_NUMPAD_9 to 73,
        KeyEvent.KEYCODE_NUMPAD_SUBTRACT to 74,
        KeyEvent.KEYCODE_NUMPAD_4 to 75,
        KeyEvent.KEYCODE_NUMPAD_5 to 76,
        KeyEvent.KEYCODE_NUMPAD_6 to 77,
        KeyEvent.KEYCODE_NUMPAD_ADD to 78,
        KeyEvent.KEYCODE_NUMPAD_1 to 79,
        KeyEvent.KEYCODE_NUMPAD_2 to 80,
        KeyEvent.KEYCODE_NUMPAD_3 to 81,
        KeyEvent.KEYCODE_NUMPAD_0 to 82,
        KeyEvent.KEYCODE_NUMPAD_DOT to 83,
        KeyEvent.KEYCODE_NUMPAD_ENTER to 96,
        KeyEvent.KEYCODE_CTRL_RIGHT to 97,
        KeyEvent.KEYCODE_NUMPAD_DIVIDE to 98,
        KeyEvent.KEYCODE_SYSRQ to 99,
        KeyEvent.KEYCODE_ALT_RIGHT to 100,
        KeyEvent.KEYCODE_MOVE_HOME to 102,
        KeyEvent.KEYCODE_DPAD_UP to 103,
        KeyEvent.KEYCODE_PAGE_UP to 104,
        KeyEvent.KEYCODE_DPAD_LEFT to 105,
        KeyEvent.KEYCODE_DPAD_RIGHT to 106,
        KeyEvent.KEYCODE_MOVE_END to 107,
        KeyEvent.KEYCODE_DPAD_DOWN to 108,
        KeyEvent.KEYCODE_PAGE_DOWN to 109,
        KeyEvent.KEYCODE_INSERT to 110,
        KeyEvent.KEYCODE_FORWARD_DEL to 111,
        KeyEvent.KEYCODE_BREAK to 119,
        KeyEvent.KEYCODE_META_LEFT to 125,
        KeyEvent.KEYCODE_META_RIGHT to 126,
        KeyEvent.KEYCODE_MENU to 127,
    )

    // Keys a soft keyboard may send that only exist shifted on a US layout.
    private val shifted = mapOf(
        KeyEvent.KEYCODE_AT to 3,
        KeyEvent.KEYCODE_POUND to 4,
        KeyEvent.KEYCODE_STAR to 9,
        KeyEvent.KEYCODE_PLUS to 13,
    )

    fun translate(event: KeyEvent): Key? {
        if (event.scanCode > 0 && event.deviceId != KeyCharacterMap.VIRTUAL_KEYBOARD) return Key(event.scanCode)
        val code = event.keyCode
        return when (code) {
            in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> Key(letters[code - KeyEvent.KEYCODE_A])
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> Key(digits[code - KeyEvent.KEYCODE_0])
            in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12 -> Key(functions[code - KeyEvent.KEYCODE_F1])
            else -> table[code]?.let(::Key) ?: shifted[code]?.let { Key(it, shifted = true) }
        }
    }
}
