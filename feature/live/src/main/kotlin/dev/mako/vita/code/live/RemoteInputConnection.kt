package dev.mako.vita.code.live

import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo

/** What a soft keyboard says to something that keeps no text of its own. */
internal interface RemoteKeyboard {
    fun type(text: String)
    fun deleteBefore(count: Int)
    fun deleteAfter(count: Int) = Unit
    fun enter()

    /** Text still being put together, such as a syllable. Empty once it is done. */
    fun compose(text: String) = Unit
}

/**
 * Passes on everything a soft keyboard does the moment it does it. The field behind it is always
 * empty, so the keyboard has nothing to correct, complete or learn from.
 */
internal class RemoteInputConnection(view: View, private val keyboard: RemoteKeyboard) : BaseInputConnection(view, true) {
    private var composing = ""

    override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
        finish(null)
        // Some keyboards send the return key as text.
        if (text == "\n") keyboard.enter() else if (text.isNotEmpty()) keyboard.type(text.toString())
        return true
    }

    override fun setComposingText(text: CharSequence, newCursorPosition: Int): Boolean {
        composing = text.toString()
        keyboard.compose(composing)
        return true
    }

    override fun setComposingRegion(start: Int, end: Int) = true

    override fun finishComposingText(): Boolean {
        finish(composing)
        return true
    }

    private fun finish(text: String?) {
        if (composing.isEmpty()) return
        composing = ""
        keyboard.compose("")
        if (!text.isNullOrEmpty()) keyboard.type(text)
    }

    /** Drops a half-made syllable, for input that did not come from the keyboard. */
    fun forget() = finish(null)

    override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
        if (beforeLength > 0) keyboard.deleteBefore(beforeLength.coerceAtMost(MaxDelete))
        if (afterLength > 0) keyboard.deleteAfter(afterLength.coerceAtMost(MaxDelete))
        return true
    }

    override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int) = deleteSurroundingText(beforeLength, afterLength)

    override fun performEditorAction(actionCode: Int): Boolean {
        finish(composing)
        keyboard.enter()
        return true
    }

    override fun sendKeyEvent(event: KeyEvent): Boolean {
        finish(composing)
        return super.sendKeyEvent(event)
    }

    override fun getTextBeforeCursor(length: Int, flags: Int): CharSequence = ""
    override fun getTextAfterCursor(length: Int, flags: Int): CharSequence = ""
    override fun getSelectedText(flags: Int): CharSequence? = null

    companion object {
        private const val MaxDelete = 1024

        /** A keyboard without suggestions, corrections or a memory of what was typed. */
        fun describe(info: EditorInfo, action: Int) {
            info.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            info.imeOptions = action or EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            info.initialSelStart = 0
            info.initialSelEnd = 0
        }
    }
}
