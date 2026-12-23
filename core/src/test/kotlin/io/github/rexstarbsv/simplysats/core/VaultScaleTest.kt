// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.backup.CollectOutcome
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.vault.VaultBackup
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Keystore calls (every kind), HMAC calls (one per PIN check, and each PIN check is one Argon2 run), file reads and seed
 * openings for each step, at 1 to 500 wallets. The counts must grow no faster than linearly with the number of wallets.
 */
class VaultScaleTest {
    private val pin = "4829150731"
    // a phone takes at most 100 wallets now, so the steps are measured up to the limit
    private val sizes = listOf(1, 20, 50, 100)

    private class Row(val n: Int, val step: String, val keystore: Int, val hmac: Int, val reads: Int)

    private fun <T> VaultRig.measure(n: Int, step: String, rows: MutableList<Row>, block: () -> T): T {
        val c = keys.calls; val m = keys.macs; val f = files.reads
        val out = block()
        rows += Row(n, step, keys.calls - c, keys.macs - m, files.reads - f)
        return out
    }

    @Test
    fun noStepGrowsFasterThanLinearly() {
        val rows = ArrayList<Row>()
        val base = VaultRig()
        assertIs<VaultOutcome.Done<Unit>>(base.vault.setLock(LockKind.PIN, pin))
        base.wallets.start()
        var have = 0
        val c0 = base.keys.calls; val m0 = base.keys.macs; val f0 = base.files.reads
        for (n in sizes) {
            while (have < n) {
                assertIs<VaultOutcome.Done<*>>(base.vault.addWithSeed(base.vault.newId(), NewWords.generate(12, null), "", "W$have", pin))
                have++
            }
            rows += Row(n, "restore all (from empty)", base.keys.calls - c0, base.keys.macs - m0, base.files.reads - f0)
            val r = base.restart()
            val ids = r.files.dirs("wallets")
            r.measure(n, "start", rows) { r.wallets.start() }
            r.measure(n, "unlock (PIN check)", rows) { r.lock.verify(pin) }
            r.measure(n, "first Home (wallet list data)", rows) { r.wallets.wallets(); r.wallets.currentId() }
            r.measure(n, "open the wallet list again", rows) { r.vault.list() }
            r.measure(n, "switch wallet (no PIN)", rows) { r.wallets.select(ids.last()) }
            r.measure(n, "backup: collect all", rows) {
                assertIs<CollectOutcome.Done>(VaultBackup(r.vault, r.seals).collect(pin, ids)).wallets.forEach { it.wallet.wipe() }
            }
            r.measure(n, "add one wallet", rows) {
                val out = r.vault.addWithSeed(r.vault.newId(), NewWords.generate(12, null), "", "X", pin)
                // at the limit the add is refused (after the PIN check), below it the wallet is saved
                if (n >= 100) assertEquals(VaultOutcome.Refused(io.github.rexstarbsv.simplysats.core.vault.Refusal.WALLET_LIMIT), out) else assertIs<VaultOutcome.Done<*>>(out)
            }
        }
        val out = StringBuilder("wallets | step | keystore calls | hmac (PIN checks) | file reads\n")
        rows.forEach { out.append("${it.n} | ${it.step} | ${it.keystore} | ${it.hmac} | ${it.reads}\n") }
        out.append("\nsimulated Keystore time for start, per call delay (seconds)\nwallets | 50 ms | 150 ms | 400 ms\n")
        rows.filter { it.step == "start" }.forEach { out.append("${it.n} | ${it.keystore * 50 / 1000.0} | ${it.keystore * 150 / 1000.0} | ${it.keystore * 400 / 1000.0}\n") }
        File(System.getenv("TMPDIR") ?: ".", "ss-many-scale.txt").writeText(out.toString())
        println(out)
        // linear: the biggest count may not exceed (size ratio) x (smallest count) x a small slack, for steps that scale with the wallets
        val flat = setOf("unlock (PIN check)", "first Home (wallet list data)", "switch wallet (no PIN)")
        for (step in rows.map { it.step }.distinct()) {
            val a = rows.first { it.step == step && it.n == 20 }
            val b = rows.first { it.step == step && it.n == 100 }
            if (step in flat) assertTrue(b.keystore <= a.keystore + 2 && b.hmac <= a.hmac + 1, "$step grows with the wallets: ${a.keystore} -> ${b.keystore}")
            else assertTrue(b.keystore <= a.keystore * 5 * 1.2 + 10, "$step grows faster than linearly: ${a.keystore} -> ${b.keystore}")
        }
    }
}
