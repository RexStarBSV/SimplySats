// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vault

/** Process-wide: whether this run of the app has already been counted for the two-starts rules (the lost-lock note and both busy streaks). */
object ProcessStarts {
    private val counted = java.util.concurrent.atomic.AtomicBoolean()

    /** True only for the first start of this process. */
    fun takeFirst(): Boolean = counted.compareAndSet(false, true)

    /** The lost-lock verdict this run reached when it counted; a later look in the same run adopts it. Null: nothing lost seen. */
    @Volatile var lostVerdict: LockLostVerdict? = null

    /** An erase, or a test standing for a new run of the app. */
    fun reset() { counted.set(false); lostVerdict = null }
}

/**
 * Counts app starts in a row where the Keystore could not say whether the lock key is there. A key that is really
 * gone can look like a passing fault on some phones, and would otherwise show "busy" for ever. After [STARTS] such
 * starts spread over at least [SPAN_MILLIS], [exhausted] turns true and the vault treats the lock as unreadable,
 * which still needs the two separate starts of [LockLostGate] before any erase is offered.
 * Failures in one run of the app count once. A count that cannot be written or read never reaches the limit.
 */
class BusyStreak(private val files: VaultFiles, private val name: String, private val clock: () -> Long) {
    constructor(files: VaultFiles, clock: () -> Long) : this(files, NAME, clock)

    private var loaded = false
    private var count = 0
    private var first = 0L
    private var counted = false

    val exhausted: Boolean
        get() = synchronized(this) {
            load()
            count >= STARTS && clock() - first >= SPAN_MILLIS
        }

    /** One busy start. A second call in the same run does nothing. */
    fun note() = synchronized(this) {
        if (counted) return
        load()
        val now = clock()
        val nextCount = count + 1
        val nextFirst = if (count == 0) now else first
        val written = runCatching { files.write(name, "$nextCount:$nextFirst".toByteArray()) }.isSuccess
        if (written) { count = nextCount; first = nextFirst; counted = true }
    }

    /** The lock read fine, or was erased: the streak is over. */
    fun clear() = synchronized(this) {
        count = 0
        first = 0L
        loaded = true
        runCatching { files.deleteFile(name) }
    }

    private fun load() {
        if (loaded) return
        loaded = true
        val parts = runCatching { files.read(name)?.toString(Charsets.US_ASCII)?.split(':') }.getOrNull()
        val c = parts?.getOrNull(0)?.toIntOrNull()
        val f = parts?.getOrNull(1)?.toLongOrNull()
        if (parts?.size == 2 && c != null && f != null && c > 0 && f > 0) { count = c; first = f }
    }

    companion object {
        const val NAME = "keystore_busy_seen"
        const val STARTS = 5
        const val SPAN_MILLIS = 6L * 60 * 60 * 1000
    }
}
