// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.lock

/**
 * The delay after wrong PINs and passwords. A few free tries, then 1 s doubling to a cap of five minutes.
 * There is no wipe, no lockout for good and no way from here to any key: the throttle only says "wait".
 * The Android `UnlockThrottle` keeps the counters on the phone and uses this formula.
 */
object ThrottlePolicy {
    const val FREE_ATTEMPTS = 4
    const val MAX_DELAY_MS = 5 * 60 * 1000L

    fun delayMs(fails: Int): Long = when {
        fails <= FREE_ATTEMPTS -> 0L
        else -> minOf(MAX_DELAY_MS, 1000L shl minOf(fails - FREE_ATTEMPTS - 1, 9))
    }
}

/**
 * What the phone remembers between tries: how many failed, the wait the last failure started, and the two clocks
 * read at that moment. [boot] names the run of the phone ([startMono] only means something inside it).
 */
class ThrottleState(val fails: Int, val delayMs: Long, val startMono: Long, val startWall: Long, val boot: String)

interface ThrottleStore {
    fun load(): ThrottleState?
    fun save(state: ThrottleState)
    fun clear()
}

class MemoryThrottleStore : ThrottleStore {
    private var state: ThrottleState? = null
    override fun load() = state
    override fun save(state: ThrottleState) { this.state = state }
    override fun clear() { state = null }
    fun fails(): Int = state?.fails ?: 0
}

/**
 * The wait is measured on a monotonic clock, so setting the phone's clock changes nothing while it runs. After a
 * restart of the phone (a different [boot]) the monotonic reading means nothing, so the wall clock is used, and it
 * can never lengthen the wait beyond the delay the last failure started (a clock that was far ahead and was then
 * corrected costs nothing extra). The counter of failures never depends on a clock.
 */
class Throttle(
    private val store: ThrottleStore,
    private val wall: () -> Long,
    private val mono: () -> Long = wall,
    private val boot: () -> String = { "" },
) {
    /** Milliseconds still to wait before another attempt is looked at (0 = go ahead). */
    fun blockedMs(): Long {
        val s = store.load() ?: return 0L
        if (s.delayMs <= 0L) return 0L
        val m = mono()
        val elapsed = if (s.boot == boot() && m >= s.startMono) m - s.startMono else maxOf(0L, wall() - s.startWall)
        return (s.delayMs - elapsed).coerceIn(0L, s.delayMs)
    }

    fun fails(): Int = store.load()?.fails ?: 0

    fun recordFailure() {
        val fails = fails() + 1
        store.save(ThrottleState(fails, ThrottlePolicy.delayMs(fails), mono(), wall(), boot()))
    }

    fun recordSuccess() = store.clear()
}

/**
 * The throttle counters as the phone's preferences held them, read once to move them into the sealed record. Version 2:
 * `unlock_v`, `unlock_fails`, `unlock_delay_ms`, `unlock_start_mono`, `unlock_start_wall`, `unlock_boot`. Any other version
 * (the first one had no `unlock_v`) reads as the longest wait from now, never as no wait (gold/FORMAT-LEDGER.md).
 */
object ThrottlePrefs {
    const val VERSION = 2
    const val V = "unlock_v"
    const val FAILS = "unlock_fails"
    const val DELAY = "unlock_delay_ms"
    const val START_MONO = "unlock_start_mono"
    const val START_WALL = "unlock_start_wall"
    const val BOOT = "unlock_boot"

    fun write(s: ThrottleState): Map<String, Any> = linkedMapOf(
        V to VERSION, FAILS to s.fails, DELAY to s.delayMs, START_MONO to s.startMono, START_WALL to s.startWall, BOOT to s.boot,
    )

    /** [values] are the stored entries; [wallNow], [monoNow] and [boot] are the clocks now, used for the missing fields. */
    fun read(values: Map<String, Any?>, wallNow: Long, monoNow: Long, boot: String): ThrottleState? {
        val fails = (values[FAILS] as? Number)?.toInt() ?: return null
        if (fails <= 0) return null
        return when ((values[V] as? Number)?.toInt()) {
            VERSION -> ThrottleState(
                fails,
                ((values[DELAY] as? Number)?.toLong() ?: ThrottlePolicy.MAX_DELAY_MS).coerceIn(0L, ThrottlePolicy.MAX_DELAY_MS),
                (values[START_MONO] as? Number)?.toLong() ?: monoNow,
                (values[START_WALL] as? Number)?.toLong() ?: wallNow,
                values[BOOT] as? String ?: boot,
            )
            else -> ThrottleState(maxOf(fails, ThrottlePolicy.FREE_ATTEMPTS + 10), ThrottlePolicy.MAX_DELAY_MS, monoNow, wallNow, boot)
        }
    }
}
