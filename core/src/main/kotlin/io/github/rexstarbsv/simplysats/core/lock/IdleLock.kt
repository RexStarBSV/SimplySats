// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.lock

/**
 * The idle timer. [input] is called for every real touch or key press and nothing else (a looping animated QR or a
 * running scan is not input). [due] says the app should lock now: the time is up and nothing is running that must finish.
 * While a send, a broadcast or a backup write runs ([busy]) the lock waits, and it falls due as soon as that work ends.
 */
class IdleLock(
    private val clock: () -> Long,
    private val timeoutMillis: () -> Long,
    private val busy: () -> Boolean = { false },
    /** A screen that keeps the display awake for a paper step is shown: the idle time is at least [HELD_MILLIS], never off. */
    private val held: () -> Boolean = { false },
) {
    @Volatile private var last: Long = clock()

    /** A real touch or key press. */
    fun input() {
        last = clock()
    }

    /** Whether the app locks now. A clock that went back never locks early: the timer restarts from the new reading. */
    fun due(): Boolean {
        val now = clock()
        if (now < last) { last = now; return false }
        val idle = now - last
        val limit = if (held()) maxOf(timeoutMillis(), HELD_MILLIS) else timeoutMillis()
        return idle >= limit && (!busy() || idle >= limit + MAX_DEFER_MS)
    }

    /** One look of the timer's ticker: [unlocked] false (on the lock screen) keeps the timer fresh, so an unlock starts it from zero. */
    fun tick(unlocked: Boolean): Boolean {
        if (!unlocked) { input(); return false }
        return due()
    }

    companion object {
        /** The longest the lock waits for running work after the idle time is up. */
        const val MAX_DEFER_MS = 5 * 60_000L

        /** The idle time while a screen that keeps the display awake is shown, when the chosen time is shorter. */
        const val HELD_MILLIS = 15 * 60_000L
    }
}
