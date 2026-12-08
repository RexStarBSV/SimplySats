// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.app

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import io.github.rexstarbsv.simplysats.core.lock.Throttle
import io.github.rexstarbsv.simplysats.core.lock.ThrottlePolicy
import io.github.rexstarbsv.simplysats.core.lock.ThrottleStore
import io.github.rexstarbsv.simplysats.core.vault.DeviceSeal
import io.github.rexstarbsv.simplysats.core.vault.LegacyThrottle
import io.github.rexstarbsv.simplysats.core.vault.SealedThrottleStore
import io.github.rexstarbsv.simplysats.core.vault.VaultFiles
import java.io.File

/**
 * Rate-limit PIN and password attempts. Each guess already costs Argon2id and a call to this phone's Keystore; this adds an
 * escalating delay on top, so a thief who tries guesses on the phone is limited in time whatever the speed of the app.
 *
 * A few free attempts (real people mistype), then an exponential back-off capped at five minutes (the numbers are in core's
 * [ThrottlePolicy]) and NEVER a permanent lockout and NEVER a wipe, because the PIN may be the only way the rightful owner
 * gets back in and there is no server to appeal to. Success resets the counter. Nothing here can reach a key or a file of the
 * vault. The wait is measured on the phone's elapsed-realtime clock, so changing the date does not shorten it; after a restart
 * of the phone the wall clock is used and cannot lengthen it beyond the delay (core's [Throttle]).
 *
 * What this does NOT do: it does not stop someone who can run code as the app (root, malware with root, a forensic exploit).
 * Such an attacker can read the lock file, and the delay does not apply to what they do next. The lock's check needs this phone's
 * Keystore HMAC key for every guess, which keeps that work on this phone and at the speed of its hardware, and a 6 digit PIN
 * (10^6 guesses) still gives that attacker hours to days, not cold-storage protection. That is why a wallet that keeps its words
 * on the phone asks for a password of 8 or more characters or a PIN of 10 or more digits. The counters are on this device only, sealed under a Keystore key that stays on it; a
 * copy of the files taken off the phone cannot check a guess at all without the Keystore key.
 */
object UnlockThrottle {
    private const val PREFS = "simplysats-vault"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The phone's elapsed-realtime clock: it does not move when the date is changed, and starts again at a restart. */
    fun monotonicMillis(): Long = SystemClock.elapsedRealtime()

    /** The count of starts of the phone, so a restart is told from a clock that merely looks smaller. */
    fun bootId(ctx: Context): String =
        Settings.Global.getInt(ctx.contentResolver, Settings.Global.BOOT_COUNT, -1).toString()

    /**
     * The counters as a sealed record in the vault's folder, under the Keystore seal key, which needs no typed secret
     * (the counters are read before one is typed). Counters left in the old plain preferences are moved over once
     * (format: gold/FORMAT-LEDGER.md).
     */
    fun store(ctx: Context, files: VaultFiles, seal: DeviceSeal): ThrottleStore =
        SealedThrottleStore(files, seal, legacy(ctx), System::currentTimeMillis, ::monotonicMillis) { bootId(ctx) }

    private fun legacy(ctx: Context) = object : LegacyThrottle {
        private fun there() = File(ctx.dataDir, "shared_prefs/$PREFS.xml").exists()

        override fun read(): Map<String, Any?>? = if (there()) prefs(ctx).all.takeIf { it.isNotEmpty() } else null

        override fun remove() {
            if (!there()) return
            prefs(ctx).edit().clear().commit()
            check(ctx.deleteSharedPreferences(PREFS)) { "could not remove the old counters" }
        }
    }

    /** The throttle of the vault: wall clock for the fallback, the monotonic clock for the wait. */
    fun throttle(ctx: Context, files: VaultFiles, seal: DeviceSeal): Throttle =
        Throttle(store(ctx, files, seal), System::currentTimeMillis, ::monotonicMillis) { bootId(ctx) }
}
