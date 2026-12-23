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
    private var drop: () -> Unit = {}

    fun begin(secret: Boolean) { since = now(); this.secret = secret }
    fun end() { since = -1L; secret = false; drop = {} }

    /** What lets go of a secret page that the open print dialog still holds; run when the app locks under the dialog. */
    fun onLock(letGo: () -> Unit) { drop = letGo }

    /**
     * Opens the print dialog under the guard. A second tap while a job holds the guard is ignored, so two dialogs never
     * run on one guard (the first one's end would release it under the second). When [launch] answers false or throws,
     * the guard is let go at once: no job exists to end it, and the app would otherwise stay unlocked in the background
     * for the whole cap. Returns true only when a job was started.
     */
    fun tryStart(secret: Boolean, onFail: () -> Unit = {}, launch: () -> Boolean): Boolean {
        if (holding()) return false
        begin(secret)
        val started = try { launch() } catch (e: Exception) { false }
        if (!started) { end(); onFail() }
        return started
    }

    /**
     * The print job ended. A job that outlived the cap leaves the guard expired, so the app, coming back from the dialog,
     * still locks as promised and the reminder for a secret print is kept; a job inside the cap just lets go.
     */
    fun finish() { if (!expired()) end() }

    fun holding(): Boolean = since >= 0 && now() - since < MAX_MS
    fun expired(): Boolean = since >= 0 && !holding()

    /** The cap ran out on a secret print: remember it, and let go of the guard. Call when the app locks. */
    fun expire() {
        if (expired()) cut()
    }

    /** The phone's screen went off: the guard ends at once, and a secret print still owes its reminder. */
    fun cut() {
        if (since >= 0 && secret) lost = true
        val letGo = drop
        end()
        letGo()
    }

    /** True once if a secret print was cut off by the cap or by the screen going off. */
    fun takeReminder(): Boolean = lost.also { lost = false }

    companion object { const val MAX_MS = 600_000L }
}
