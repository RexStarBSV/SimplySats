// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.data

import io.github.rexstarbsv.simplysats.core.lock.LockError
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.lock.LockRules
import io.github.rexstarbsv.simplysats.core.lock.ThrottlePolicy
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome

/** In-memory stand-in for the view model tests: the real floors and the real delays, no keys. */
class FakeAppLock(
    private val clock: () -> Long = System::currentTimeMillis,
    override val hasSecureHardware: Boolean = true,
) : AppLock {
    private var secret: String? = null
    private var lockKind: LockKind? = null
    private var failures = 0
    private var lockedUntil = 0L
    private var fingerprint = false

    override val isSet: Boolean get() = secret != null
    override val kind: LockKind? get() = lockKind
    private var unlockedFlag = true
    override val isUnlocked: Boolean get() = unlockedFlag && !mustChange
    override val fingerprintOn: Boolean get() = fingerprint
    override val fingerprintUsable: Boolean get() = fingerprint && !mustChange
    override var mustChange: Boolean = false
        private set

    override fun setSecret(kind: LockKind, secret: String): LockError? {
        LockRules.check(kind, secret)?.let { return it }
        this.secret = secret
        lockKind = kind
        failures = 0
        return null
    }

    /** A lock as an older version made it: no rule applied. For the tests of the upgrade path only. */
    fun seedOlder(kind: LockKind, secret: String) {
        this.secret = secret
        lockKind = kind
        failures = 0
    }

    override fun verify(secret: String): UnlockResult {
        val now = clock()
        if (now < lockedUntil) return UnlockResult.Throttled(((lockedUntil - now + 999) / 1000).toInt())
        if (secret == this.secret) {
            failures = 0
            mustChange = lockKind?.let { !LockRules.meets(it, secret) } ?: false
            unlockedFlag = true
            return UnlockResult.Ok
        }
        failures++
        val delay = ThrottlePolicy.delayMs(failures)
        if (delay > 0) {
            lockedUntil = now + delay
            return UnlockResult.Throttled(((delay + 999) / 1000).toInt())
        }
        return UnlockResult.Wrong
    }

    override fun change(old: String, kind: LockKind, new: String): VaultOutcome<Unit> {
        LockRules.check(kind, new)?.let { return VaultOutcome.Invalid(it) }
        if (old != secret) return VaultOutcome.WrongSecret
        secret = new
        lockKind = kind
        mustChange = false
        return VaultOutcome.Done(Unit)
    }

    override fun setFingerprint(secret: String, on: Boolean): VaultOutcome<Unit> {
        if (secret != this.secret) return VaultOutcome.WrongSecret
        fingerprint = on
        return VaultOutcome.Done(Unit)
    }

    override fun fingerprintAccepted(): Boolean = fingerprint && !mustChange
    override fun fingerprintRejected(): Boolean = false
    override fun relock() { unlockedFlag = false }
}
