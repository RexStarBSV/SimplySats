// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.model.FiatRate
import io.github.rexstarbsv.simplysats.core.vault.FiatRecord
import io.github.rexstarbsv.simplysats.core.vault.LockHealth
import io.github.rexstarbsv.simplysats.core.vault.Unreadable
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The user's own fiat rate, sealed in the vault under the lock key: `settings/fiat`. */
class FiatRecordTest {
    private val secret = "4829150731"
    private val rate = FiatRate("USD", BigDecimal("48.12345678"), LocalDate.of(2026, 12, 5))

    private fun rig(): VaultRig = VaultRig().also { assertIs<VaultOutcome.Done<Unit>>(it.vault.setLock(LockKind.PIN, secret)) }

    private fun VaultRig.read(typed: String = secret): FiatRate? = (vault.readFiat(typed) as VaultOutcome.Done).value
    private fun VaultRig.write(r: FiatRate?) = assertIs<VaultOutcome.Done<Unit>>(vault.writeFiat(secret, r))
    private fun VaultRig.file() = files.read(FiatRecord.FILE)!!

    @Test
    fun `the record is there from the moment the lock is set, with no rate in it`() {
        val r = rig()
        assertEquals(FiatRecord.FILE_BYTES, r.file().size)
        assertNull(r.read())
    }

    @Test
    fun `a rate round-trips, with every typed decimal`() {
        val r = rig()
        r.write(rate)
        assertEquals(rate, r.read())
        assertEquals(rate, r.restart().read())
        val other = FiatRate("元", BigDecimal("0.00000001"), LocalDate.of(2027, 1, 31))
        r.write(other)
        assertEquals(other, r.read())
        val max = FiatRate("ABCDEF\$", BigDecimal("999999999999.99999999"), LocalDate.of(2026, 12, 5))
        r.write(max)
        assertEquals(max, r.read())
    }

    @Test
    fun `the file has one size, with a rate, without one, after removing it and for any code or rate`() {
        val r = rig()
        val sizes = mutableSetOf(r.file().size)
        for (x in listOf(rate, FiatRate("\$", BigDecimal("1"), LocalDate.of(2026, 1, 1)), FiatRate("ABCDEF\$", BigDecimal("999999999999.99999999"), LocalDate.of(2026, 12, 5)), FiatRate("元", BigDecimal("0.5"), LocalDate.of(2026, 3, 3)), null)) {
            r.write(x)
            sizes += r.file().size
        }
        assertEquals(setOf(FiatRecord.FILE_BYTES), sizes)
        assertEquals(4240, FiatRecord.FILE_BYTES)
        assertTrue(r.file().all { it.toInt() in 0x20..0x7e }, "plain Base64 text")
    }

    @Test
    fun `a removed rate leaves random bytes, and no two records repeat`() {
        val r = rig()
        r.write(rate)
        val set = r.file()
        r.write(null)
        assertNull(r.read())
        val removed = r.file()
        assertNotEquals(String(set), String(removed))
        r.write(rate)
        assertNotEquals(String(set), String(r.file()), "a fresh IV every time")
        assertFalse(String(set).contains("USD") || String(set).contains("48.1234"))
    }

    @Test
    fun `another lock key cannot read it, and a copy of the file does not carry over`() {
        val a = rig()
        a.write(rate)
        val b = rig()
        b.files.map[FiatRecord.FILE] = a.file()
        assertNull(b.read())
        val sealed = FiatRecord.open(a.file(), ByteArray(32) { 7 })
        assertNull(sealed)
        assertEquals(rate, FiatRecord.open(a.file(), lockKeyOf(a)))
    }

    /** The lock key as the vault opens it, redone here from the lock file, the PIN and the HMAC key. */
    private fun lockKeyOf(r: VaultRig): ByteArray {
        val lock = JsonReader.parseObject(String(r.files.read("lock.json")!!))
        val salt = Hex.decode(lock["salt"] as String)
        val argon = PassphraseKdf.deriveKey(secret, salt, (lock["mem"] as Long).toInt(), (lock["iters"] as Long).toInt(), (lock["par"] as Long).toInt())
        val mac = javax.crypto.Mac.getInstance("HmacSHA256").apply {
            init(javax.crypto.spec.SecretKeySpec(r.keys.keys["simplysats.lock.mac.v2"]!!.encoded, "HmacSHA256"))
        }
        val bound = mac.doFinal("SimplySats-lock-bind-v2".toByteArray(Charsets.US_ASCII) + argon)
        val wrapped = Hex.decode(lock["wrapped"] as String)
        val aad = java.io.ByteArrayOutputStream().also { out ->
            out.write("SimplySats-lock-v2".toByteArray(Charsets.US_ASCII))
            for (v in intArrayOf(2, (lock["mem"] as Long).toInt(), (lock["iters"] as Long).toInt(), (lock["par"] as Long).toInt())) {
                out.write(byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte()))
            }
            out.write(salt)
        }.toByteArray()
        val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(javax.crypto.Cipher.DECRYPT_MODE, javax.crypto.spec.SecretKeySpec(bound, "AES"), javax.crypto.spec.GCMParameterSpec(128, wrapped.copyOfRange(0, 12)))
            updateAAD(aad)
        }
        return c.doFinal(wrapped, 12, wrapped.size - 12)
    }

    @Test
    fun `a wrong secret reads nothing and counts as a wrong try`() {
        val r = rig()
        r.write(rate)
        assertEquals(VaultOutcome.WrongSecret, r.vault.readFiat(secret + "0"))
        assertEquals(VaultOutcome.WrongSecret, r.vault.writeFiat("", rate))
        assertEquals(rate, r.read())
    }

    @Test
    fun `a changed, cut, emptied or replaced record reads as no rate, and nothing else is hurt`() {
        val r = rig()
        val id = r.vault.newId()
        r.vault.addWithSeed(id, PHRASE_12, "", "Box", secret)
        r.write(rate)
        val good = r.file()
        val text = String(good, Charsets.US_ASCII)
        val damaged = mutableListOf<ByteArray>()
        for (i in listOf(0, 5, 15, 16, 40, 100, 150, 207, 1000, 2000, 2939)) {
            val c = text.toCharArray(); c[i] = if (c[i] == 'A') 'B' else 'A'
            damaged += String(c).toByteArray()
        }
        damaged += good.copyOf(good.size - 4); damaged += good.copyOf(100); damaged += ByteArray(0); damaged += good + good
        damaged += "not base64 at all !!!".toByteArray(); damaged += ByteArray(FiatRecord.FILE_BYTES) { 0 }; damaged += ByteArray(FiatRecord.FILE_BYTES) { 0xff.toByte() }
        damaged += good.copyOf().also { it[FiatRecord.FILE_BYTES - 5] = '='.code.toByte() }
        damaged += (text + "\n").toByteArray()
        val foreign = rig().also { it.write(rate) }.file()
        damaged += foreign
        for ((n, bad) in damaged.withIndex()) {
            r.files.map[FiatRecord.FILE] = bad
            assertNull(r.read(), "case $n")
            assertEquals(LockHealth.OK, r.vault.lockHealth(), "case $n")
            assertEquals(Unreadable.NONE, r.vault.unreadable(), "case $n")
            assertTrue(r.vault.list().damagedIds.isEmpty(), "case $n")
            assertEquals(1, r.vault.list().wallets.size)
            assertEquals(PHRASE_12.split(" "), (r.vault.reveal(id, secret) as VaultOutcome.Done).value, "case $n")
        }
        r.files.map.remove(FiatRecord.FILE)
        assertNull(r.read())
        assertEquals(FiatRecord.FILE_BYTES, r.file().size, "a missing record is made again, as a record of no rate")
        r.write(rate)
        assertEquals(rate, r.read())
    }

    @Test
    fun `a change of PIN keeps the rate, because the lock key does not change`() {
        val r = rig()
        r.write(rate)
        val before = r.file()
        val newPin = "9173820465"
        assertIs<VaultOutcome.Done<Unit>>(r.vault.changeLock(secret, LockKind.PIN, newPin))
        assertContentEquals(before, r.file(), "the record is not rewritten and needs no re-seal")
        assertEquals(rate, r.read(newPin))
        assertEquals(VaultOutcome.WrongSecret, r.vault.readFiat(secret))
        assertIs<VaultOutcome.Done<Unit>>(r.vault.changeLock(newPin, LockKind.PASSWORD, "a long enough password"))
        assertEquals(rate, r.read("a long enough password"))
    }

    @Test
    fun `fingerprint on or off does not touch it`() {
        val r = rig()
        r.write(rate)
        assertIs<VaultOutcome.Done<Unit>>(r.vault.setFingerprint(secret, true))
        assertEquals(rate, r.read())
    }

    @Test
    fun `the plain text of the record is never on disk`() {
        val r = rig()
        r.write(rate)
        val all = r.files.map.values.joinToString("\n") { String(it, Charsets.ISO_8859_1) }
        assertFalse(all.contains("48.12345678"))
        assertFalse(all.contains("2026-12-05"))
        assertFalse(r.file().let { Base64Std.decode(String(it)) }.let { String(it, Charsets.ISO_8859_1) }.contains("USD"))
    }

    @Test
    fun `the record is sealed under an HKDF subkey, never under the lock key itself`() {
        // RFC 5869 test case 1
        val okm = FiatRecord.hkdfSha256(ByteArray(22) { 0x0b }, ByteArray(13) { it.toByte() }, ByteArray(10) { (0xf0 + it).toByte() }, 42)
        assertEquals("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865", Hex.encode(okm))
        // RFC 5869 test case 3 (no salt, no info)
        assertEquals(
            "8da4e775a563c18f715f802a063c5a31b8a11f5c5ee1879ec3454e5f3c738d2d9d201395faa4b61a96c8",
            Hex.encode(FiatRecord.hkdfSha256(ByteArray(22) { 0x0b }, ByteArray(0), ByteArray(0), 42)),
        )
        val r = rig()
        r.write(rate)
        val lk = lockKeyOf(r)
        val sub = FiatRecord.subKey(lk)
        assertEquals(32, sub.size)
        assertFalse(sub.contentEquals(lk))
        assertContentEquals(sub, FiatRecord.subKey(lk))
        assertFalse(sub.contentEquals(FiatRecord.hkdfSha256(lk, ByteArray(0), "another label".toByteArray(), 32)))
        val raw = Base64Std.decode(String(r.file(), Charsets.US_ASCII))
        val sealed = SealedFile.Sealed(raw.copyOfRange(0, 12), raw.copyOfRange(12, raw.size))
        assertEquals(PLAIN_OK, SealedFile.open(javax.crypto.spec.SecretKeySpec(sub, "AES"), "fiat.rate", sealed).size)
        assertFailsWith<javax.crypto.AEADBadTagException> { SealedFile.open(javax.crypto.spec.SecretKeySpec(lk, "AES"), "fiat.rate", sealed) }
    }

    private companion object { val PLAIN_OK = FiatRecord.PLAIN_BYTES }

    private class FullDisk(var full: Boolean = false) : MemoryFiles() {
        override fun write(path: String, bytes: ByteArray) {
            if (full && path == FiatRecord.FILE) throw java.io.IOException("No space left on device")
            super.write(path, bytes)
        }
    }

    @Test
    fun `a full disk never breaks the lock, a read or a save, and loses no rate`() {
        val disk = FullDisk(full = true)
        val r = VaultRig(files = disk)
        assertIs<VaultOutcome.Done<Unit>>(r.vault.setLock(LockKind.PIN, secret), "setting the lock does not depend on the rate record")
        assertIs<VaultOutcome.Done<Unit>>(r.vault.verify(secret))
        assertNull(r.read(), "a read that cannot make its record is still no rate")
        val store = io.github.rexstarbsv.simplysats.core.vault.VaultFiat(r.vault)
        assertEquals(io.github.rexstarbsv.simplysats.core.model.FiatAccess.Unavailable, store.write(secret, rate))
        disk.full = false
        assertEquals(io.github.rexstarbsv.simplysats.core.model.FiatAccess.Done(Unit), store.write(secret, rate))
        assertEquals(rate, r.read())
        disk.full = true
        assertEquals(io.github.rexstarbsv.simplysats.core.model.FiatAccess.Unavailable, store.write(secret, null))
        assertEquals(rate, r.read(), "the rate on disk is as it was")
        assertEquals(io.github.rexstarbsv.simplysats.core.model.FiatAccess.Done(rate), store.read(secret))
    }
}
