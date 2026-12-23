// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.model.StartResult
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.vault.Unreadable
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** How often a wallet record is opened with its Keystore key: once per process while its bytes stay the same. */
class VaultOpenCountTest {
    private val pin = "4829150731"

    private fun rigWith(n: Int): VaultRig {
        val r = VaultRig()
        assertIs<VaultOutcome.Done<Unit>>(r.vault.setLock(LockKind.PIN, pin))
        repeat(n) { i ->
            assertIs<VaultOutcome.Done<*>>(r.vault.addWithSeed(r.vault.newId(), NewWords.generate(12, null), "", "W$i", pin))
        }
        return r
    }

    private fun VaultRig.mark(): Int = keys.getCalls.size

    private fun VaultRig.opensSince(m: Int, ids: List<String>) = keys.getCalls.drop(m).count { a -> ids.any { a.endsWith(it) } }

    @Test
    fun startOpensEachRecordOnceNotThreeTimes() {
        val cold = rigWith(20).restart()
        val ids = cold.files.dirs("wallets")
        assertEquals(20, ids.size)
        val m = cold.mark()
        assertEquals(StartResult.Ready, cold.wallets.start())
        val n = cold.opensSince(m, ids)
        assertTrue(n <= 20, "start opened $n records for 20 wallets")
    }

    @Test
    fun addingAWalletAfterStartCostsASmallConstant() {
        val r = rigWith(20).restart()
        r.wallets.start()
        val ids = r.files.dirs("wallets")
        val m = r.mark()
        assertIs<VaultOutcome.Done<*>>(r.vault.addWithSeed(r.vault.newId(), NewWords.generate(12, null), "", "N", pin))
        val n = r.opensSince(m, ids + r.files.dirs("wallets"))
        assertTrue(n <= 3, "adding wallet 21 opened $n records")
    }

    @Test
    fun restoringManyWalletsIsNotQuadratic() {
        val r = VaultRig()
        assertIs<VaultOutcome.Done<Unit>>(r.vault.setLock(LockKind.PIN, pin))
        repeat(20) { i ->
            assertIs<VaultOutcome.Done<*>>(r.vault.addWithSeed(r.vault.newId(), NewWords.generate(12, null), "", "W$i", pin))
        }
        val n = r.opensSince(0, r.files.dirs("wallets"))
        assertTrue(n <= 3 * 20, "restoring 20 wallets opened $n records")
    }

    @Test
    fun metaReadsOneRecordAndOnlyOnce() {
        val r = rigWith(20).restart()
        val id = r.files.dirs("wallets").first()
        val ids = r.files.dirs("wallets")
        val m = r.mark()
        assertNotNull(r.vault.meta(id))
        assertEquals(1, r.opensSince(m, ids))
        val m2 = r.mark()
        assertNotNull(r.vault.meta(id))
        assertEquals(0, r.opensSince(m2, ids))
    }

    @Test
    fun changedBytesAreOpenedAgain() {
        val r = rigWith(3).restart()
        val ids = r.files.dirs("wallets")
        r.vault.list()
        val id = ids.first()
        assertIs<VaultOutcome.Done<*>>(r.vault.rename(id, "Renamed"))
        val m = r.mark()
        assertEquals("Renamed", r.vault.meta(id)?.name)
        assertEquals(1, r.opensSince(m, ids))
    }

    @Test
    fun aSwappedOrTamperedFileIsStillCaughtAfterACachedRead() {
        val r = rigWith(3).restart()
        val (a, b) = r.files.dirs("wallets")
        assertEquals(3, r.vault.list().wallets.size)
        val good = r.files.map["wallets/$a/wallet.json"]!!.copyOf()
        // another wallet's file put in a's place
        r.files.map["wallets/$a/wallet.json"] = r.files.map["wallets/$b/wallet.json"]!!.copyOf()
        var l = r.vault.list()
        assertEquals(listOf(a), l.damaged.map { it.id })
        assertNull(r.vault.meta(a))
        // flipped ciphertext
        val bad = good.copyOf()
        val at = String(bad, Charsets.UTF_8).indexOf("\"ct\":\"") + 12
        bad[at] = if (bad[at] == 'A'.code.toByte()) 'B'.code.toByte() else 'A'.code.toByte()
        r.files.map["wallets/$a/wallet.json"] = bad
        l = r.vault.list()
        assertEquals(listOf(a), l.damaged.map { it.id })
        // the real file again
        r.files.map["wallets/$a/wallet.json"] = good
        assertEquals(3, r.vault.list().wallets.size)
    }

    @Test
    fun aFailureIsNeverCached() {
        val r = rigWith(2).restart()
        val ids = r.files.dirs("wallets")
        val gone = ids.first()
        val key = r.keys.keys.entries.first { it.key.endsWith(gone) && !it.key.endsWith("seed") }
        r.keys.keys.remove(key.key)
        val m = r.mark()
        assertEquals(listOf(gone), r.vault.list().damaged.map { it.id })
        assertEquals(listOf(gone), r.vault.list().damaged.map { it.id })
        assertEquals(2, r.keys.getCalls.drop(m).count { it == key.key }, "each try asks the Keystore again")
        r.keys.keys[key.key] = key.value
        assertEquals(2, r.vault.list().wallets.size)
    }

    @Test
    fun aKeyLostWhileRunningIsNotHiddenFromTheUnreadableCheck() {
        val r = rigWith(2)
        r.wallets.start()
        assertEquals(2, r.vault.list().wallets.size)
        for (id in r.files.dirs("wallets")) r.keys.keys.keys.filter { it.endsWith(id) }.toList().forEach { r.keys.keys.remove(it) }
        assertEquals(Unreadable.WALLETS_DAMAGED, r.vault.unreadable())
    }
}
