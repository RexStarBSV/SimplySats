// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vault

import io.github.rexstarbsv.simplysats.core.data.AppLock
import io.github.rexstarbsv.simplysats.core.data.UnlockResult
import io.github.rexstarbsv.simplysats.core.lock.LockError
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.lock.LockRules
import io.github.rexstarbsv.simplysats.core.lock.SessionLock

/**
 * The app lock over the [Vault]: the typed secret is checked by the vault (Argon2id, the Keystore, the
 * throttle), and the [SessionLock] remembers what this run of the app has seen. One instance per process, so
 * a restart begins locked and without a typed secret.
 */
class VaultAppLock(
    private val vault: Vault,
    override val hasSecureHardware: Boolean,
) : AppLock {
    private val session by lazy { SessionLock(vault.fingerprintOn()) }

    override val isSet: Boolean get() = vault.lockIsSet
    override val kind: LockKind? get() = vault.lockKind()
    override val acceptances: Int get() = session.acceptances
    override val isUnlocked: Boolean get() = session.unlocked && !mustChange
    override val fingerprintOn: Boolean get() = session.fingerprintOn && hasSecureHardware
    override val fingerprintUsable: Boolean get() = hasSecureHardware && !mustChange && session.fingerprintUsable()
    @Volatile
    override var mustChange: Boolean = false
        private set

    override fun setSecret(kind: LockKind, secret: String): LockError? = when (val r = vault.setLock(kind, secret)) {
        is VaultOutcome.Invalid -> r.error
        is VaultOutcome.Done -> { session.secretAccepted(); null }
        is VaultOutcome.Refused -> if (r.reason == Refusal.LOCK_EXISTS) error("the app lock is already set") else LockError.STORAGE_FAILED
        else -> error("the app lock is already set")
    }

    override fun verify(secret: String): UnlockResult = when (val r = KeyProbe.timed("pin check", { false }) { vault.verify(secret) }) {
        is VaultOutcome.Done -> {
            // set before the session counts as unlocked, so no reader sees "unlocked" with a lock that must change
            mustChange = vault.lockKind()?.let { !LockRules.meets(it, secret) } ?: false
            session.secretAccepted()
            UnlockResult.Ok
        }
        is VaultOutcome.Throttled -> UnlockResult.Throttled(r.waitSeconds)
        is VaultOutcome.Refused -> r.reason.storageProblem()?.let { UnlockResult.CannotOpen(it) } ?: UnlockResult.Wrong
        else -> UnlockResult.Wrong
    }

    override fun change(old: String, kind: LockKind, new: String): VaultOutcome<Unit> =
        vault.changeLock(old, kind, new).also { if (it is VaultOutcome.Done) { mustChange = false; session.secretAccepted() } }

    override fun setFingerprint(secret: String, on: Boolean): VaultOutcome<Unit> {
        if (on && !hasSecureHardware) return VaultOutcome.Refused(Refusal.KEY_UNAVAILABLE)
        val r = vault.setFingerprint(secret, on)
        if (r is VaultOutcome.Done) {
            session.setFingerprintOn(on)
            session.secretAccepted()
        }
        return r
    }

    override fun fingerprintAccepted(): Boolean = hasSecureHardware && !mustChange && session.fingerprintAccepted()
    override fun fingerprintRejected(): Boolean = session.fingerprintRejected()
    override fun relock() = session.relock()
}
