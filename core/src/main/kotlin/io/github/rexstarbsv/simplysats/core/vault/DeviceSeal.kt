// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vault

import io.github.rexstarbsv.simplysats.core.Base64Std
import io.github.rexstarbsv.simplysats.core.KeystoreFailure
import io.github.rexstarbsv.simplysats.core.SealedFile
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.spec.SecretKeySpec

/**
 * Sealed, padded records for what the phone keeps about the wallet's use and history, readable without the typed PIN or
 * password (the app needs them before and while it is locked): the scan state of a wallet, the network choices and the
 * unlock counters. The mechanism is the one of `settings/fiat`: [SealedFile] (AES-256-GCM, the record's name as
 * authenticated data) under an HKDF-SHA256 subkey ([FiatRecord.hkdfSha256]).
 *
 * The difference is the root. `settings/fiat` hangs off the lock key, which only the typed secret opens. These records
 * hang off a non-exportable Keystore HMAC key of this phone ([ALIAS]): the secure hardware computes
 * HMAC-SHA256([ROOT_INFO]), that is the root, and each record's subkey is HKDF of it with the info
 * `simplysats <name> v1`, the record's own name, wallet id included. So a copy of the files is useless off this phone,
 * but anyone who can run code as the app on this phone can open them. They are not a defence against that.
 *
 *     Base64( iv(12) || AES-256-GCM(subkey, name) of one of a few fixed plain sizes, tag(16) )
 *     plain = version(1) || payload length(4, big endian) || payload || zeros
 *
 * The plain size is the smallest of the record's sizes that holds the payload, so the length shows only which size it
 * is. A record with one size reveals nothing about its content by its length.
 */
class DeviceSeal(private val keys: VaultKeys, private val random: SecureRandom = SecureRandom()) {
    /** A kind of record: its [name] (the file's path, also the authenticated data) and the plain sizes it may take. */
    class Record(val name: String, val sizes: List<Int>, val alias: String = ALIAS) {
        init { require(sizes.isNotEmpty() && sizes.zipWithNext().all { (a, b) -> a < b } && sizes.first() > HEADER) }
        fun info(): ByteArray = "simplysats $name v1".toByteArray(Charsets.UTF_8)
        fun capacity(): Int = sizes.last() - HEADER
        fun fileBytes(plainSize: Int): Int = (IV_BYTES + plainSize + TAG_BYTES + 2) / 3 * 4
    }

    sealed interface Opened {
        /** The payload; the caller owns it and should wipe it when it holds anything private. */
        class Ok(val payload: ByteArray) : Opened

        /** Does not open for good: not a record of this kind, cut, changed, another phone's or another wallet's, or the key is gone. */
        data object Damaged : Opened

        /** The Keystore failed for now. Nothing is known about the record; nothing may be written over it. */
        data object Unavailable : Opened
    }

    /** The Keystore failed while sealing. Nothing was written. */
    class SealFault(cause: Throwable) : RuntimeException("the phone's secure storage did not answer", cause)

    fun seal(record: Record, payload: ByteArray): ByteArray {
        require(payload.size <= record.capacity()) { "does not fit the record" }
        val size = record.sizes.first { it - HEADER >= payload.size }
        val plain = ByteArray(size)
        plain[0] = VERSION.toByte()
        java.nio.ByteBuffer.wrap(plain, 1, 4).putInt(payload.size)
        payload.copyInto(plain, HEADER)
        val key = try {
            subKey(record, create = true)!!
        } catch (e: Exception) {
            plain.fill(0)
            throw SealFault(e)
        }
        return try {
            val sealed = SealedFile.seal(SecretKeySpec(key, "AES"), record.name, plain)
            check(sealed.iv.size == IV_BYTES) { "the cipher chose an IV of another length, and the record would change size" }
            Base64Std.encode(sealed.iv + sealed.ct).toByteArray(Charsets.US_ASCII)
        } catch (e: Exception) {
            throw SealFault(e)
        } finally {
            key.fill(0)
            plain.fill(0)
        }
    }

    fun open(record: Record, file: ByteArray): Opened {
        val raw = try { Base64Std.decode(String(file, Charsets.US_ASCII)) } catch (e: IllegalArgumentException) { return Opened.Damaged }
        val plainSize = raw.size - IV_BYTES - TAG_BYTES
        if (plainSize !in record.sizes) return Opened.Damaged
        val made = try {
            subKey(record, create = false)
        } catch (e: Exception) {
            return if (e is KeyAbsent || KeystoreFailure.keyErased(e)) Opened.Damaged else Opened.Unavailable
        }
        val key: ByteArray = made ?: return Opened.Damaged
        val plain = try {
            SealedFile.open(SecretKeySpec(key, "AES"), record.name, SealedFile.Sealed(raw.copyOfRange(0, IV_BYTES), raw.copyOfRange(IV_BYTES, raw.size)))
        } catch (e: AEADBadTagException) {
            return Opened.Damaged
        } catch (e: Exception) {
            return Opened.Unavailable
        } finally {
            key.fill(0)
        }
        try {
            if (plain.size != plainSize || plain[0].toInt() != VERSION) return Opened.Damaged
            val length = java.nio.ByteBuffer.wrap(plain, 1, 4).getInt()
            if (length < 0 || length > plain.size - HEADER) return Opened.Damaged
            if (record.sizes.first { it - HEADER >= length } != plain.size) return Opened.Damaged
            if ((HEADER + length until plain.size).any { plain[it].toInt() != 0 }) return Opened.Damaged
            return Opened.Ok(plain.copyOfRange(HEADER, HEADER + length))
        } finally {
            plain.fill(0)
        }
    }

    /** Sets a record-specific seal key aside and makes a new one. Every record sealed under the old key is then damaged; the shared key of the scan and network records is never touched. False when the Keystore refuses. */
    fun replaceKey(alias: String): Boolean = synchronized(GATE) {
        require(alias != ALIAS) { "the shared seal key is never replaced" }
        epoch.incrementAndGet()
        live.forEach { r -> synchronized(r) { r.zero() } }
        try {
            keys.delete(alias)
            keys.createMac(alias)
            true
        } catch (e: Exception) {
            false
        }
    }

    /** The roots of one [batch] on this thread, with the key epoch they were taken in. All access is under the object's own lock. */
    private class Roots(var epoch: Int) {
        val byAlias = HashMap<String, ByteArray>()
        fun zero() { byAlias.values.forEach { it.fill(0) }; byAlias.clear() }
    }

    private val roots = ThreadLocal<Roots?>()
    private val live = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<Roots, Boolean>())
    private val epoch = java.util.concurrent.atomic.AtomicInteger()

    /**
     * Runs [block] with the root of each seal key asked of the Keystore once, not once per record. The root is the same
     * HMAC every time (one key, one fixed input), so the records open under exactly the same subkeys and every record's
     * own authentication check still runs; only the repeated hardware call is saved. The roots live on this thread for
     * the length of [block] and are zeroed when it ends, however it ends, and when a seal key is replaced.
     */
    fun <T> batch(block: () -> T): T {
        if (roots.get() != null) return block()
        val mine = Roots(epoch.get())
        roots.set(mine)
        live += mine
        try {
            return block()
        } finally {
            roots.remove()
            live -= mine
            synchronized(mine) { mine.zero() }
        }
    }

    /** The 32-byte key of [record], or null when the Keystore has no seal key and [create] is off. */
    private fun subKey(record: Record, create: Boolean): ByteArray? {
        val held = roots.get()
        if (held != null) {
            synchronized(held) {
                if (held.epoch != epoch.get()) { held.zero(); held.epoch = epoch.get() }
                held.byAlias[record.alias]?.let { return FiatRecord.hkdfSha256(it, ByteArray(0), record.info(), 32) }
            }
        }
        synchronized(GATE) {
            if (!keys.has(record.alias)) {
                if (!create) return null
                keys.createMac(record.alias)
            }
        }
        val root = keys.mac(record.alias, ROOT_INFO)
        if (held != null) {
            synchronized(held) {
                held.byAlias[record.alias] = root
                return FiatRecord.hkdfSha256(root, ByteArray(0), record.info(), 32)
            }
        }
        return try { FiatRecord.hkdfSha256(root, ByteArray(0), record.info(), 32) } finally { root.fill(0) }
    }

    companion object {
        /** The non-exportable Keystore HMAC key of these records. Made the first time one is sealed. */
        const val ALIAS = "simplysats.seal.mac.v1"
        const val VERSION = 1
        const val HEADER = 5
        const val IV_BYTES = 12
        const val TAG_BYTES = 16
        private val ROOT_INFO = "simplysats device seal root v1".toByteArray(Charsets.US_ASCII)
        private val GATE = Any()

        /** The unlock counters have a key of their own, so that setting it aside never costs a wallet's scan state or holds. */
        const val THROTTLE_ALIAS = "simplysats.seal.throttle.v1"
        val THROTTLE = Record("settings/throttle", listOf(128), THROTTLE_ALIAS)

        /** The counters as earlier installs sealed them, under the shared key: read once to carry the count over. */
        val THROTTLE_SHARED = Record("settings/throttle", listOf(128))

        /** The network choices: eight servers with the longest address and a long pin still fit, with room to spare. */
        val NETWORK = Record("settings/network", listOf(16384))

        /** The address book: at most 500 payees of at most about 800 bytes each in JSON, so 1 MiB holds the worst case. The size shows only which of the three sizes it is. */
        val ADDRESS_BOOK = Record("settings/addressbook", listOf(16 * 1024, 128 * 1024, 1024 * 1024))

        /** The transaction notes: at most 2000 of at most about 620 bytes each, so 2 MiB holds the worst case. */
        val TX_NOTES = Record("settings/txnotes", listOf(16 * 1024, 128 * 1024, 2 * 1024 * 1024))

        /** The largest scan record: a state that does not fit is refused when saved and when read, so both limits agree. */
        const val SCAN_LARGEST = 16 * 1024 * 1024
        private val SCAN_SIZES = listOf(64 * 1024, 256 * 1024, 1024 * 1024, 4 * 1024 * 1024, SCAN_LARGEST)

        fun scan(walletId: String) = Record("scan/$walletId/state", SCAN_SIZES)

        /** The frozen coins of a wallet: at most 10000 outpoints of about 95 bytes each in JSON, so 1 MiB holds the worst case. One set per wallet, like the scan state; the size shows only which of the three it is. */
        private val FROZEN_SIZES = listOf(16 * 1024, 128 * 1024, 1024 * 1024)

        fun frozen(walletId: String) = Record("frozen/$walletId/coins", FROZEN_SIZES)
    }
}
