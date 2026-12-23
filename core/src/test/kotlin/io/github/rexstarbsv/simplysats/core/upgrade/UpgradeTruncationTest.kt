// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.upgrade

import io.github.rexstarbsv.simplysats.core.BlockHeader
import io.github.rexstarbsv.simplysats.core.Chain
import io.github.rexstarbsv.simplysats.core.NOW
import io.github.rexstarbsv.simplysats.core.backup.Age
import io.github.rexstarbsv.simplysats.core.backup.AgeException
import io.github.rexstarbsv.simplysats.core.backup.BackupFormat
import io.github.rexstarbsv.simplysats.core.backup.BackupPassword
import io.github.rexstarbsv.simplysats.core.backup.BackupPayload
import io.github.rexstarbsv.simplysats.core.fuzz.FuzzKit
import io.github.rexstarbsv.simplysats.core.ledger.HeaderService
import io.github.rexstarbsv.simplysats.core.ledger.HeaderStart
import io.github.rexstarbsv.simplysats.core.ledger.LedgerStore
import io.github.rexstarbsv.simplysats.core.lock.ThrottlePolicy
import io.github.rexstarbsv.simplysats.core.net.FileNetworkStore
import io.github.rexstarbsv.simplysats.core.net.SavedNetwork
import io.github.rexstarbsv.simplysats.core.vault.DamageReason
import io.github.rexstarbsv.simplysats.core.vault.LockHealth
import io.github.rexstarbsv.simplysats.core.vault.Refusal
import io.github.rexstarbsv.simplysats.core.vault.SealedThrottleStore
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import java.security.SecureRandom
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A file cut at any byte (a crash or a full disk in the middle of a save, or a copy that stopped) is never opened as an empty
 * or a smaller wallet: each format gives its own typed refusal or reads as exactly the original. Every length from 0 up to one
 * byte short of the file is tried, in order, so a failure replays by its length. The bound on one input is the fuzz kit's.
 */
class UpgradeTruncationTest {
    private val pin = Rc1Fixture.PIN

    private inline fun everyCut(name: String, bytes: ByteArray, lengths: Iterable<Int> = 0 until bytes.size, check: (ByteArray) -> Unit) {
        var done = 0
        for (n in lengths) {
            val cut = bytes.copyOf(n)
            val t0 = System.nanoTime()
            try {
                check(cut)
            } catch (e: Throwable) {
                throw FuzzKit.Failure("truncate-$name", 0, n, cut, "cut at $n of ${bytes.size} bytes: ${e.javaClass.simpleName} ${e.message?.take(200)}", e)
            }
            var ms = (System.nanoTime() - t0) / 1_000_000
            if (ms > FuzzKit.inputMs) {
                // a hang is the same on a second try; a stall of the machine is not: only a cut that is slow twice fails
                val again = System.nanoTime()
                check(cut)
                ms = (System.nanoTime() - again) / 1_000_000
            }
            if (ms > FuzzKit.inputMs) throw FuzzKit.Failure("truncate-$name", 0, n, cut, "no answer within ${FuzzKit.inputMs} ms (took $ms)", null)
            done++
        }
        assertTrue(done > 0)
    }

    @Test
    fun `lock json cut at any byte is refused as damaged, never a wrong PIN and never an open`() {
        val d = Rc1Fixture.Device().also { it.now = NOW + 60_000 }
        val whole = d.bytes("lock.json")
        everyCut("lock", whole) { cut ->
            d.files.map["lock.json"] = cut
            assertEquals(LockHealth.CANNOT_OPEN, d.vault.lockHealth())
            assertEquals(Refusal.DAMAGED, (d.vault.verify(pin) as VaultOutcome.Refused).reason)
            assertContentEquals(cut, d.bytes("lock.json"), "nothing is written over it")
        }
        d.files.map["lock.json"] = whole
        assertIs<VaultOutcome.Done<Unit>>(d.vault.verify(pin))
    }

    @Test
    fun `wallet json cut at any byte is a damaged wallet, listed, never absent and never a smaller wallet`() {
        val d = Rc1Fixture.Device()
        val id = d.walletId("Paper")
        val path = "wallets/$id/wallet.json"
        val whole = d.bytes(path)
        everyCut("wallet", whole) { cut ->
            d.files.map[path] = cut
            val l = d.vault.list()
            assertEquals(listOf(id), l.damaged.map { it.id })
            assertEquals(DamageReason.UNREADABLE, l.damaged.single().reason)
            assertEquals(2, l.wallets.size)
            assertContentEquals(cut, d.bytes(path))
        }
        d.files.map[path] = whole
        assertTrue(d.vault.list().damaged.isEmpty())
    }

    @Test
    fun `seed state cut at any byte refuses the words and keeps the file`() {
        val d = Rc1Fixture.Device().also { it.now = NOW + 60_000 }
        val a = d.walletId("Everyday")
        val path = "wallets/$a/seed_state.json"
        val whole = d.bytes(path)
        everyCut("seed", whole) { cut ->
            d.files.map[path] = cut
            val r = d.vault.reveal(a, pin)
            assertIs<VaultOutcome.Refused>(r)
            assertEquals(Refusal.SEED_UNREADABLE, r.reason)
            assertContentEquals(cut, d.bytes(path))
        }
        d.files.map[path] = whole
        assertIs<VaultOutcome.Done<*>>(d.vault.reveal(a, pin))
    }

    @Test
    fun `fiat record cut at any byte reads as no rate and the original reads as the rate`() {
        val d = Rc1Fixture.Device().also { it.now = NOW + 60_000 }
        val whole = d.bytes("settings/fiat")
        everyCut("fiat", whole) { cut ->
            d.files.map["settings/fiat"] = cut
            assertEquals(VaultOutcome.Done(null), d.vault.readFiat(pin))
        }
        d.files.map["settings/fiat"] = whole
        assertTrue((d.vault.readFiat(pin) as VaultOutcome.Done).value != null)
    }

    @Test
    fun `network record cut at any byte reads as the defaults, shown as reset, and the original reads whole`() {
        val d = Rc1Fixture.Device()
        val whole = d.bytes("settings/network")
        everyCut("network", whole, lengths = (0 until whole.size).filter { it < 400 || it > whole.size - 400 || it % 7 == 0 }) { cut ->
            d.files.map["settings/network"] = cut
            val store = FileNetworkStore(d.files, d.seal)
            assertEquals(SavedNetwork(), store.load())
            assertTrue(store.needsReview)
            assertTrue(store.readable)
            assertContentEquals(cut, d.bytes("settings/network"))
        }
        d.files.map["settings/network"] = whole
        assertEquals(Rc1Fixture.network, FileNetworkStore(d.files, d.seal).load())
    }

    @Test
    fun `throttle record cut at any byte reads as the longest wait and never as fewer failures`() {
        val d = Rc1Fixture.Device()
        val whole = d.bytes("settings/throttle")
        everyCut("throttle", whole) { cut ->
            d.files.map["settings/throttle"] = cut
            val s = SealedThrottleStore(d.files, d.seal, Rc1Fixture.noLegacy, { NOW }, { NOW }, { Rc1Fixture.BOOT }).load()!!
            assertEquals(ThrottlePolicy.MAX_DELAY_MS, s.delayMs)
            assertTrue(s.fails >= Rc1Fixture.THROTTLE_FAILS)
        }
        d.files.map["settings/throttle"] = whole
        assertEquals(Rc1Fixture.THROTTLE_FAILS, SealedThrottleStore(d.files, d.seal, Rc1Fixture.noLegacy, { NOW }, { NOW }, { Rc1Fixture.BOOT }).load()!!.fails)
    }

    @Test
    fun `scan state cut at any byte is damaged and rebuilt, never read as a smaller state`() {
        val d = Rc1Fixture.Device()
        val a = d.walletId("Everyday")
        val path = "scan/$a/state"
        val whole = d.bytes(path)
        everyCut("scan", whole) { cut ->
            d.files.map[path] = cut
            assertEquals(LedgerStore.Loaded.Damaged, d.ledger.load(a))
            assertContentEquals(cut, d.bytes(path))
        }
        d.files.map[path] = whole
        assertIs<LedgerStore.Loaded.Ok>(d.ledger.load(a))
    }

    private fun ageOutcome(file: ByteArray, plain: ByteArray) {
        try {
            assertContentEquals(plain, Age.decrypt(file, BackupPassword.bytes(Rc1Fixture.FILE_PASSWORD)))
            throw AssertionError("a cut file opened")
        } catch (e: AgeException) {
            // the typed refusal
        }
    }

    @Test
    fun `a small backup file cut at any byte is refused with a typed age error`() {
        val plain = Age.decrypt(Rc1Fixture.backupFile().readBytes(), BackupPassword.bytes(Rc1Fixture.FILE_PASSWORD))
        val payload = BackupFormat.decode(plain)
        val small = BackupFormat.encode(BackupPayload(payload.created, payload.wallets))
        val rnd = SecureRandom()
        val whole = Age.encryptFixed(small, BackupPassword.bytes(Rc1Fixture.FILE_PASSWORD), 10, Age.Fixed(ByteArray(16).also { rnd.nextBytes(it) }, ByteArray(16).also { rnd.nextBytes(it) }, ByteArray(16).also { rnd.nextBytes(it) }))
        everyCut("backup-small", whole) { cut -> ageOutcome(cut, small) }
        assertContentEquals(small, Age.decrypt(whole, BackupPassword.bytes(Rc1Fixture.FILE_PASSWORD)))
    }

    @Test
    fun `the rc1 backup file with its paper pages cut at the header, the end and every 3001st byte is refused`() {
        val whole = Rc1Fixture.backupFile().readBytes()
        val plain = Age.decrypt(whole, BackupPassword.bytes(Rc1Fixture.FILE_PASSWORD))
        val lengths = (0 until whole.size).filter { it < 120 || it > whole.size - 120 || it % 3001 == 0 }
        everyCut("backup-rc1", whole, lengths) { cut -> ageOutcome(cut, plain) }
    }

    @Test
    fun `header file cut anywhere restores a prefix of the chain or nothing and never fails`() {
        val d = Rc1Fixture.Device()
        val whole = d.bytes("headers/regtest")
        val tip = (d.map("headers")["tip_height"] as Long).toInt()
        val base = Chain.REGTEST.startStore().tipHeight
        assertEquals(whole.size / 80, tip - base)
        everyCut("headers", whole) { cut ->
            d.files.map["headers/regtest"] = cut
            val ready = assertIs<HeaderStart.Ready>(HeaderService(Chain.REGTEST, d.files, { emptyList() }, ladder = { null }).start())
            val want = if (cut.size % 80 == 0) cut.size / 80 else 0
            assertEquals(base + want, ready.store.tipHeight)
        }
    }
}
