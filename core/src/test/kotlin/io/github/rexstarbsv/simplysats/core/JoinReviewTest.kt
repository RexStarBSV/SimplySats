// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.UnlockResult
import io.github.rexstarbsv.simplysats.core.data.UnreadableKind
import io.github.rexstarbsv.simplysats.core.ledger.LedgerHub
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.lock.Throttle
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.model.WalletInfo
import io.github.rexstarbsv.simplysats.core.vault.Vault
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import io.github.rexstarbsv.simplysats.core.vault.VaultWallets
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The start never removes a sealed seed, a temp copy of one or its key, and a read that fails never counts as an answer. */
class JoinReviewTest {
    private val pin = "4829150731"
    private fun info(r: LedgerRig, id: String) = WalletInfo(id, id, ColdLevel.ONE, TestnetSeals.wallet(r.account.pubKey), true, true, 24, false)

    private fun two(files: MemoryFiles = MemoryFiles()): Pair<VaultRig, String> {
        val r = VaultRig(files = files); r.vault.setLock(LockKind.PIN, pin)
        val id = r.vault.newId(); r.vault.addWithSeed(id, PHRASE_24, "", "W", pin); r.vault.addWithSeed(r.vault.newId(), PHRASE_12, "", "O", pin)
        return r to id
    }

    /** What Android's allNames gives when the seed file's own stat fails: File.isFile is false, so the name is dropped, while Os.stat says "cannot tell". */
    @Test fun d_aSeedWhoseLookFailsIsDroppedFromTheListing() {
        var target = ""
        val files = object : MemoryFiles() {
            override fun allNames(dir: String): List<String>? = super.allNames(dir)?.filterNot { target.isNotEmpty() && "$dir/$it" == target }
            override fun provenAbsent(path: String): Boolean = if (path == target) false else super.provenAbsent(path)
        }
        val (r, id) = two(files)
        files.map.remove("wallets/$id/wallet.json"); target = "wallets/$id/seed_state.json"
        r.wallets.start()
        assertTrue(files.map.containsKey(target), "a seed whose look fails is kept with its key")
    }

    @Test fun e_levelOneRecordWithOnlyATempCopyOfTheSeed() {
        val (r, id) = two()
        val seed = r.files.map.remove("wallets/$id/seed_state.json")!!
        r.files.map["wallets/$id/seed_state.json.tmp"] = seed
        val keys = r.keys.keys.keys.count { id in it }
        r.wallets.start()
        val after = r.keys.keys.keys.count { id in it }
        assertTrue(r.files.map.containsKey("wallets/$id/seed_state.json.tmp") && after == keys, "temp copy gone, keys $keys -> $after")
        assertEquals(ColdLevel.ONE, r.wallets.wallets().first { it.id == id }.level, "no repair: cannot tell")
    }

    @Test fun f_aLevelOneRecordProvenWithoutSeedIsLevelTwoAndAFaultIsNot() {
        val (r, id) = two()
        r.files.map.remove("wallets/$id/seed_state.json"); r.wallets.start()
        assertEquals(ColdLevel.TWO, r.wallets.wallets().first { it.id == id }.level)
        for (mode in 0..1) {
            var on = false
            val f = object : MemoryFiles() {
                override fun read(path: String) = if (on && path.endsWith("seed_state.json")) null else super.read(path)
                override fun provenAbsent(path: String) = if (on && mode == 0 && path.endsWith("seed_state.json")) false else super.provenAbsent(path)
                override fun allNames(dir: String) = if (on && mode == 1) null else super.allNames(dir)
            }
            val (q, i) = two(f); on = true; q.wallets.start()
            assertTrue(f.map.containsKey("wallets/$i/seed_state.json"))
            assertEquals(ColdLevel.ONE, q.wallets.wallets().first { it.id == i }.level)
        }
    }

    @Test fun g_oneRecordWhoseReadThrows() {
        var on = ""
        val f = object : MemoryFiles() { override fun read(path: String): ByteArray? { if (on.isNotEmpty() && path == on) throw java.io.FileNotFoundException("EACCES"); return super.read(path) } }
        val (r, id) = two(f); on = "wallets/$id/wallet.json"
        val out = runCatching { r.wallets.start() }
        assertTrue(out.isSuccess, "the whole start throws: ${out.exceptionOrNull()}")
        assertEquals(listOf(id), r.wallets.damaged().map { it.id })
        assertTrue(r.files.map.keys.any { it.startsWith("wallets/$id/seed") })
    }

    @Test fun i_onlyWalletLeftHalfAdded() {
        val a = VaultRig(); a.vault.setLock(LockKind.PIN, pin)
        val id = a.vault.newId(); a.vault.addWithSeed(id, PHRASE_24, "", "W", pin); a.files.map.remove("wallets/$id/wallet.json")
        val b = a.restart(); val out = b.wallets.start()
        assertTrue(out is io.github.rexstarbsv.simplysats.core.model.StartResult.Failed, "start=$out")
        assertEquals(UnreadableKind.WALLETS_DAMAGED, b.wallets.unreadable())
        assertTrue(b.files.map.keys.any { it.startsWith("wallets/$id/seed") }, "the seed is still there")
        assertEquals(listOf(id), b.wallets.damaged().map { it.id })
    }

    @Test fun j_aStaleDamagedEntryIsNotErasedWhenTheWalletOpensNow() {
        val (r, id) = two()
        val rec = r.files.map.remove("wallets/$id/wallet.json")!!
        r.wallets.start(); assertEquals(1, r.wallets.damaged().size)
        r.files.map["wallets/$id/wallet.json"] = rec
        r.wallets.eraseDamaged(id, pin)
        assertTrue(r.files.map.containsKey("wallets/$id/seed_state.json"), "a wallet that opens again was erased as a damaged entry")
    }

    @Test fun k_noLockAndOnlyAHeldFolder() {
        val (r, id) = two()
        r.files.map.keys.removeAll { it.startsWith("wallets/") && !it.startsWith("wallets/$id/") }
        r.files.map.remove("wallets/$id/wallet.json"); r.files.map.remove("lock.json")
        val out = r.wallets.start()
        assertTrue(out is io.github.rexstarbsv.simplysats.core.model.StartResult.Failed, "no lock and a folder with a seed is not a first run: $out")
        assertTrue(r.files.map.keys.any { it.startsWith("wallets/$id/seed") })
    }
}
