// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.model

/**
 * The show/hide toggle of a password, PIN, 25th word or paper word field. A field starts hidden and is hidden again at
 * once when it loses focus, when the window loses focus (the notification shade, a dialog, another app) and when the
 * screen is left or goes to the background. Only the owner's tap on the toggle shows it.
 */
class Reveal(startShown: Boolean = false) {
    var shown: Boolean = startShown
        private set

    fun toggle() {
        shown = !shown
    }

    fun fieldFocusChanged(hasFocus: Boolean) {
        if (!hasFocus) shown = false
    }

    fun windowFocusChanged(hasFocus: Boolean) {
        if (!hasFocus) shown = false
    }

    fun screenLeft() {
        shown = false
    }
}
