// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.Bip39WordList
import io.github.rexstarbsv.simplysats.core.data.FakeBackend
import io.github.rexstarbsv.simplysats.core.data.LedgerStatus
import io.github.rexstarbsv.simplysats.core.data.LedgerView
import io.github.rexstarbsv.simplysats.core.data.LevelChange
import io.github.rexstarbsv.simplysats.core.data.LevelChangeResult
import io.github.rexstarbsv.simplysats.core.data.SampleWordList
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.data.UnlockResult
import io.github.rexstarbsv.simplysats.core.data.WalletNetwork
import io.github.rexstarbsv.simplysats.core.ledger.Notice
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.lock.MemoryThrottleStore
import io.github.rexstarbsv.simplysats.core.lock.Throttle
import io.github.rexstarbsv.simplysats.core.model.Balance
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.model.RouteState
import io.github.rexstarbsv.simplysats.core.model.WalletInfo
import io.github.rexstarbsv.simplysats.core.signer.BitcoinMessage
import io.github.rexstarbsv.simplysats.core.signer.KeyCheckProof
import io.github.rexstarbsv.simplysats.core.signer.Level3
import io.github.rexstarbsv.simplysats.core.signer.SignerEnrolment
import io.github.rexstarbsv.simplysats.core.signer.SignerWire
import io.github.rexstarbsv.simplysats.core.data.InkanSealProvider
import io.github.rexstarbsv.simplysats.core.vault.Vault
import io.github.rexstarbsv.simplysats.core.vault.VaultKeys
import io.github.rexstarbsv.simplysats.core.vault.Refusal
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import io.github.rexstarbsv.simplysats.core.vault.VaultWallets
import io.github.rexstarbsv.simplysats.core.vm.FreshMove
import io.github.rexstarbsv.simplysats.core.vm.MoveBannerState
import io.github.rexstarbsv.simplysats.core.vm.MoveBannerViewModel
import io.github.rexstarbsv.simplysats.core.vm.moveBannerState
import java.io.IOException
import java.math.BigInteger
import java.security.SecureRandom
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The second fix round of "Change cold level": the move banner, the stray signer file, the key check format, cancelling a move. */
class ChangeLevelFix2Test {
    @AfterTest
    fun switchOff() { Level3.enabled = false }

    private val pin = "4829150731"
    private val words24 = PHRASE_24
    private val words12 = PHRASE_12

    @Suppress("UNCHECKED_CAST")
    private fun <T> VaultOutcome<T>.done(): T {
        if (this !is VaultOutcome.Done<*>) kotlin.test.fail("expected Done, got $this")
        return value as T
    }

    private fun VaultRig.ready(): VaultRig {
        assertIs<VaultOutcome.Done<Unit>>(vault.setLock(LockKind.PIN, pin))
        return this
    }

    private fun VaultRig.one(words: String = words24) = vault.addWithSeed(vault.newId(), words, "", "One", pin).done()
    private fun VaultRig.two(words: String = words24) =
        vault.addLevelTwo(vault.newId(), Keygen.account(words, "").xpub(), words.split(" ").size, false, "Two").done()

    private fun seedAlias(id: String) = Vault.WALLET_ALIAS_PREFIX + id + Vault.SEED_ALIAS_SUFFIX
    private fun walletAlias(id: String) = Vault.WALLET_ALIAS_PREFIX + id
    private fun seedPath(id: String) = "wallets/$id/seed_state.json"

    private fun enrolment() = SignerEnrolment("02" + "11".repeat(32), "std-aabbccdd", "03" + "22".repeat(32), "Signer", "Phone")

    private fun keyCheckFor(challenge: String, node: Bip32): Map<String, Any?> {
        val key = Keygen.signingKey(node, 0, 0)
        val der = Secp256k1.signDer(key.privKey!!, BitcoinMessage.hash(challenge))
        val rl = der[3].toInt()
        val sl = der[5 + rl].toInt()
        fun b32(v: BigInteger) = v.toByteArray().let { b -> ByteArray(32).also { b.takeLast(32).toByteArray().copyInto(it, 32 - minOf(32, b.size)) } }
        val rs = b32(BigInteger(1, der.copyOfRange(4, 4 + rl))) + b32(BigInteger(1, der.copyOfRange(6 + rl, 6 + rl + sl)))
        val compact = (0..1).map { byteArrayOf((31 + it).toByte()) + rs }.first { BitcoinMessage.verifyCompact(it, challenge, key.pubKey) }
        return linkedMapOf(
            "challenge_sha256" to SignerWire.challengeSha256(challenge),
            "pubkey" to Hex.encode(key.pubKey), "signature" to Base64Std.encode(compact),
        )
    }

    private fun proofOver(words: String, challenge: String) = KeyCheckProof(challenge, keyCheckFor(challenge, Keygen.account(words, "")))

    // ── R2: finishing a move needs more than a balance of 0 ───────────────────────────────────────

    private class BalanceNet(var proven: Long = 0) : WalletNetwork {
        override fun balance(id: String) = Balance(proven, 0)
        override fun route() = RouteState.TOR
        override fun retryRoute() {}
    }

    private class FakeLedger(var status: LedgerStatus = LedgerStatus(Notice.NONE, 0, false)) : LedgerView {
        override fun status(walletId: String) = status
        override fun refresh(walletId: String) {}
        override fun restore(walletId: String) {}
    }

    private class Env(val rig: VaultRig) {
        val net = BalanceNet()
        val ledger = FakeLedger()
        val wallets = VaultWallets(rig.vault, rig.seals, net, rig.sdk)
        private val fixtures = FakeBackend(rig.seals, SampleWordList(), { rig.now }, 0, null) { wallets.wallets() }
        val services = Services(
            wallets, wallets, wallets, wallets.addressBook(fixtures), fixtures, fixtures,
            rig.lock, Bip39WordList(), rig.seals,
        ) { rig.now }.also { Level3.enabled = true }.withLedger(ledger)
        fun use(id: String) { rig.vault.setCurrentId(id); wallets.start() }
        fun info(id: String): WalletInfo = wallets.wallets().first { it.id == id }
    }

    private fun movePendingEnv(): Pair<Env, String> {
        val e = Env(VaultRig().ready())
        val old = e.rig.one()
        e.use(old.id)
        val node = Keygen.account(PHRASE_12_B)
        val fresh = assertNotNull(e.wallets.addSigner(node.xpub(), enrolment(), "Fresh"))
        e.wallets.commit(fresh.id, pin)
        val move = FreshMove(); move.begin(old.id)
        assertNotNull(move.offer(e.services))
        return e to old.id
    }

    @Test
    fun `a reserved, a may-have-gone-out and an unproven send each keep finishing hidden, and a proven move shows it`() {
        val (e, id) = movePendingEnv()
        val banner = MoveBannerViewModel(e.services)
        for ((label, status) in listOf(
            "reserved or sent, not seen" to LedgerStatus(Notice.NONE, 0, false, sentNotSeen = 1),
            "may have gone out" to LedgerStatus(Notice.NONE, 0, false, mayHaveGoneOut = 1),
            "an unproven row" to LedgerStatus(Notice.NONE, 0, false, unprovenRows = 1),
        )) {
            e.ledger.status = status
            assertEquals(MoveBannerState.WAITING, banner.state(e.info(id)), label)
            assertEquals(UnlockResult.Wrong, banner.finish(e.info(id), pin), label)
            assertTrue(e.rig.seedPathOf(id) in e.rig.files.map, "$label: the seed stays")
        }
        e.ledger.status = LedgerStatus(Notice.NONE, 0, false)
        assertEquals(MoveBannerState.CAN_FINISH, banner.state(e.info(id)))
        assertEquals(UnlockResult.Ok, banner.finish(e.info(id), pin))
    }

    private fun VaultRig.seedPathOf(id: String) = seedPath(id)

    @Test
    fun `with no ledger answer at all the banner only waits`() {
        val (e, id) = movePendingEnv()
        val w = e.info(id)
        assertEquals(MoveBannerState.WAITING, moveBannerState(w, Balance(0, 0), null))
        assertEquals(MoveBannerState.CAN_FINISH, moveBannerState(w, Balance(0, 0), LedgerStatus(Notice.NONE, 0, false)))
    }

    @Test
    fun `figures that are not complete never let the move finish`() {
        val (e, id) = movePendingEnv()
        val w = e.info(id)
        for ((what, status) in listOf(
            "no complete pass yet" to LedgerStatus(Notice.NONE, null, false),
            "a pass running" to LedgerStatus(Notice.NONE, 0, true),
            "rebuilt after damage" to LedgerStatus(Notice.NONE, 0, false, rebuilt = true),
            "restore pending" to LedgerStatus(Notice.NONE, 0, false, restorePending = true),
        )) assertEquals(MoveBannerState.WAITING, moveBannerState(w, Balance(0, 0), status), what)
    }

    @Test
    fun `held coins or places a pass set aside never let the move finish`() {
        val (e, id) = movePendingEnv()
        val w = e.info(id)
        for ((what, status) in listOf(
            "a held coin" to LedgerStatus(Notice.NONE, 0, false, heldCoins = 1, heldSats = 5),
            "an address too long to read" to LedgerStatus(Notice.PARTIAL, 0, false, setAsideHistory = 1),
            "a crowded pass" to LedgerStatus(Notice.PARTIAL, 0, false, setAsideCrowded = 1),
            "a long transaction" to LedgerStatus(Notice.PARTIAL, 0, false, setAsideLong = 1),
            "an address not read this time" to LedgerStatus(Notice.PARTIAL, 0, false, setAsideBudget = 1),
            "unread coins" to LedgerStatus(Notice.NONE, 0, false, coinsUnread = 3),
            "a partial notice alone" to LedgerStatus(Notice.PARTIAL, 0, false),
        )) assertEquals(MoveBannerState.WAITING, moveBannerState(w, Balance(0, 0), status), what)
    }

    // ── R3: a stray signer file under a level 1 wallet that has its seed ─────────────────────────

    @Test
    fun `start removes a stray signer file under a level 1 wallet that still has its seed`() {
        val r = VaultRig().ready()
        val m = r.one()
        r.files.map["wallets/${m.id}/signer.json"] = "{}".toByteArray()
        val again = r.restart()
        again.wallets.start()
        assertFalse("wallets/${m.id}/signer.json" in again.files.map)
        assertEquals(ColdLevel.ONE, again.vault.meta(m.id)!!.level)
        assertEquals(words24.split(" "), again.vault.reveal(m.id, pin).done())
    }

    // ── N-R1: a deletion that cannot be verified is not "wrong PIN" ───────────────────────────────

    @Test
    fun `a stuck deletion at the end of a move says so and is not a wrong secret`() {
        val files = object : MemoryFiles() { override fun deleteFile(path: String) {} }
        val e = Env(VaultRig(files = files).ready())
        val old = e.rig.one(); e.use(old.id)
        assertTrue(e.wallets.markMovePending(old.id))
        assertEquals(UnlockResult.NotVerified, e.wallets.finishMove(old.id, pin))
        assertEquals(UnlockResult.Wrong, e.wallets.finishMove(old.id, "0000000000"))
    }

    // ── N-R2: the key check proof must be over a pairing challenge ───────────────────────────────

    @Test
    fun `a proof over any other text, or another purpose, is refused and the seed stays`() {
        val r = VaultRig().ready()
        val m = r.one()
        val ok = SignerWire.challengeText("Wallet", "ab".repeat(16), 1_000_000L, 1_000_900L)
        val other = ok.replace("Purpose: Signer key check", "Purpose: Sign in")
        for (text in listOf("I own this address, 2025", other, ok + "\nextra", ok.replace("mainnet", "testnet"), ok.replace("ab".repeat(16), "ab"))) {
            assertEquals(
                LevelChangeResult.NotProven,
                r.wallets.changeLevel(m.id, LevelChange.ToSigner(m.xpub, enrolment(), proofOver(words24, text)), pin),
                text,
            )
            assertTrue(seedPath(m.id) in r.files.map)
        }
        assertIs<LevelChangeResult.Done>(r.wallets.changeLevel(m.id, LevelChange.ToSigner(m.xpub, enrolment(), proofOver(words24, ok)), pin))
    }

    // ── N-R3: cancelling a move ──────────────────────────────────────────────────────────────────

    @Test
    fun `the user can cancel a pending move behind the typed PIN and the wallet is as it was`() {
        val (e, id) = movePendingEnv()
        val banner = MoveBannerViewModel(e.services)
        e.net.proven = 5_000
        assertEquals(MoveBannerState.WAITING, banner.state(e.info(id)))
        assertEquals(UnlockResult.Wrong, banner.cancel(e.info(id), "0000000000"))
        assertTrue(e.info(id).movePending, "a wrong PIN changes nothing")
        assertEquals(UnlockResult.Ok, banner.cancel(e.info(id), pin))
        assertFalse(e.info(id).movePending)
        assertEquals(MoveBannerState.NONE, banner.state(e.info(id)))
        val meta = e.rig.vault.meta(id)!!
        assertEquals(ColdLevel.ONE, meta.level)
        assertFalse(meta.watchOnly)
        assertEquals(words24.split(" "), e.rig.vault.reveal(id, pin).done())
        val again = e.rig.restart()
        again.wallets.start()
        assertFalse(again.wallets.wallets().first { it.id == id }.movePending)
        assertEquals(UnlockResult.Wrong, banner.cancel(e.info(id), pin), "nothing left to cancel")
    }

    // ── N-R4: the repair after a failed change runs inside the vault's lock ──────────────────────

    @Test
    fun `the reconcile waits for a change that holds the vault's lock`() {
        val r = VaultRig().ready()
        r.one()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        var hold = true
        r.keys.macHook = {
            if (hold) { hold = false; entered.countDown(); release.await(10, TimeUnit.SECONDS) }
        }
        val holder = Thread { r.vault.verify(pin) }
        holder.start()
        assertTrue(entered.await(10, TimeUnit.SECONDS))
        var done = false
        val repair = Thread { r.vault.reconcileLevels(); done = true }
        repair.start()
        Thread.sleep(300)
        assertFalse(done, "the reconcile is still waiting for the lock")
        release.countDown()
        holder.join(10_000)
        repair.join(10_000)
        assertTrue(done)
    }
}
