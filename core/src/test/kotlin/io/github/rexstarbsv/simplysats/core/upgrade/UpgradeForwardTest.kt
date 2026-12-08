// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.upgrade

import io.github.rexstarbsv.simplysats.core.Base64Std
import io.github.rexstarbsv.simplysats.core.NOW
import io.github.rexstarbsv.simplysats.core.SealedFile
import io.github.rexstarbsv.simplysats.core.backup.Age
import io.github.rexstarbsv.simplysats.core.backup.BackupFormat
import io.github.rexstarbsv.simplysats.core.backup.BackupPassword
import io.github.rexstarbsv.simplysats.core.backup.FormatError
import io.github.rexstarbsv.simplysats.core.backup.FormatException
import io.github.rexstarbsv.simplysats.core.ledger.LedgerStore
import io.github.rexstarbsv.simplysats.core.lock.ThrottlePolicy
import io.github.rexstarbsv.simplysats.core.net.FileNetworkStore
import io.github.rexstarbsv.simplysats.core.net.SavedNetwork
import io.github.rexstarbsv.simplysats.core.vault.DamageReason
import io.github.rexstarbsv.simplysats.core.vault.DeviceSeal
import io.github.rexstarbsv.simplysats.core.vault.LockHealth
import io.github.rexstarbsv.simplysats.core.vault.Refusal
import io.github.rexstarbsv.simplysats.core.vault.SealedThrottleStore
import io.github.rexstarbsv.simplysats.core.vault.Unreadable
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A file written by a newer build is refused with its own answer and is left as it is: this build never writes over it. */
class UpgradeForwardTest {
    private val pin = Rc1Fixture.PIN

    @Test
    fun `a lock from a newer build is refused as newer and left alone`() {
        val d = Rc1Fixture.Device().also { it.now = NOW + 60_000 }
        val newer = String(d.bytes("lock.json"), Charsets.UTF_8).replaceFirst("\"v\":2", "\"v\":3").toByteArray()
        d.files.map["lock.json"] = newer
        assertEquals(LockHealth.NEWER_FORMAT, d.vault.lockHealth())
        assertEquals(Refusal.NEWER_FORMAT, (d.vault.verify(pin) as VaultOutcome.Refused).reason)
        assertEquals(Refusal.NEWER_FORMAT, (d.vault.changeLock(pin, LockKind.PIN, "1357924680") as VaultOutcome.Refused).reason)
        assertEquals(Refusal.NEWER_FORMAT, (d.vault.readFiat(pin) as VaultOutcome.Refused).reason)
        assertEquals(Unreadable.NONE, d.vault.unreadable(), "no erase is offered for a newer file")
        assertEquals(Refusal.NOT_DAMAGED, (d.vault.eraseUnreadable(null) as VaultOutcome.Refused).reason)
        assertIs<VaultOutcome.Refused>(d.vault.setLock(LockKind.PIN, "1357924680", forKeys = true))
        assertContentEquals(newer, d.bytes("lock.json"))
        assertEquals(Rc1Fixture.THROTTLE_FAILS, d.throttle.fails(), "a refusal is not a try")
    }

    @Test
    fun `lock version zero, a string and a missing version are unreadable and never newer`() {
        for (bad in listOf("\"v\":0", "\"v\":\"2\"", "\"v\":-1")) {
            val d = Rc1Fixture.Device()
            d.files.map["lock.json"] = String(d.bytes("lock.json"), Charsets.UTF_8).replaceFirst("\"v\":2", bad).toByteArray()
            assertEquals(LockHealth.CANNOT_OPEN, d.vault.lockHealth(), bad)
        }
        val d = Rc1Fixture.Device()
        d.files.map["lock.json"] = String(d.bytes("lock.json"), Charsets.UTF_8).replaceFirst("\"v\":2,", "").toByteArray()
        assertEquals(LockHealth.CANNOT_OPEN, d.vault.lockHealth())
    }

    @Test
    fun `a wallet envelope or contents from a newer build is a newer-format wallet and is not touched`() {
        val d = Rc1Fixture.Device()
        val id = d.walletId("Paper")
        val path = "wallets/$id/wallet.json"
        val env = String(d.bytes(path), Charsets.UTF_8).replaceFirst("\"v\":2", "\"v\":3").toByteArray()
        d.files.map[path] = env
        assertEquals(listOf(DamageReason.NEWER_FORMAT), d.vault.list().damaged.map { it.reason })
        assertEquals(2, d.vault.list().wallets.size)
        assertContentEquals(env, d.bytes(path))

        val d2 = Rc1Fixture.Device()
        val key = d2.keys.get("simplysats.wallet.$id")!!
        val inner = "{\"v\":2,\"id\":\"$id\",\"name\":\"Paper\",\"level\":2,\"watch\":false,\"xpub\":\"x\",\"pub\":\"00\",\"words\":24,\"bit25\":false,\"created\":1}"
        val sealed = SealedFile.seal(key, "wallet-$id.json", inner.toByteArray())
        val file = "{\"v\":2,\"alg\":\"aes-256-gcm\",\"iv\":\"${Base64Std.encode(sealed.iv)}\",\"ct\":\"${Base64Std.encode(sealed.ct)}\"}".toByteArray()
        d2.files.map[path] = file
        assertEquals(listOf(DamageReason.NEWER_FORMAT), d2.vault.list().damaged.map { it.reason })
        assertContentEquals(file, d2.bytes(path))
    }

    @Test
    fun `a seed file from a newer build is refused as newer and is not touched`() {
        val d = Rc1Fixture.Device().also { it.now = NOW + 60_000 }
        val a = d.walletId("Everyday")
        val path = "wallets/$a/seed_state.json"
        val newer = String(d.bytes(path), Charsets.UTF_8).replaceFirst("\"v\":2", "\"v\":3").toByteArray()
        d.files.map[path] = newer
        assertEquals(Refusal.NEWER_FORMAT, (d.vault.reveal(a, pin) as VaultOutcome.Refused).reason)
        assertContentEquals(newer, d.bytes(path))
    }

    private fun sealedWith(d: Rc1Fixture.Device, record: DeviceSeal.Record, plain: ByteArray, version: Int): ByteArray {
        val real = d.seal.seal(record, plain)
        // reseal the same plain with a version byte of another number, through the same key
        val keys = d.keys
        val root = keys.mac(record.alias, "simplysats device seal root v1".toByteArray(Charsets.US_ASCII))
        val sub = io.github.rexstarbsv.simplysats.core.vault.FiatRecord.hkdfSha256(root, ByteArray(0), record.info(), 32)
        val size = record.sizes.first { it - DeviceSeal.HEADER >= plain.size }
        val buf = ByteArray(size)
        buf[0] = version.toByte()
        java.nio.ByteBuffer.wrap(buf, 1, 4).putInt(plain.size)
        plain.copyInto(buf, DeviceSeal.HEADER)
        val s = SealedFile.seal(SecretKeySpec(sub, "AES"), record.name, buf)
        assertEquals(real.size, Base64Std.encode(s.iv + s.ct).length)
        return Base64Std.encode(s.iv + s.ct).toByteArray(Charsets.US_ASCII)
    }

    @Test
    fun `a sealed record of a newer version is damaged, never read, and kept beside before anything is written`() {
        val d = Rc1Fixture.Device()
        val a = d.walletId("Everyday")
        val rec = DeviceSeal.scan(a)
        val plain = (d.seal.open(rec, d.bytes("scan/$a/state")) as DeviceSeal.Opened.Ok).payload
        val newer = sealedWith(d, rec, plain, 2)
        d.files.map["scan/$a/state"] = newer
        assertEquals(LedgerStore.Loaded.Damaged, d.ledger.load(a))
        assertContentEquals(newer, d.bytes("scan/$a/state"), "reading leaves it")
        d.ledger.save(a, Rc1Fixture.ledgerState())
        assertContentEquals(newer, d.bytes("scan/$a/state.unreadable"), "the newer record is kept before the rebuilt one is written")

        val net = String(Rc1Fixture.network.toString().toByteArray())
        assertTrue(net.isNotEmpty())
        val netPlain = (d.seal.open(DeviceSeal.NETWORK, d.bytes("settings/network")) as DeviceSeal.Opened.Ok).payload
        val newerNet = sealedWith(d, DeviceSeal.NETWORK, netPlain, 2)
        d.files.map["settings/network"] = newerNet
        val store = FileNetworkStore(d.files, d.seal, clock = { NOW })
        assertEquals(SavedNetwork(), store.load())
        assertTrue(store.needsReview, "shown as reset until the user keeps the choices")
        assertContentEquals(newerNet, d.bytes("settings/network"))
        store.save(SavedNetwork())
        assertContentEquals(newerNet, d.bytes("settings/network.unreadable-$NOW"))
    }

    @Test
    fun `a throttle record of a newer version reads as the longest wait, never as no failures`() {
        val d = Rc1Fixture.Device()
        val plain = (d.seal.open(DeviceSeal.THROTTLE, d.bytes("settings/throttle")) as DeviceSeal.Opened.Ok).payload
        d.files.map["settings/throttle"] = sealedWith(d, DeviceSeal.THROTTLE, plain, 2)
        val s = SealedThrottleStore(d.files, d.seal, Rc1Fixture.noLegacy, { NOW }, { NOW }, { Rc1Fixture.BOOT }).load()!!
        assertEquals(ThrottlePolicy.MAX_DELAY_MS, s.delayMs)
        assertTrue(s.fails >= Rc1Fixture.THROTTLE_FAILS)
    }

    @Test
    fun `a fiat record of another version reads as no rate and is not an error`() {
        val d = Rc1Fixture.Device().also { it.now = NOW + 60_000 }
        d.files.map["settings/fiat"] = ByteArray(208) { 'A'.code.toByte() }
        assertEquals(VaultOutcome.Done(null), d.vault.readFiat(pin))
    }

    @Test
    fun `a backup file of a newer version is refused as too new`() {
        val plain = Age.decrypt(Rc1Fixture.backupFile().readBytes(), BackupPassword.bytes(Rc1Fixture.FILE_PASSWORD))
        val text = String(plain, Charsets.UTF_8)
        assertTrue(text.contains("\"version\": 1"))
        for (v in listOf(2, 3, 99)) {
            val e = assertFailsWith<FormatException> { BackupFormat.decode(text.replaceFirst("\"version\": 1", "\"version\": $v").toByteArray()) }
            assertEquals(FormatError.TOO_NEW, e.error)
        }
        assertFalse(BackupFormat.decode(plain).wallets.isEmpty())
    }
}
