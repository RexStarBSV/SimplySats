// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.lock

/** What the person is doing, for the question "is a typed PIN or password needed for this?". */
enum class LockAction(val needsTypedSecret: Boolean) {
    VIEW_BALANCE(false),
    RECEIVE(false),
    SHOW_WORDS(true),
    ERASE_WALLET(true),
    CHANGE_LOCK(true),
    CHANGE_FINGERPRINT(true),
    SPEND(true),
}

/**
 * The state of one run of the app. A new process starts here, so after a restart the fingerprint is
 * not accepted until the PIN or password has been typed once. The fingerprint reaches the screens
 * and nothing else: no key, vault or file is ever opened by it (the vault takes only a typed secret).
 */
class SessionLock(fingerprintOn: Boolean = false) {
    enum class Level { LOCKED, FINGERPRINT, SECRET }

    @Volatile var level: Level = Level.LOCKED
        private set
    @Volatile var fingerprintOn: Boolean = fingerprintOn
        private set
    @Volatile private var secretTypedThisRun = false
    @Volatile private var fingerprintFails = 0

    /** How many times this run has accepted a secret or a fingerprint. A late opening relocks only when no newer acceptance happened. */
    @Volatile var acceptances: Int = 0
        private set

    val unlocked: Boolean get() = level != Level.LOCKED

    /** Whether the fingerprint button may be offered now. */
    @Synchronized fun fingerprintUsable(): Boolean = fingerprintOn && secretTypedThisRun && fingerprintFails < MAX_FINGERPRINT_FAILS

    @Synchronized fun setFingerprintOn(on: Boolean) {
        fingerprintOn = on
        fingerprintFails = 0
    }

    /** The typed secret was right (checked by the vault). */
    @Synchronized fun secretAccepted() {
        acceptances++
        level = Level.SECRET
        secretTypedThisRun = true
        fingerprintFails = 0
    }

    /** The fingerprint check passed. Returns false, and changes nothing, when it may not be used now. */
    @Synchronized fun fingerprintAccepted(): Boolean {
        if (!fingerprintUsable()) return false
        acceptances++
        if (level == Level.LOCKED) level = Level.FINGERPRINT
        return true
    }

    /** A failed fingerprint try. Returns true when the fingerprint is now off until the secret is typed. */
    @Synchronized fun fingerprintRejected(): Boolean {
        if (fingerprintFails < MAX_FINGERPRINT_FAILS) fingerprintFails++
        return fingerprintFails >= MAX_FINGERPRINT_FAILS
    }

    /** Back to the lock screen (the app went to the background). That the secret was typed this run stays true. */
    @Synchronized fun relock() {
        level = Level.LOCKED
    }

    /** Whether [action] may go ahead on the present level without asking for the secret again. */
    fun allows(action: LockAction): Boolean = !action.needsTypedSecret && unlocked

    companion object {
        const val MAX_FINGERPRINT_FAILS = 5
    }
}
