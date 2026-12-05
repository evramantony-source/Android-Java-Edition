package dev.verdant.controls

import android.annotation.SuppressLint
import android.content.Context
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager

/**
 * An invisible view that receives the on-screen keyboard and types into the game (Zalith's
 * text input). Suggestions are turned off so keyboards send plain characters; words a
 * keyboard still composes are typed as they change.
 */
@SuppressLint("ViewConstructor")
class ImeInputView(context: Context, private val input: GameInput, private val onKey: (KeyEvent) -> Boolean) : View(context) {
    private val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
    var showing = false
        private set

    init {
        isFocusable = true
        isFocusableInTouchMode = true
    }

    override fun onCheckIsTextEditor() = true

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_ACTION_DONE
        return Connection()
    }

    fun show() {
        showing = true
        requestFocus()
        imm.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
    }

    fun hide() {
        showing = false
        imm.hideSoftInputFromWindow(windowToken, 0)
        clearFocus()
    }

    fun toggle() = if (showing) hide() else show()

    private fun type(text: CharSequence) {
        text.forEach { c -> if (c == '\n') input.tap(Glfw.KEY_ENTER) else input.char(c) }
    }

    private inner class Connection : BaseInputConnection(this, false) {
        private var composing = ""

        override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
            replaceComposing(text.toString()); composing = ""
            return true
        }

        override fun setComposingText(text: CharSequence, newCursorPosition: Int): Boolean {
            replaceComposing(text.toString())
            return true
        }

        override fun finishComposingText(): Boolean { composing = ""; return true }

        private fun replaceComposing(next: String) {
            val common = composing.commonPrefixWith(next).length
            repeat(composing.length - common) { input.tap(Glfw.KEY_BACKSPACE) }
            type(next.substring(common))
            composing = next
        }

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
            repeat(beforeLength.coerceAtMost(64)) { input.tap(Glfw.KEY_BACKSPACE) }
            return true
        }

        override fun sendKeyEvent(event: KeyEvent): Boolean = onKey(event)

        override fun performEditorAction(actionCode: Int): Boolean { input.tap(Glfw.KEY_ENTER); return true }
    }
}
