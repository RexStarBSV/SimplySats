// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.CommitResult
import io.github.rexstarbsv.simplysats.core.data.UnlockResult
import io.github.rexstarbsv.simplysats.core.data.SecretOutcome
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.net.FileNetworkStore
import io.github.rexstarbsv.simplysats.core.net.NetworkSession
import io.github.rexstarbsv.simplysats.core.net.NetworkSettings
import io.github.rexstarbsv.simplysats.core.net.SavedNetwork
import io.github.rexstarbsv.simplysats.core.net.SavedServer
import io.github.rexstarbsv.simplysats.core.lock.MemoryThrottleStore
import io.github.rexstarbsv.simplysats.core.lock.Throttle
import io.github.rexstarbsv.simplysats.core.vault.DeviceSeal
import io.github.rexstarbsv.simplysats.core.vault.LegacyThrottle
import io.github.rexstarbsv.simplysats.core.vault.SealedThrottleStore
import io.github.rexstarbsv.simplysats.core.vault.Vault
import io.github.rexstarbsv.simplysats.core.vault.VaultKeys
import io.github.rexstarbsv.simplysats.core.vault.VaultSecrets
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.vault.Refusal
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Later fixes of the vault: a watched xpub is proven by its words before it is a paper wallet. */
class VaultWatchProofTest {
    private val pin = "4829150731"

    @Suppress("UNCHECKED_CAST")
    private fun <T> VaultOutcome<T>.done(): T {
        if (this !is VaultOutcome.Done<*>) kotlin.test.fail("expected Done, got $this")
        return value as T
    }

    private fun ready(): VaultRig = VaultRig().also { it.vault.setLock(LockKind.PIN, pin).done() }

    private fun VaultRig.watch(xpub: String): String {
        val id = vault.newId()
        vault.addWatch(id, xpub, "Watch").done()
        return id
    }

    /** The same public key with another chain code. */
    private fun doctored(node: Bip32) = Bip32(null, node.pubKey, ByteArray(32) { 7 }, node.depth, node.parentFingerprint, node.childNumber)

    @Test
    fun `a plain watched xpub needs its words to become level 2`() {
        val r = ready()
        val id = r.watch(Keygen.account(PHRASE_24).xpub())
        assertEquals(VaultOutcome.Refused(Refusal.BAD_WORDS), r.vault.lowerSignerToLevelTwo(id, 24, false, pin))
        assertEquals(VaultOutcome.Refused(Refusal.WORDS_DO_NOT_MATCH), r.vault.lowerSignerToLevelTwo(id, 12, false, pin, PHRASE_12, ""))
        assertEquals(VaultOutcome.Refused(Refusal.WORDS_DO_NOT_MATCH), r.vault.lowerSignerToLevelTwo(id, 24, false, pin, PHRASE_24, "x"))
        assertEquals(ColdLevel.THREE, r.vault.meta(id)!!.level)
        val done = r.vault.lowerSignerToLevelTwo(id, 12, true, pin, PHRASE_24, "").done()
        assertEquals(ColdLevel.TWO, done.level)
        assertEquals(24, done.wordCount)
        assertFalse(done.uses25thWord)
    }

    @Test
    fun `a doctored chain code is refused at promotion and by the words checks`() {
        val r = ready()
        val bad = doctored(Keygen.account(PHRASE_24)).xpub()
        val id = r.watch(bad)
        assertEquals(VaultOutcome.Refused(Refusal.WORDS_DO_NOT_MATCH), r.vault.lowerSignerToLevelTwo(id, 24, false, pin, PHRASE_24, ""))
        assertFalse(r.vault.wordsMatch(id, PHRASE_24, ""))
        assertEquals(ColdLevel.THREE, r.vault.meta(id)!!.level)
    }

    @Test
    fun `an xpub of another path is refused at promotion`() {
        val r = ready()
        val other = Bip32.fromSeed(Bip39.seed(PHRASE_24, "")).derivePath(listOf(44L + Bip32.HARDENED, 145L + Bip32.HARDENED, Bip32.HARDENED))
        val id = r.watch(other.xpub())
        assertEquals(VaultOutcome.Refused(Refusal.WORDS_DO_NOT_MATCH), r.vault.lowerSignerToLevelTwo(id, 24, false, pin, PHRASE_24, ""))
        assertFalse(r.vault.wordsMatch(id, PHRASE_24, ""))
        assertTrue(r.vault.meta(id)!!.watchOnly)
    }

    @Test
    fun `a doctored chain code cannot be raised to level 1`() {
        val r = ready()
        val id = r.vault.newId()
        r.vault.addLevelTwo(id, doctored(Keygen.account(PHRASE_24)).xpub(), 24, false, "Two").done()
        assertEquals(VaultOutcome.Refused(Refusal.WORDS_DO_NOT_MATCH), r.vault.raiseToLevelOne(id, PHRASE_24, "", pin))
    }

    @Test
    fun `a wallet is saved, selected and renamed only after the typed secret`() {
        val r = ready()
        val own = r.vault.addWithSeed(r.vault.newId(), PHRASE_24, "", "Savings", pin).done()
        r.wallets.start()
        r.wallets.select(own.id)
        val pending = r.wallets.addWatch(Keygen.account(PHRASE_12).xpub())!!
        assertEquals(CommitResult.WrongSecret, r.wallets.commit(pending.id, null))
        assertEquals(CommitResult.WrongSecret, r.wallets.commit(pending.id, "0000000000"))
        assertNull(r.vault.meta(pending.id))
        val saved = r.wallets.commit(pending.id, pin)
        assertTrue(saved is CommitResult.Saved)
        r.wallets.select(own.id)
        assertEquals(UnlockResult.Wrong, r.wallets.selectChecked(pending.id, "0000000000"))
        assertEquals(own.id, r.wallets.currentId())
        assertEquals(UnlockResult.Ok, r.wallets.selectChecked(pending.id, pin))
        assertEquals(pending.id, r.wallets.currentId())
        assertEquals(UnlockResult.Wrong, r.wallets.renameChecked(own.id, "Wallet 2", ""))
        assertEquals("Savings", r.wallets.wallets().first { it.id == own.id }.title)
        assertEquals(UnlockResult.Ok, r.wallets.renameChecked(own.id, "Wallet 2", pin))
        assertEquals("Wallet 2", r.wallets.wallets().first { it.id == own.id }.title)
    }

    @Test
    fun `the print secrets of a 25th word wallet hold no xprv`() {
        val r = ready()
        val plain = r.vault.addWithSeed(r.vault.newId(), PHRASE_12, "", "Plain", pin).done()
        val extra = r.vault.addWithSeed(r.vault.newId(), PHRASE_24, "extra word", "Extra", pin).done()
        val source = VaultSecrets(r.vault)
        val a = (source.open(plain.id, pin, "") as SecretOutcome.Opened).secrets
        assertEquals(Keygen.account(PHRASE_12).xprv(), String(a.xprv!!))
        val b = (source.open(extra.id, pin, "extra word") as SecretOutcome.Opened).secrets
        assertNull(b.xprv)
        assertEquals(24, b.wordList().size)
    }

    /** A key that is there but fails every use, until it is deleted. */
    private class StuckKeys(
        private val inner: VaultKeys,
        private val alias: String,
        private val fault: () -> Exception = { java.security.UnrecoverableKeyException("Failed to obtain information about key").apply { initCause(java.security.KeyStoreException("Invalid key blob")) } },
    ) : VaultKeys {
        var stuck = false
        private fun chk(a: String) {
            if (stuck && a == alias) throw fault()
        }
        override fun get(alias: String) = run { chk(alias); inner.get(alias) }
        override fun create(alias: String) = run { chk(alias); inner.create(alias) }
        override fun delete(alias: String) { inner.delete(alias); if (alias == this.alias) stuck = false }
        override fun has(alias: String) = run { chk(alias); inner.has(alias) }
        override fun createMac(alias: String) { chk(alias); inner.createMac(alias) }
        override fun mac(alias: String, data: ByteArray) = run { chk(alias); inner.mac(alias, data) }
    }

    private val legacy = object : LegacyThrottle { override fun read() = null; override fun remove() {} }
    private val minute = 60_000L
    private val hour = 60 * minute

    @Test
    fun `E1 a seal key that fails lets the right PIN in after one wait`() {
        val files = MemoryFiles()
        val keys = StuckKeys(SoftKeys(), DeviceSeal.THROTTLE_ALIAS)
        var now = NOW
        val seal = DeviceSeal(keys)
        fun vault(): Vault {
            val store = SealedThrottleStore(files, seal, legacy, { now }, { now }, { "b" })
            return Vault(files, keys, 34, Throttle(store, { now }, { now }, { "b" }), { now }, java.security.SecureRandom(), FAST_KDF)
        }
        val v1 = vault()
        v1.setLock(LockKind.PIN, pin, forKeys = true).done()
        v1.addWithSeed(v1.newId(), PHRASE_12, "", "A", pin).done()
        v1.verify(pin).done()
        assertTrue(files.map.containsKey("settings/throttle"))
        keys.stuck = true
        now += 6 * hour
        val v = vault()
        v.observeStart()
        assertTrue(v.verify(pin) is VaultOutcome.Throttled, "the first look is one wait")
        assertTrue(v.verify(pin) is VaultOutcome.Throttled, "and the same wait, not a new one")
        now += 5 * minute + 1_000
        v.verify(pin).done()
    }

    @Test
    fun `a seal key that fails for five starts is set aside and made again`() {
        val files = MemoryFiles()
        val keys = StuckKeys(SoftKeys(), DeviceSeal.THROTTLE_ALIAS)
        var now = NOW
        val seal = DeviceSeal(keys)
        fun store() = SealedThrottleStore(files, seal, legacy, { now }, { now }, { "b" })
        store().save(io.github.rexstarbsv.simplysats.core.lock.ThrottleState(3, 1_000, now, now, "b"))
        keys.stuck = true
        repeat(4) { now += 7 * hour; assertTrue(store().load() != null); assertTrue(keys.stuck, "still waiting") }
        now += 7 * hour
        val last = store()
        assertTrue(last.load() != null, "this start still waits once")
        assertFalse(keys.stuck, "the key was replaced")
        now += 6 * minute
        last.clear()
        assertNull(store().load())
    }

    @Test
    fun `a lost lock erase deletes the seal key and the app works again after it`() {
        val first = VaultRig().also { it.vault.setLock(LockKind.PIN, pin, forKeys = true).done() }
        first.vault.addWithSeed(first.vault.newId(), PHRASE_24, "", "A", pin).done()
        first.keys.createMac(DeviceSeal.ALIAS)
        first.files.map.remove("lock.json")
        first.vault.observeStart()
        val rig = first.restart()
        rig.vault.observeStart()
        rig.vault.eraseUnreadable(null).done()
        assertFalse(DeviceSeal.ALIAS in rig.keys.keys)
    }

    @Test
    fun `a right PIN with a stuck seal key does not free the next guess after a restart`() {
        val files = MemoryFiles()
        val keys = StuckKeys(SoftKeys(), DeviceSeal.THROTTLE_ALIAS)
        var now = NOW
        val seal = DeviceSeal(keys)
        fun vault(): Vault {
            val store = SealedThrottleStore(files, seal, legacy, { now }, { now }, { "b" })
            return Vault(files, keys, 34, Throttle(store, { now }, { now }, { "b" }), { now }, java.security.SecureRandom(), FAST_KDF)
        }
        val v1 = vault()
        v1.setLock(LockKind.PIN, pin, forKeys = true).done()
        v1.verify(pin).done()
        keys.stuck = true
        now += 6 * hour
        val v = vault()
        assertTrue(v.verify(pin) is VaultOutcome.Throttled)
        now += 5 * minute + 1_000
        v.verify(pin).done()
        assertTrue(files.map.containsKey("settings/throttle"), "the record is kept while the key does not answer")
        repeat(6) {
            now += 7 * hour
            val again = vault()
            val stillStuck = keys.stuck
            assertTrue(!stillStuck || again.verify("0000000000") is VaultOutcome.Throttled, "a restart gives no free guess")
            now += 5 * minute + 1_000
            again.verify(pin).done()
        }
        assertFalse(keys.stuck, "after five starts over six hours the key was replaced")
        now += hour
        vault().verify(pin).done()
    }

    @Test
    fun `a replaced seal key keeps Go online refused until the server choices are saved again`() {
        val files = MemoryFiles()
        val keys = SoftKeys()
        val seal = DeviceSeal(keys)
        FileNetworkStore(files, seal).save(SavedNetwork(onlyMine = true, servers = listOf(SavedServer("my.example.org:50002", ""))))
        run { keys.delete(DeviceSeal.ALIAS); keys.createMac(DeviceSeal.ALIAS) }
        val settings = NetworkSettings(store = FileNetworkStore(files, seal))
        assertTrue(settings.choicesReset)
        assertFalse(NetworkSession(settings).goOnline(), "the built-in servers are not used by default")
        settings.addUserServer("my.example.org:50002")
        assertFalse(settings.choicesReset)
    }

    @Test
    fun `wallets whose keys stay busy are offered for erase after five starts`() {
        val files = MemoryFiles()
        val soft = SoftKeys()
        var now = NOW
        fun vault(keys: VaultKeys) = Vault(files, keys, 34, Throttle(MemoryThrottleStore(), { now }), { now }, java.security.SecureRandom(), FAST_KDF)
        val first = vault(soft)
        first.setLock(LockKind.PIN, pin, forKeys = true).done()
        val id = first.addWithSeed(first.newId(), PHRASE_12, "", "A", pin).done().id
        val busy = StuckKeys(soft, Vault.WALLET_ALIAS_PREFIX + id, { IllegalStateException("busy") })
        busy.stuck = true
        repeat(5) {
            now += 7 * hour
            val v = vault(busy)
            v.observeStart()
        }
        val v = vault(busy)
        assertEquals(io.github.rexstarbsv.simplysats.core.vault.Unreadable.WALLETS_DAMAGED, v.unreadable())
        v.eraseUnreadable(pin).done()
        assertTrue(v.list().damaged.isEmpty())
    }

    @Test
    fun `a user on the default choices can keep them after a reset and the record is whole again`() {
        val files = MemoryFiles()
        val keys = SoftKeys()
        val seal = DeviceSeal(keys)
        FileNetworkStore(files, seal).save(SavedNetwork())
        run { keys.delete(DeviceSeal.ALIAS); keys.createMac(DeviceSeal.ALIAS) }
        val settings = NetworkSettings(store = FileNetworkStore(files, seal))
        val net = NetworkSession(settings)
        assertTrue(net.choicesReset)
        assertFalse(net.goOnline())
        assertTrue(net.keepChoices())
        assertFalse(net.choicesReset)
        assertFalse(NetworkSettings(store = FileNetworkStore(files, seal)).choicesReset, "still kept after a restart")
    }

    @Test
    fun `a held payment survives the throttle key being set aside`() {
        val files = MemoryFiles()
        val keys = StuckKeys(SoftKeys(), DeviceSeal.THROTTLE_ALIAS)
        var now = NOW
        val seal = DeviceSeal(keys)
        val ledgers = io.github.rexstarbsv.simplysats.core.ledger.LedgerStore(files, seal)
        val held = io.github.rexstarbsv.simplysats.core.ledger.PendingSpend(
            "h1", "ab".repeat(32), listOf("cd".repeat(32) to 0), null, 0, -5_000, now, true, true,
        )
        ledgers.save("w1", io.github.rexstarbsv.simplysats.core.ledger.LedgerState.fresh().copy(pending = listOf(held)))
        fun store() = SealedThrottleStore(files, seal, legacy, { now }, { now }, { "b" })
        store().save(io.github.rexstarbsv.simplysats.core.lock.ThrottleState(3, 1_000, now, now, "b"))
        keys.stuck = true
        repeat(5) { now += 7 * hour; store().load() }
        assertFalse(keys.stuck, "the throttle key was replaced")
        val loaded = ledgers.load("w1") as io.github.rexstarbsv.simplysats.core.ledger.LedgerStore.Loaded.Ok
        assertEquals(listOf("h1"), loaded.state.pending.map { it.id })
        assertTrue(loaded.state.pending.single().mayHaveGoneOut)
    }

    @Test
    fun `a throttle record sealed under the shared key before the split carries its count over`() {
        val files = MemoryFiles()
        val keys = SoftKeys()
        val now = NOW
        val seal = DeviceSeal(keys)
        val boot = "b".toByteArray()
        val payload = java.nio.ByteBuffer.allocate(29 + boot.size).putInt(4).putLong(1_000).putLong(now).putLong(now)
            .put(boot.size.toByte()).put(boot).array()
        files.write(SealedThrottleStore.PATH, seal.seal(DeviceSeal.THROTTLE_SHARED, payload))
        val first = SealedThrottleStore(files, seal, legacy, { now }, { now }, { "b" }).load()
        assertEquals(4, first!!.fails)
        assertTrue(DeviceSeal.THROTTLE_ALIAS in keys.keys, "moved under its own key")
        assertEquals(4, SealedThrottleStore(files, seal, legacy, { now }, { now }, { "b" }).load()!!.fails)
    }

    @Test
    fun `the shared seal key is never set aside by the seal`() {
        assertFailsWith<IllegalArgumentException> { DeviceSeal(SoftKeys()).replaceKey(DeviceSeal.ALIAS) }
    }
}
