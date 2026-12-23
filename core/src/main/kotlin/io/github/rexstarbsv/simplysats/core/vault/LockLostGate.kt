// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vault

/** What the gate says about a lock that did not read: not an erase yet, or a lock that stayed unreadable on two starts. */
enum class LockLostVerdict { CLEAR, RETRY, LOST }

/** A one-bit note in app-private storage, kept outside the lock and the wallet files. */
interface LockLostMarker {
    fun isSet(): Boolean

    /** False when the note could not be written. */
    fun set(): Boolean
    fun clear()
}

class FileLockLostMarker(private val files: VaultFiles) : LockLostMarker {
    override fun isSet(): Boolean = files.exists(NAME)

    override fun set(): Boolean = runCatching { files.write(NAME, byteArrayOf(1)) }.isSuccess

    override fun clear() { runCatching { files.deleteFile(NAME) } }

    companion object { const val NAME = "lock_lost_seen" }
}

/**
 * A lock that does not read is reported as lost, and the erase offered, only when it failed on two separate app
 * starts. The first failure leaves a note and says retry; a lock that reads fine on a later start clears the note.
 * The note can only make the app more careful: a note that cannot be read or written never lets the erase through.
 * Failures in one run of the app count once, so the second start has to be a new run.
 */
class LockLostGate(private val marker: LockLostMarker) {
    var verdict: LockLostVerdict = LockLostVerdict.CLEAR
        private set

    val eraseAllowed: Boolean get() = verdict == LockLostVerdict.LOST

    fun observe(lost: Boolean): LockLostVerdict {
        if (!lost) {
            verdict = LockLostVerdict.CLEAR
            runCatching { marker.clear() }
            return verdict
        }
        if (verdict != LockLostVerdict.CLEAR) return verdict
        val seenBefore = runCatching { marker.isSet() }.getOrDefault(false)
        verdict = if (seenBefore) LockLostVerdict.LOST else {
            runCatching { marker.set() }
            LockLostVerdict.RETRY
        }
        return verdict
    }

    /** Takes the verdict this run already reached, so a second look in the same run (Back and open again) does not fall back. */
    fun adopt(v: LockLostVerdict) { verdict = v }

    /** After an erase: the lock is gone, so nothing is lost any more. */
    fun reset() {
        verdict = LockLostVerdict.CLEAR
        runCatching { marker.clear() }
    }
}
