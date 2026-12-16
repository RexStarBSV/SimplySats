// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.backup

/**
 * The system print dialog is another app on top of this one, and choosing a printer and reading the preview takes
 * longer than picking a file, so a print job has its own guard, released when the job ends. The cap is [MAX_MS]
 * (10 minutes): long enough for a slow printer choice, short enough that a phone left on the dialog still locks.
 * When the cap runs out on a secret print, [secretLost] stays true until [takeReminder], so the reminder to destroy
 * the test prints can still be shown after the unlock.
 */
class PrintGuard(private val now: () -> Long) {
    private var since = -1L
    private var secret = false
    private var lost = false

    fun begin(secret: Boolean) { since = now(); this.secret = secret }
    fun end() { since = -1L; secret = false }

    /**
     * The print job ended. A job that outlived the cap leaves the guard expired, so the app, coming back from the dialog,
     * still locks as promised and the reminder for a secret print is kept; a job inside the cap just lets go.
     */
    fun finish() { if (!expired()) end() }

    fun holding(): Boolean = since >= 0 && now() - since < MAX_MS
    fun expired(): Boolean = since >= 0 && !holding()

    /** The cap ran out on a secret print: remember it, and let go of the guard. Call when the app locks. */
    fun expire() {
        if (expired() && secret) lost = true
        if (expired()) end()
    }

    /** True once if a secret print was cut off by the cap. */
    fun takeReminder(): Boolean = lost.also { lost = false }

    companion object { const val MAX_MS = 600_000L }
}
