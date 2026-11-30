package studio.arite.lunaris.display

import android.content.Context
import android.text.InputType
import android.text.Selection
import android.util.Log
import android.view.KeyEvent
import android.view.SurfaceView
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import studio.arite.lunaris.BuildConfig

/** The compositor's output, and the editor the Android IME talks to on behalf of Wine. */
class DisplayView(context: Context) : SurfaceView(context) {
    private val imm = context.getSystemService(InputMethodManager::class.java)
    private var connection: WineInputConnection? = null

    init {
        isFocusable = true
        isFocusableInTouchMode = true
    }

    override fun onCheckIsTextEditor() = true

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_EXTRACT_UI or
            EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_ENTER_ACTION
        outAttrs.initialSelStart = 0
        outAttrs.initialSelEnd = 0
        return WineInputConnection().also { connection = it }
    }

    /** Ends any composition where it is and forgets the typed text, the way a click does on Windows. */
    fun finishComposition() {
        val connection = connection ?: return
        if (connection.isEmpty()) return
        connection.finishComposingText()
        connection.reset()
        imm.restartInput(this)
    }

    /** Japanese and Chinese IMEs convert a whole phrase, so all of it stays preedit until then. */
    private fun composesPhrases() =
        imm.currentInputMethodSubtype?.languageTag?.let { it.startsWith("ja") || it.startsWith("zh") } == true

    /**
     * Keeps the mirror in step with a key on its way to Wine. Returns true when the key was used up
     * here instead, like a Backspace that only takes back the composition.
     */
    fun onKey(keyCode: Int): Boolean {
        val connection = connection ?: return false
        when (keyCode) {
            KeyEvent.KEYCODE_DEL -> return connection.deletedByKey()
            KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT, KeyEvent.KEYCODE_CTRL_LEFT,
            KeyEvent.KEYCODE_CTRL_RIGHT, KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.KEYCODE_ALT_RIGHT,
            KeyEvent.KEYCODE_META_LEFT, KeyEvent.KEYCODE_META_RIGHT, KeyEvent.KEYCODE_CAPS_LOCK,
            KeyEvent.KEYCODE_NUM_LOCK -> Unit
            else -> {
                connection.finishComposingText()
                connection.reset()
            }
        }
        return false
    }

    /**
     * Android IMEs read and rewrite the text around the cursor: they recompose earlier words and
     * delete through what they believe is there. Wine's text can't be read, so the editable mirrors
     * what was typed since the caret last moved, and every change to it reaches Wine as a diff:
     * Backspaces for what changed, then the new text.
     *
     * IMEs often compose whole words, digits and Latin included, recompose earlier ones, or commit
     * the word again on every key. Windows commits each finished Hangul syllable, so a trailing
     * Hangul syllable stays preedit until something follows it or composition is finished, and text
     * already in Wine is never pulled back into the composition. That way an IME revising the last
     * syllable only changes the preedit; erasing in Wine and typing again could be reordered there.
     */
    private inner class WineInputConnection : BaseInputConnection(this, true) {
        private var wine = ""
        private var winePreedit = ""
        private var flushTail = false

        fun isEmpty() = editable.isNullOrEmpty() && winePreedit.isEmpty()

        fun reset() {
            editable?.clear()
            wine = ""
            winePreedit = ""
            imm.updateSelection(this@DisplayView, 0, 0, -1, -1)
        }

        /** A Backspace key that reaches Wine removes the last committed character. */
        fun deletedByKey(): Boolean {
            val e = editable ?: return false
            if (e.isEmpty() || getComposingSpanStart(e) >= 0) return false
            e.delete(e.length - 1, e.length)
            val consumed = winePreedit.isNotEmpty()
            if (consumed) {
                winePreedit = ""
                Compositor.text("", "")
            } else {
                wine = wine.dropLast(1)
            }
            imm.updateSelection(this@DisplayView, e.length, e.length, -1, -1)
            return consumed
        }

        private fun trace(op: String) {
            if (!BuildConfig.DEBUG) return
            val e = editable
            Log.d(TAG, "$op | mirror='${e ?: ""}' sel=${e?.let { Selection.getSelectionEnd(it) }} " +
                "composing=${e?.let { getComposingSpanStart(it) }}..${e?.let { getComposingSpanEnd(it) }}")
        }

        override fun commitText(text: CharSequence, newCursorPosition: Int) =
            trace("commitText '$text' $newCursorPosition").let {
                super.commitText(text, newCursorPosition).also { sync() }
            }

        override fun setComposingText(text: CharSequence, newCursorPosition: Int) =
            trace("setComposingText '$text' $newCursorPosition").let {
                super.setComposingText(text, newCursorPosition).also { sync() }
            }

        override fun setComposingRegion(start: Int, end: Int) =
            trace("setComposingRegion $start $end").let { super.setComposingRegion(start, end).also { sync() } }

        override fun finishComposingText() = trace("finishComposingText").let {
            flushTail = true
            super.finishComposingText().also { sync() }
        }

        override fun setSelection(start: Int, end: Int) =
            trace("setSelection $start $end").let { super.setSelection(start, end).also { sync() } }

        override fun sendKeyEvent(event: KeyEvent) =
            trace("sendKeyEvent ${KeyEvent.keyCodeToString(event.keyCode)} ${event.action}").let {
                super.sendKeyEvent(event)
            }

        override fun getTextBeforeCursor(length: Int, flags: Int) =
            super.getTextBeforeCursor(length, flags).also { trace("getTextBeforeCursor $length -> '$it'") }

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
            trace("deleteSurroundingText $beforeLength $afterLength")
            val missing = beforeLength - (editable?.length ?: 0)
            super.deleteSurroundingText(beforeLength, afterLength)
            sync()
            repeat(missing) { erase() }
            return true
        }

        override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean {
            trace("deleteSurroundingTextInCodePoints $beforeLength $afterLength")
            val e = editable
            val have = e?.let { Character.codePointCount(it, 0, it.length) } ?: 0
            super.deleteSurroundingTextInCodePoints(beforeLength, afterLength)
            sync()
            repeat(beforeLength - have) { erase() }
            return true
        }

        private fun sync() {
            val e = editable ?: return
            // Wine's caret is at the end of what was typed; keep the mirror's there too.
            if (Selection.getSelectionStart(e) != e.length || Selection.getSelectionEnd(e) != e.length) {
                Selection.setSelection(e, e.length)
            }
            val text = e.toString()
            val start = getComposingSpanStart(e)
            val end = getComposingSpanEnd(e)
            var committed = text
            var preedit = ""
            if (start in 0..<end) {
                val composing = text.substring(start, end)
                val keep = when {
                    end != text.length -> composing.length
                    composesPhrases() || composing.any(::isKana) -> 0
                    isHangul(composing.last()) -> composing.length - 1
                    else -> composing.length
                }
                committed = text.substring(0, start + keep) + text.substring(end)
                preedit = composing.substring(keep)
            } else if (!flushTail && text.isNotEmpty() && isHangul(text.last()) && !composesPhrases()) {
                committed = text.dropLast(1)
                preedit = text.takeLast(1)
            }
            flushTail = false
            val full = committed + preedit
            if (wine.length > committed.length && full.startsWith(wine)) {
                committed = wine
                preedit = full.substring(wine.length)
            }
            val same = wine.commonPrefixWith(committed).length
            repeat(wine.length - same) { erase() }
            val added = committed.substring(same)
            if (added.isNotEmpty() || preedit != winePreedit) Compositor.text(added, preedit)
            if (BuildConfig.DEBUG) Log.d(TAG, "  -> erase ${wine.length - same} add '$added' preedit '$preedit'")
            wine = committed
            winePreedit = preedit
            trim()
            imm.updateSelection(this@DisplayView, e.length, e.length, getComposingSpanStart(e), getComposingSpanEnd(e))
        }

        /** Only recent text matters to IMEs; drop the rest once nothing is being composed. */
        private fun trim() {
            val e = editable ?: return
            if (e.length <= MIRROR_MAX || getComposingSpanStart(e) >= 0) return
            val drop = e.length - MIRROR_KEEP
            e.delete(0, drop)
            wine = wine.drop(drop)
        }

        private fun erase() {
            Compositor.key(KEY_BACKSPACE, true)
            Compositor.key(KEY_BACKSPACE, false)
        }
    }

    private companion object {
        const val TAG = "LunarisIme"
        const val KEY_BACKSPACE = 14
        const val MIRROR_MAX = 64
        const val MIRROR_KEEP = 32

        fun isKana(c: Char) = c in '぀'..'ヿ' || c in 'ㇰ'..'ㇿ' || c in 'ｦ'..'ﾟ'

        fun isHangul(c: Char) = c in '가'..'힣' || c in 'ᄀ'..'ᇿ' ||
            c in '㄰'..'㆏' || c in 'ꥠ'..'꥿' || c in 'ힰ'..'퟿'
    }
}
