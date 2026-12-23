// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import android.content.Context
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView

/**
 * A focus request that cannot crash. Call it where the field is shown (inside a dialog's content, so the field is attached),
 * and put the result on the field. It retries across a few frames until the field is attached, guards every try, and then
 * brings the keyboard up.
 */
@Composable
fun rememberAutoFocus(): FocusRequester {
    val fr = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        repeat(5) {
            if (runCatching { fr.requestFocus() }.isSuccess) { keyboard?.show(); return@LaunchedEffect }
            withFrameNanos {}
        }
    }
    return fr
}

/**
 * The focus handle of one [AppField]. A private field is a platform text field, so it is focused through its own view; any
 * other field goes through [requester]. [request] never throws.
 */
class FieldFocus {
    val requester = FocusRequester()
    internal var edit: EditText? = null

    /**
     * Run when this field takes focus. A list of word fields uses it to scroll the one being typed
     * to the top of the screen, so the suggestions under it are not behind the keyboard and the
     * reader is not typing into the last visible line (operator, 2026-12-15).
     */
    var onFocused: (() -> Unit)? = null

    /** Take focus. Returns true once the field is attached and took it. Does not touch the keyboard; that is [showKeyboard]. */
    fun request(): Boolean {
        val view = edit
        return if (view != null) runCatching { view.requestFocus() }.getOrDefault(false)
        else runCatching { requester.requestFocus() }.isSuccess
    }

    /** Bring the soft keyboard up for a private field. Posted and retried a few times, because some keyboards bind to the
     *  window lazily and ignore the first request. Compose fields use the software-keyboard controller instead. */
    fun showKeyboard() {
        val view = edit ?: return
        val imm = view.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager ?: return
        fun attempt(left: Int) {
            runCatching {
                view.requestFocus()
                imm.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
            }
            if (left > 0 && !imm.isActive(view)) view.postDelayed({ attempt(left - 1) }, 80L)
        }
        view.post { attempt(6) }
    }
}

/** A [FieldFocus] that takes focus by itself when [auto] is set, with the same retry and guard as [rememberAutoFocus]. */
@Composable
fun rememberFieldFocus(auto: Boolean = false): FieldFocus {
    val focus = remember { FieldFocus() }
    if (auto) AutoFocusEffect(focus)
    return focus
}

/** Takes focus for [focus] once its field is attached: a few tries across frames, each guarded. */
@Composable
fun AutoFocusEffect(focus: FieldFocus) {
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        repeat(8) {
            if (focus.request()) {
                if (focus.edit != null) focus.showKeyboard() else keyboard?.show()
                return@LaunchedEffect
            }
            withFrameNanos {}
        }
    }
}

/**
 * Put where a screen with a secret field is shown: when the screen leaves (a correct unlock, a finished restore, a sent
 * sweep), focus is dropped and the keyboard hidden, so the next screen does not open under a keypad. A screen that wants
 * the keyboard asks for it after this runs.
 */
@Composable
fun HideKeyboardOnLeave() {
    val view = LocalView.current
    val keyboard = LocalSoftwareKeyboardController.current
    DisposableEffect(view) {
        onDispose {
            runCatching { keyboard?.hide() }
            runCatching {
                view.clearFocus()
                (view.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)?.hideSoftInputFromWindow(view.windowToken, 0)
            }
        }
    }
}
