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

    var level: Level = Level.LOCKED
        private set
    var fingerprintOn: Boolean = fingerprintOn
        private set
    private var secretTypedThisRun = false
    private var fingerprintFails = 0

    val unlocked: Boolean get() = level != Level.LOCKED

    /** Whether the fingerprint button may be offered now. */
    fun fingerprintUsable(): Boolean = fingerprintOn && secretTypedThisRun && fingerprintFails < MAX_FINGERPRINT_FAILS

    fun setFingerprintOn(on: Boolean) {
        fingerprintOn = on
        fingerprintFails = 0
    }

    /** The typed secret was right (checked by the vault). */
    fun secretAccepted() {
        level = Level.SECRET
        secretTypedThisRun = true
        fingerprintFails = 0
    }

    /** The fingerprint check passed. Returns false, and changes nothing, when it may not be used now. */
    fun fingerprintAccepted(): Boolean {
        if (!fingerprintUsable()) return false
        if (level == Level.LOCKED) level = Level.FINGERPRINT
        return true
    }

    /** A failed fingerprint try. Returns true when the fingerprint is now off until the secret is typed. */
    fun fingerprintRejected(): Boolean {
        if (fingerprintFails < MAX_FINGERPRINT_FAILS) fingerprintFails++
        return fingerprintFails >= MAX_FINGERPRINT_FAILS
    }

    /** Back to the lock screen (the app went to the background). That the secret was typed this run stays true. */
    fun relock() {
        level = Level.LOCKED
    }

    /** Whether [action] may go ahead on the present level without asking for the secret again. */
    fun allows(action: LockAction): Boolean = !action.needsTypedSecret && unlocked

    companion object {
        const val MAX_FINGERPRINT_FAILS = 5
    }
}
