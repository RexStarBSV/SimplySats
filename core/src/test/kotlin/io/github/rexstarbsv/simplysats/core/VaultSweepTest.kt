// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.StorageProblem
import io.github.rexstarbsv.simplysats.core.data.UnreadableWallet
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.model.StartResult
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The start never removes anything that may hold sealed words, and never on a read that only failed. */
class VaultSweepTest {
    private val pin = "4829150731"

    private fun rigWithWallet(): Pair<VaultRig, String> {
        val r = VaultRig()
        assertIs<VaultOutcome.Done<Unit>>(r.vault.setLock(LockKind.PIN, pin))
        val id = r.vault.newId()
        assertIs<VaultOutcome.Done<*>>(r.vault.addWithSeed(id, PHRASE_24, "", "W", pin))
        // a second wallet keeps the start from being a first run
        assertIs<VaultOutcome.Done<*>>(r.vault.addWithSeed(r.vault.newId(), PHRASE_12, "", "Other", pin))
        return r to id
    }

    private fun walletKey(id: String) = io.github.rexstarbsv.simplysats.core.vault.Vault.WALLET_ALIAS_PREFIX + id

    @Test
    fun aFolderWithASeedAndNoRecordSurvivesTheStartAndIsShownAsDamaged() {
        val (r, id) = rigWithWallet()
        r.files.map.remove("wallets/$id/wallet.json")           // a crash in the middle of an erase, or of an add
        assertTrue(r.files.map.keys.any { it.startsWith("wallets/$id/seed") })
        r.wallets.start()
        assertTrue(r.files.map.keys.any { it.startsWith("wallets/$id/seed") }, "the sealed seed is still there")
        assertTrue(r.keys.keys.containsKey(walletKey(id)), "and its key")
        assertEquals(listOf(id), r.wallets.damaged().map { it.id })
        assertEquals(StorageProblem.LOST, r.wallets.damaged().single().problem)
        assertEquals(2, r.vault.walletCount(), "it takes a place of the limit")
        // only the user, with the PIN, removes it
        assertFalse(r.vault.erase(id, "0000000000") is VaultOutcome.Done<*>)
        assertTrue(r.files.map.keys.any { it.startsWith("wallets/$id/seed") })
        assertIs<VaultOutcome.Done<Unit>>(r.vault.erase(id, pin))
        assertFalse(r.files.map.keys.any { it.startsWith("wallets/$id/") })
        assertFalse(r.keys.keys.containsKey(walletKey(id)))
    }

    @Test
    fun aStrandedTempCopyOfASeedCountsAsASeedToo() {
        val (r, id) = rigWithWallet()
        r.files.map.remove("wallets/$id/wallet.json")
        r.files.names("wallets/$id").filter { it.startsWith("seed") }.forEach { r.files.deleteFile("wallets/$id/$it") }
        r.files.map["wallets/$id/seed_state.json.tmp"] = ByteArray(8) { 1 }
        r.wallets.start()
        assertTrue(r.files.map.containsKey("wallets/$id/seed_state.json.tmp"))
        assertEquals(listOf(id), r.wallets.damaged().map { it.id })
    }

    @Test
    fun aWalletJsonThatCouldNotBeReadSurvivesTheStart() {
        val (r, id) = rigWithWallet()
        // the file is there, but a read fault says null and the absence cannot be proven
        val hiccup = object : MemoryFiles() {
            override fun read(path: String): ByteArray? = if (path == "wallets/$id/wallet.json") null else super.read(path)
            override fun provenAbsent(path: String): Boolean = if (path == "wallets/$id/wallet.json") false else super.provenAbsent(path)
        }
        hiccup.map.putAll(r.files.map)
        val r2 = VaultRig(files = hiccup).also { it.keys.keys.putAll(r.keys.keys); it.throttleStore.load()?.let { s -> r.throttleStore.save(s) } }
        r2.wallets.start()
        assertTrue(hiccup.map.keys.any { it.startsWith("wallets/$id/seed") }, "the seed is untouched")
        assertTrue(hiccup.map.containsKey("wallets/$id/wallet.json"), "so is the record")
        assertTrue(r2.keys.keys.containsKey(walletKey(id)))
        assertEquals(listOf(id), r2.wallets.damaged().map { it.id }, "shown as not readable for now, never swept")
    }

    @Test
    fun anEmptyLeftoverAndAHalfWrittenRecordGo() {
        val (r, _) = rigWithWallet()
        r.files.map["wallets/empty1/signer.json"] = ByteArray(2)
        r.files.map["wallets/half2/wallet.json.tmp"] = ByteArray(2)
        r.keys.keys["simplysats.wallet.half2"] = javax.crypto.spec.SecretKeySpec(ByteArray(32), "AES")
        assertEquals(2, r.vault.walletCount(), "neither takes a place")
        r.wallets.start()
        assertFalse(r.files.map.keys.any { it.startsWith("wallets/empty1/") || it.startsWith("wallets/half2/") })
        assertFalse(r.keys.keys.containsKey("simplysats.wallet.half2"))
        assertEquals(emptyList<UnreadableWallet>(), r.wallets.damaged())
    }

    @Test
    fun aCrashInTheMiddleOfAnAddLeavesAFolderTheUserErases() {
        val r = VaultRig()
        assertIs<VaultOutcome.Done<Unit>>(r.vault.setLock(LockKind.PIN, pin))
        assertIs<VaultOutcome.Done<*>>(r.vault.addWithSeed(r.vault.newId(), PHRASE_12, "", "Other", pin))
        val id = r.vault.newId()
        // the process dies after the seed is written and before the record: simulate with the state left behind
        assertIs<VaultOutcome.Done<*>>(r.vault.addWithSeed(id, PHRASE_24, "", "W", pin))
        r.files.map.remove("wallets/$id/wallet.json")
        val again = r.restart()
        assertTrue(again.wallets.start() is StartResult)
        assertEquals(listOf(id), again.wallets.damaged().map { it.id })
        assertTrue(again.files.map.keys.any { it.startsWith("wallets/$id/seed") })
    }
}
