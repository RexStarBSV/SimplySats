// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vault

import io.github.rexstarbsv.simplysats.core.Base64Std
import io.github.rexstarbsv.simplysats.core.Bip32
import io.github.rexstarbsv.simplysats.core.Bip39
import io.github.rexstarbsv.simplysats.core.ExtendedFormat
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.JsonReader
import io.github.rexstarbsv.simplysats.core.JsonWriter
import io.github.rexstarbsv.simplysats.core.KeystoreFailure
import io.github.rexstarbsv.simplysats.core.Keygen
import io.github.rexstarbsv.simplysats.core.PassphraseKdf
import io.github.rexstarbsv.simplysats.core.SealedFile
import io.github.rexstarbsv.simplysats.core.SeedEnvelope
import io.github.rexstarbsv.simplysats.core.SeedPassphraseWrap
import io.github.rexstarbsv.simplysats.core.SeedPresence
import io.github.rexstarbsv.simplysats.core.StoredFormat
import io.github.rexstarbsv.simplysats.core.data.splitWords
import io.github.rexstarbsv.simplysats.core.ledger.LedgerStore
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.lock.LockRules
import io.github.rexstarbsv.simplysats.core.lock.Throttle
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.model.FiatBook
import io.github.rexstarbsv.simplysats.core.model.FiatRate
import io.github.rexstarbsv.simplysats.core.signer.KeyCheckProof
import io.github.rexstarbsv.simplysats.core.signer.SignerEnrolment
import io.github.rexstarbsv.simplysats.core.signer.SignerWire
import java.io.ByteArrayOutputStream
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** What the phone keeps about one wallet, readable without the PIN or password (it holds no key). */
class WalletMeta(
    val id: String,
    val name: String,
    val level: ColdLevel,
    val watchOnly: Boolean,
    val xpub: String,
    val accountPub: ByteArray,
    val wordCount: Int,
    /** The one bit kept for a 25th word. The word itself is never kept. */
    val uses25thWord: Boolean,
    val createdMillis: Long,
    /** Set while the coins are being moved to a fresh level 3 wallet: the old wallet is kept until they have arrived. */
    val movePending: Boolean = false,
)

/** Why a stored wallet cannot be read: gone for good, from a newer build, or only a Keystore fault right now. */
enum class DamageReason { UNREADABLE, NEWER_FORMAT, KEYSTORE_BUSY }

class DamagedWallet(val id: String, val reason: DamageReason)

/** What a look at the lock alone finds, with no secret and no Argon2id. */
enum class LockHealth { NONE, OK, CANNOT_OPEN, NEWER_FORMAT, KEYSTORE_BUSY }

/**
 * What cannot be opened at all, and so may be erased to start again from the recovery words. [LOCK_RETRY] is a lock
 * that did not read, not yet seen on two separate starts: nothing is offered for it.
 */
enum class Unreadable { NONE, LOCK_LOST, WALLETS_DAMAGED, LOCK_RETRY }

/**
 * The app lock and the wallets on the phone. The formats are in gold/FORMAT-LEDGER.md.
 *
 * ONE LOCK. A PIN or a password is run through Argon2id (the imported [PassphraseKdf]); the result goes through
 * HMAC-SHA256 under a non-exportable Keystore key of this phone, and that opens a random 32-byte lock key
 * (`lock.json` version 2). A guess of the secret therefore cannot be checked without this phone's secure hardware.
 * Changing the PIN or password rewrites that one file and touches no wallet.
 *
 * EACH WALLET is a folder of its own, `wallets/<id>/`, with its own Keystore key:
 *  - `wallet.json`: name, level, xpub and account public key, the 25th-word bit, sealed under the wallet's
 *    Keystore key, so balances can be shown with no PIN. No key is in it.
 *  - `seed_state.json` (level 1 only): the words in the imported [SeedEnvelope] (format 2), sealed by a fresh
 *    data key wrapped under the lock key (as its passphrase, in hex), then under the seed's own Keystore key
 *    (`simplysats.wallet.<id>.seed`, `wrapKey` "v3"). Going to level 2 or 3 deletes the file and then that key.
 * Adding, renaming or erasing a wallet writes or removes files in its own folder and its own key only.
 *
 * The PIN or password is typed for everything that opens a key: this class takes no fingerprint, no token,
 * and a wrong secret only ever costs time ([Throttle]); nothing here wipes anything on failures. One check runs at a
 * time: a second one waits for the first and then meets the wait the first one started.
 * The 25th word is passed in, used to derive an account key and dropped. It is never written.
 *
 * A Keystore key that is gone, a file that does not read, and a Keystore that merely fails now are three different
 * answers ([Refusal.KEY_UNAVAILABLE], [Refusal.DAMAGED], [Refusal.KEYSTORE_BUSY]); none of them is a wrong secret.
 */
class Vault(
    private val files: VaultFiles,
    private val keys: VaultKeys,
    private val sdk: Int,
    private val throttle: Throttle,
    private val clock: () -> Long = System::currentTimeMillis,
    private val random: SecureRandom = SecureRandom(),
    private val lockParams: SeedPassphraseWrap.Params = SeedPassphraseWrap.Params(),
    private val lockLost: LockLostGate = LockLostGate(FileLockLostMarker(files)),
    private val busy: BusyStreak = BusyStreak(files, clock),
    /** Where a clean-up that failed is noted. It is never given a word, a key or a secret. */
    private val log: (String) -> Unit = {},
) {
    class ListResult(val wallets: List<WalletMeta>, val damaged: List<DamagedWallet>) {
        val damagedIds: List<String> get() = damaged.map { it.id }
    }

    private class Damaged(val reason: DamageReason, message: String, val lookFailed: Boolean = false) : Exception(message)

    /** A Keystore call that failed: [permanent] when the key is gone or cannot be used again, else only for now. */
    private class StoreFault(val permanent: Boolean) : Exception()

    private class LockFile(
        val version: Int,
        val kind: LockKind,
        val salt: ByteArray,
        val params: SeedPassphraseWrap.Params,
        val wrapped: ByteArray,
        /** The Keystore HMAC over the lock's own fields, which needs no secret. */
        val seal: ByteArray,
        val fingerprint: Boolean,
    )

    private val attempts = Any()

    /** Starts in a row where every wallet's key was busy, so that a key that is really gone is not "busy" for ever. */
    private val walletBusy = BusyStreak(files, "keystore_wallet_busy_seen", clock)

    private fun allBusy(l: ListResult) = l.wallets.isEmpty() && l.damaged.isNotEmpty() && l.damaged.all { it.reason == DamageReason.KEYSTORE_BUSY }

    // ── the lock ────────────────────────────────────────────────────────────────────────────────

    /** A lock whose absence is not proven counts as set: a look that failed is never "no lock". */
    val lockIsSet: Boolean get() = try { !files.provenAbsent(LOCK_FILE) } catch (e: Exception) { true }

    fun lockKind(): LockKind? = runCatching { readLock()?.kind }.getOrNull()

    fun fingerprintOn(): Boolean = runCatching { readLock()?.fingerprint }.getOrNull() == true

    /**
     * Looks at the lock without a secret: the file reads, its Keystore key is there, and (version 2) its seal checks.
     * Nothing here counts as an attempt.
     */
    fun lockHealth(): LockHealth = synchronized(attempts) {
        val raw = rawLockHealth()
        // a lock file that could not be looked at is only busy, however often: it never turns into a lost lock
        if (raw == LockHealth.KEYSTORE_BUSY && !lockLookFailed && busy.exhausted) LockHealth.CANNOT_OPEN else raw
    }

    /** The last look at the lock failed on the file itself (not on the Keystore): it never feeds the busy streak. */
    @Volatile private var lockLookFailed = false

    private val healthMemo = ThreadLocal<Array<LockHealth?>?>()

    /**
     * Inside [block] the lock's own check (its seal, one hardware HMAC) is made once and its answer reused by every
     * [lockHealth] on this thread. The start asks five times within one pass; the lock file does not change in between.
     * Nothing outside [block] is affected, and the busy streak is still read fresh each time.
     */
    fun <T> withLockHealthMemo(block: () -> T): T {
        if (healthMemo.get() != null) return block()
        healthMemo.set(arrayOfNulls(1))
        try { return block() } finally { healthMemo.remove() }
    }

    private fun rawLockHealth(): LockHealth {
        val memo = healthMemo.get()
        memo?.get(0)?.let { return it }
        return rawLockHealthNow().also { if (memo != null) memo[0] = it }
    }

    private fun rawLockHealthNow(): LockHealth = synchronized(attempts) {
        lockLookFailed = false
        val lock = try { readLock() } catch (e: Damaged) { lockLookFailed = e.lookFailed; return damageHealth(e.reason) } ?: return LockHealth.NONE
        try {
            checkSeal(lock)
            LockHealth.OK
        } catch (e: StoreFault) {
            if (e.permanent) LockHealth.CANNOT_OPEN else LockHealth.KEYSTORE_BUSY
        } catch (e: Damaged) {
            damageHealth(e.reason)
        }
    }

    private fun damageHealth(r: DamageReason) = when (r) {
        DamageReason.NEWER_FORMAT -> LockHealth.NEWER_FORMAT
        DamageReason.KEYSTORE_BUSY -> LockHealth.KEYSTORE_BUSY
        DamageReason.UNREADABLE -> LockHealth.CANNOT_OPEN
    }

    fun setLock(kind: LockKind, secret: String): VaultOutcome<Unit> = synchronized(attempts) {
        LockRules.check(kind, secret)?.let { return VaultOutcome.Invalid(it) }
        setLockUnchecked(kind, secret)
    }

    /** Makes a lock without the rule, as an older version did. For the tests of the upgrade path only; the app never calls it. */
    internal fun setLockOlderRules(kind: LockKind, secret: String): VaultOutcome<Unit> = synchronized(attempts) { setLockUnchecked(kind, secret) }

    private fun setLockUnchecked(kind: LockKind, secret: String): VaultOutcome<Unit> {
        if (lockIsSet) return VaultOutcome.Refused(Refusal.LOCK_EXISTS)
        resetKeysLeft = false
        val lk = ByteArray(LOCK_KEY_BYTES).also { random.nextBytes(it) }
        try {
            guarded {
                keys.delete(LOCK_MAC_ALIAS)
                keys.createMac(LOCK_MAC_ALIAS)
            }
            writeLock(lk, kind, secret, fingerprint = false)
            runCatching { files.write(FiatRecord.FILE, FiatRecord.decoy(random)) }
        } catch (e: StoreFault) {
            return VaultOutcome.Refused(if (e.permanent) Refusal.KEY_UNAVAILABLE else Refusal.KEYSTORE_BUSY)
        } finally {
            lk.fill(0)
        }
        throttle.recordSuccess()
        return VaultOutcome.Done(Unit)
    }

    /** Checks a typed secret. Costs time after wrong ones, and never anything else. */
    fun verify(secret: String): VaultOutcome<Unit> = withLockKey(secret) { VaultOutcome.Done(Unit) }

    fun changeLock(old: String, kind: LockKind, new: String): VaultOutcome<Unit> {
        LockRules.check(kind, new)?.let { return VaultOutcome.Invalid(it) }
        return withLockKey(old) { lk ->
            val fp = readLock()?.fingerprint == true
            try {
                writeLock(lk, kind, new, fp)
            } catch (e: StoreFault) {
                return@withLockKey VaultOutcome.Refused(if (e.permanent) Refusal.KEY_UNAVAILABLE else Refusal.KEYSTORE_BUSY)
            }
            VaultOutcome.Done(Unit)
        }
    }

    /** Turns the fingerprint add-on on or off. It needs the typed secret. Only the flag in `lock.json` moves. */
    fun setFingerprint(secret: String, on: Boolean): VaultOutcome<Unit> = withLockKey(secret) {
        val c = readLock() ?: return@withLockKey VaultOutcome.Refused(Refusal.NO_LOCK)
        files.write(LOCK_FILE, encodeLock(LockFile(c.version, c.kind, c.salt, c.params, c.wrapped, c.seal, on)))
        VaultOutcome.Done(Unit)
    }

    /**
     * The user's own fiat rate, opened with the typed secret. Null for no rate, which is also what a missing, damaged or
     * foreign record reads as: never an error, never damage. A phone made before the record existed gets its first one here.
     */
    fun readFiat(secret: String): VaultOutcome<FiatRate?> = withLockKey(secret) { lk ->
        val file = files.read(FiatRecord.FILE)
        if (file == null) runCatching { files.write(FiatRecord.FILE, FiatRecord.decoy(random)) }
        VaultOutcome.Done(FiatRecord.open(file, lk))
    }

    /** Every currency's rate and the one shown: a version 1 record gives its one rate. Empty for no rate, and for a damaged or foreign record. */
    fun readFiatBook(secret: String): VaultOutcome<FiatBook> = withLockKey(secret) { lk ->
        val file = files.read(FiatRecord.FILE)
        if (file == null) runCatching { files.write(FiatRecord.FILE, FiatRecord.decoy(random)) }
        val book = FiatRecord.openBook(file, lk)
        // a record of an earlier size (version 1) is written again at the full size now, so its growth at a later save shows nothing
        if (file != null && file.size == FiatRecord.V1_FILE_BYTES) runCatching { files.write(FiatRecord.FILE, FiatRecord.seal(lk, book, random)) }
        VaultOutcome.Done(book ?: FiatBook())
    }

    fun writeFiatBook(secret: String, book: FiatBook): VaultOutcome<Unit> = withLockKey(secret) { lk ->
        files.write(FiatRecord.FILE, FiatRecord.seal(lk, book, random))
        VaultOutcome.Done(Unit)
    }

    /** Keeps [rate], or removes it when null (the record then holds random bytes of the same size). Needs the typed secret. */
    fun writeFiat(secret: String, rate: FiatRate?): VaultOutcome<Unit> = withLockKey(secret) { lk ->
        files.write(FiatRecord.FILE, FiatRecord.seal(lk, rate, random))
        VaultOutcome.Done(Unit)
    }

    private fun <T> withLockKey(secret: String, block: (ByteArray) -> VaultOutcome<T>): VaultOutcome<T> = synchronized(attempts) {
        val wait = throttle.blockedMs()
        if (wait > 0) return VaultOutcome.Throttled(((wait + 999) / 1000).toInt())
        val lock = try { readLock() } catch (e: Damaged) { return VaultOutcome.Refused(damageRefusal(e.reason)) }
            ?: return VaultOutcome.Refused(Refusal.NO_LOCK)
        val lk = try {
            if (secret.isEmpty()) return failedAttempt()
            openLock(lock, secret) ?: return failedAttempt()
        } catch (e: StoreFault) {
            return VaultOutcome.Refused(if (e.permanent) Refusal.KEY_UNAVAILABLE else Refusal.KEYSTORE_BUSY)
        } catch (e: Damaged) {
            return VaultOutcome.Refused(damageRefusal(e.reason))
        }
        throttle.recordSuccess()
        try {
            block(lk)
        } finally {
            lk.fill(0)
        }
    }

    private fun damageRefusal(r: DamageReason) = when (r) {
        DamageReason.NEWER_FORMAT -> Refusal.NEWER_FORMAT
        DamageReason.KEYSTORE_BUSY -> Refusal.KEYSTORE_BUSY
        DamageReason.UNREADABLE -> Refusal.DAMAGED
    }

    /** A wrong secret: counted, and answered with the wait it just started when there is one. Nothing else happens. */
    private fun failedAttempt(): VaultOutcome<Nothing> {
        throttle.recordFailure()
        val wait = throttle.blockedMs()
        return if (wait > 0) VaultOutcome.Throttled(((wait + 999) / 1000).toInt()) else VaultOutcome.WrongSecret
    }

    /** The lock key, or null for a wrong secret. A lost key or a file that fails its own checks throws instead. */
    private fun openLock(lock: LockFile, secret: String): ByteArray? {
        checkSeal(lock)
        val argon = PassphraseKdf.deriveKey(secret, lock.salt, lock.params.memoryKiB, lock.params.iterations, lock.params.parallelism)
        val bound = try {
            val message = BIND_LABEL + argon
            try { guarded { keys.mac(LOCK_MAC_ALIAS, message) } } finally { message.fill(0) }
        } finally {
            argon.fill(0)
        }
        return try {
            gcmOpen(bound, lock.wrapped, lockAad(lock.version, lock.params, lock.salt))
        } catch (e: GeneralSecurityException) {
            null
        } finally {
            bound.fill(0)
        }
    }

    /** Version 2 only. Needs no secret: a lost key or a changed file is told apart from a wrong secret here. */
    private fun checkSeal(lock: LockFile) {
        if (!guarded { keys.has(LOCK_MAC_ALIAS) }) throw StoreFault(true)
        val want = guarded { keys.mac(LOCK_MAC_ALIAS, sealMessage(lock.version, lock.kind, lock.params, lock.salt, lock.wrapped)) }
        if (!MessageDigest.isEqual(want, lock.seal)) throw Damaged(DamageReason.UNREADABLE, "lock.json does not check")
    }

    private fun sealMessage(version: Int, kind: LockKind, p: SeedPassphraseWrap.Params, salt: ByteArray, wrapped: ByteArray): ByteArray =
        SEAL_LABEL + lockAad(version, p, salt) + kind.id.toByteArray(Charsets.US_ASCII) + wrapped

    /** Writes the lock in the current version. The Keystore HMAC key must exist. */
    private fun writeLock(lk: ByteArray, kind: LockKind, secret: String, fingerprint: Boolean) {
        SeedEnvelope.requireAcceptableParams(lockParams)
        guarded { if (!keys.has(LOCK_MAC_ALIAS)) keys.createMac(LOCK_MAC_ALIAS) }
        val salt = SeedPassphraseWrap.newSalt()
        val argon = PassphraseKdf.deriveKey(secret, salt, lockParams.memoryKiB, lockParams.iterations, lockParams.parallelism)
        val bound = try {
            val message = BIND_LABEL + argon
            try { guarded { keys.mac(LOCK_MAC_ALIAS, message) } } finally { message.fill(0) }
        } finally {
            argon.fill(0)
        }
        val wrapped = try {
            gcmSeal(bound, lk, lockAad(LOCK_VERSION, lockParams, salt))
        } finally {
            bound.fill(0)
        }
        val seal = guarded { keys.mac(LOCK_MAC_ALIAS, sealMessage(LOCK_VERSION, kind, lockParams, salt, wrapped)) }
        files.write(LOCK_FILE, encodeLock(LockFile(LOCK_VERSION, kind, salt, lockParams, wrapped, seal, fingerprint)))
    }

    private fun readLock(): LockFile? {
        // "no lock" only when the system proves there is no lock file; a look that failed or threw is busy, never a first run
        val raw = try { files.read(LOCK_FILE) } catch (e: Exception) {
            throw Damaged(DamageReason.KEYSTORE_BUSY, "lock.json cannot be read now", lookFailed = true)
        } ?: run {
            val absent = try { files.provenAbsent(LOCK_FILE) } catch (e: Exception) { false }
            if (!absent) throw Damaged(DamageReason.KEYSTORE_BUSY, "lock.json cannot be looked at now", lookFailed = true)
            return null
        }
        try {
            val m = JsonReader.parseObject(String(raw, Charsets.UTF_8), MAX_FILE_CHARS)
            val version = m.intOrNull("v")
            when (StoredFormat.classify(version, LOCK_VERSION)) {
                StoredFormat.Verdict.USABLE -> Unit
                StoredFormat.Verdict.FROM_THE_FUTURE -> throw Damaged(DamageReason.NEWER_FORMAT, "lock.json is from a newer version")
                StoredFormat.Verdict.UNREADABLE -> throw Damaged(DamageReason.UNREADABLE, "lock.json has no usable version")
            }
            val params = SeedPassphraseWrap.Params(m.int("mem"), m.int("iters"), m.int("par"))
            SeedEnvelope.requireAcceptableParams(params)
            val kind = LockKind.fromId(m.str("kind")) ?: throw IllegalArgumentException("kind")
            val salt = Hex.decode(m.str("salt"))
            val wrapped = Hex.decode(m.str("wrapped"))
            val fp = m.bool("fp")
            if (version != LOCK_VERSION) throw Damaged(DamageReason.UNREADABLE, "lock.json has no usable version")
            if (m.str("bind") != BIND_NAME) throw IllegalArgumentException("bind")
            return LockFile(LOCK_VERSION, kind, salt, params, wrapped, Hex.decode(m.str("seal")), fp)
        } catch (e: Damaged) {
            throw e
        } catch (e: Exception) {
            throw Damaged(DamageReason.UNREADABLE, "lock.json will not read (${e.javaClass.simpleName})")
        }
    }

    private fun encodeLock(l: LockFile): ByteArray {
        val m = linkedMapOf<String, Any?>(
            "v" to l.version,
            "kind" to l.kind.id,
            "salt" to Hex.encode(l.salt),
            "mem" to l.params.memoryKiB,
            "iters" to l.params.iterations,
            "par" to l.params.parallelism,
            "bind" to BIND_NAME,
        )
        m["wrapped"] = Hex.encode(l.wrapped)
        m["seal"] = Hex.encode(l.seal)
        m["fp"] = l.fingerprint
        return JsonWriter.write(m).toByteArray(Charsets.UTF_8)
    }

    // ── the wallets ─────────────────────────────────────────────────────────────────────────────

    /** Every wallet with a record on the phone, readable or not (a damaged record counts; a folder the start sweeps because it has no record does not): what the limit counts. */
    fun walletCount(): Int = files.dirs(WALLETS).count { folderKind(it) != Folder.EMPTY }

    /** How many more wallets may be added now (0 at or over the limit). */
    fun walletRoom(): Int = maxOf(0, WalletLimit.MAX - walletCount())

    /** Held while a wallet is added, from the count to the written record, so two adds at once cannot both take the last place. */
    private val addLock = Any()

    fun newId(): String = Hex.encode(ByteArray(8).also { random.nextBytes(it) })

    /**
     * Every wallet record that opens, and every one that does not. A record is opened with its own Keystore key at most
     * once per process while its stored bytes are unchanged (see [metaCache]); only failures are never remembered.
     * [fresh] asks the Keystore again for every record: the start check and everything that decides to erase or to
     * offer an erase use it, so a key lost while the app runs is never hidden from them.
     */
    fun list(fresh: Boolean = false, progress: ((done: Int, total: Int) -> Unit)? = null): ListResult {
        val ok = ArrayList<WalletMeta>()
        val bad = ArrayList<DamagedWallet>()
        val seen = HashSet<String>()
        val ids = files.dirs(WALLETS)
        var done = 0
        for (id in ids) {
            val raw = try { files.read(metaPath(id)) } catch (e: Exception) {
                // one wallet.json that cannot be read now must not stop the start: it is listed as busy and nothing is done to it
                seen += id; dropCached(id); bad += DamagedWallet(id, DamageReason.KEYSTORE_BUSY)
                progress?.invoke(++done, ids.size)
                continue
            }
            if (raw == null) {
                when (folderKind(id)) {
                    Folder.EMPTY, Folder.RECORD -> {}                 // a folder never finished: not a wallet yet
                    Folder.HELD -> { seen += id; dropCached(id); bad += DamagedWallet(id, DamageReason.UNREADABLE) }
                    Folder.UNKNOWN -> { seen += id; dropCached(id); bad += DamagedWallet(id, DamageReason.KEYSTORE_BUSY) }
                }
                progress?.invoke(++done, ids.size)
                continue
            }
            seen += id
            try {
                ok += readMeta(id, raw, fresh)
            } catch (e: Damaged) {
                dropCached(id)
                bad += DamagedWallet(id, e.reason)
            } catch (e: Exception) {
                dropCached(id)
                bad += DamagedWallet(id, DamageReason.UNREADABLE)
            }
            progress?.invoke(++done, ids.size)
        }
        synchronized(metaCache) { metaCache.keys.retainAll(seen) }
        return ListResult(ok.sortedWith(compareBy({ it.createdMillis }, { it.id })), bad.sortedBy { it.id })
    }

    /** One record, read and opened alone (the Keystore is asked only when its bytes are new to this process). */
    fun meta(id: String, fresh: Boolean = false): WalletMeta? {
        val raw = files.read(metaPath(id)) ?: return null
        return try { readMeta(id, raw, fresh) } catch (e: Exception) { dropCached(id); null }
    }

    private class CachedMeta(val raw: ByteArray, val meta: WalletMeta)

    /** Public data only (an xpub, never a secret), keyed by wallet id, holding the exact wallet.json bytes it was opened from. */
    private val metaCache = HashMap<String, CachedMeta>()

    private fun dropCached(id: String) { synchronized(metaCache) { metaCache.remove(id) } }

    /** Forgets every remembered record; the next read asks the Keystore again. */
    fun forgetCache() { synchronized(metaCache) { metaCache.clear() } }

    fun currentId(): String? = files.read(CURRENT_FILE)?.let { String(it, Charsets.UTF_8).trim() }?.takeIf { it.isNotEmpty() }

    fun setCurrentId(id: String?) {
        files.write(CURRENT_FILE, (id ?: "").toByteArray(Charsets.UTF_8))
    }

    /** What a wallet folder is, judged without deleting anything. */
    private enum class Folder {
        /** Its `wallet.json` is there. */
        RECORD,

        /** No record, and nothing in it that holds a secret or could be one: a crash left it, nobody lost anything. */
        EMPTY,

        /** No record but something in it may hold sealed words (a seed, a stranded or temp copy, anything not known harmless). It is the user's to erase. */
        HELD,

        /** Whether it is there could not be told (an I/O fault). Nothing is done to it. */
        UNKNOWN,
    }

    /** Names a folder without a record may hold and still be nothing: a public enrolment, a half-written record. */
    private val harmless = setOf("wallet.json.tmp", "signer.json", "signer.json.tmp")

    private fun folderKind(id: String): Folder = try {
        folderKindOrThrow(id)
    } catch (e: Exception) {
        Folder.UNKNOWN        // a look that failed is never an answer: nothing is done to the folder
    }

    private fun folderKindOrThrow(id: String): Folder {
        val meta = metaPath(id)
        if (files.exists(meta)) return Folder.RECORD
        if (!files.provenAbsent(meta)) return Folder.UNKNOWN
        val dir = walletDir(id)
        val names = files.allNames(dir) ?: return Folder.UNKNOWN
        if (files.dirs(dir).isNotEmpty()) return Folder.HELD
        // the seed and its temp copy must each be proven absent, whatever the listing says
        for (seed in listOf("$dir/${SeedPresence.PRIMARY}", "$dir/${SeedPresence.PRIMARY}${SeedPresence.TEMP_SUFFIX}")) {
            if (files.exists(seed)) return Folder.HELD
            if (!files.provenAbsent(seed)) return Folder.UNKNOWN
        }
        return if (names.all { it in harmless }) Folder.EMPTY else Folder.HELD
    }

    /**
     * Run at start. A folder that never got its `wallet.json` (a crash between the two writes) goes, with its Keystore key,
     * only when it is proven absent and the folder holds nothing that could be sealed words. Anything else stays and is
     * listed as damaged: nothing that holds a secret is removed without the user.
     */
    fun sweepUnfinished() {
        for (id in files.dirs(WALLETS)) {
            if (folderKind(id) != Folder.EMPTY) continue
            files.deleteTree(walletDir(id))
            runCatching { dropKeys(id) }
        }
    }

    /**
     * Run at start, after [sweepUnfinished]: puts the record and the folder of each wallet back in step after a move that
     * did not finish (a crash, a Keystore or file fault). A level 1 record with no seed in its folder is level 2 (the user
     * proved the words before the seed went). A level 2 or 3 record never keeps a seed-shaped file, a stranded temp copy or
     * the seed's Keystore key, and a level 1 or 2 record keeps no `signer.json`: the move that wrote them did not finish.
     */
    fun reconcileLevels() { synchronized(attempts) { reconcileLevels(list(fresh = true).wallets) } }

    /**
     * The same repair over the wallets of a list the caller already read. The list may be older than the lock this
     * takes (a move to another level can land in between), so each record is read again under the lock and the repair
     * acts on what is stored now. True when a record was rewritten, so that list is stale; also true when the repair
     * wrote and then failed on a later step.
     */
    fun reconcileLevels(wallets: List<WalletMeta>): Boolean = synchronized(attempts) {
        var rewritten = false
        for (listed in wallets) {
            try {
                val raw = files.read(metaPath(listed.id)) ?: continue
                val m = readMeta(listed.id, raw, false)
                reconcile(m) { rewritten = true }
            } catch (e: Exception) {
                log("reconcile of a wallet did not finish (${e.javaClass.simpleName})")
            }
        }
        rewritten
    }

    private fun reconcile(m: WalletMeta, onRewrite: () -> Unit) {
        val id = m.id
        val dir = walletDir(id)
        var meta = m
        if (m.level == ColdLevel.ONE && !m.watchOnly) {
            // only a proven absence counts: a read that merely failed never turns a level 1 wallet into level 2 and never costs its seed
            val listing = files.allNames(dir)
            // any name that starts with "seed" (a temp copy included) means "cannot tell": the wallet is left exactly as it is
            val gone = listing != null && files.provenAbsent(seedPath(id)) && listing.none { it.startsWith("seed") } &&
                files.provenAbsent("${walletDir(id)}/${SeedPresence.PRIMARY}${SeedPresence.TEMP_SUFFIX}") &&
                SeedPresence.classify(listing, null) == SeedPresence.Verdict.ABSENT
            if (gone) {
                val key = guarded { keys.get(walletAlias(id)) } ?: return
                meta = relevel(m, ColdLevel.TWO, false, m.wordCount, m.uses25thWord)
                files.write(metaPath(id), sealMeta(meta, key))
                onRewrite()
                log("a level 1 record without its seed was set to level 2")
            }
        }
        if (meta.level != ColdLevel.ONE || meta.watchOnly) {
            if (!seedGone(id)) log("a seed file left under a level 2 or 3 record could not be removed")
            guarded { keys.delete(seedAlias(id)) }
        }
        if (meta.level != ColdLevel.THREE && files.read(signerPath(id)) != null) dropSigner(id)
    }

    private fun dropSigner(id: String) {
        try {
            files.deleteFile(signerPath(id))
        } catch (e: Exception) {
            log("the signer file of a wallet could not be removed (${e.javaClass.simpleName})")
        }
    }

    /** Deletes one key. A failure is logged and never thrown, so the next key is still tried. True when the key is gone. */
    private fun dropKey(alias: String): Boolean = try {
        keys.delete(alias)
        true
    } catch (e: Exception) {
        log("a Keystore key could not be deleted (${e.javaClass.simpleName})")
        false
    }

    /** Every key of one wallet, each on its own: a key that fails to delete does not stop the other. Returns the aliases that are left. */
    private fun dropKeys(id: String): List<String> = listOf(seedAlias(id), walletAlias(id)).filterNot(::dropKey)

    /** What a key left behind by an erase was for. */
    enum class KeyRole { WORDS, RECORD }

    /** The keys of the one wallet the last [erase] could not delete. Only this wallet's own two aliases are ever in it. */
    private class PendingKeys(val id: String, val aliases: MutableList<String>)

    private var pendingKeys: PendingKeys? = null

    /** What the shared keys (lock, seal, throttle) left behind in the last full reset. Reported once; never retried. */
    private var resetKeysLeft = false

    /** The keys the last erase could not delete, as what they were for. */
    fun undeletedKeys(): List<KeyRole> = synchronized(attempts) { pendingKeys?.aliases.orEmpty().map(::roleOf) }

    private fun roleOf(alias: String): KeyRole =
        if (alias.endsWith(SEED_ALIAS_SUFFIX)) KeyRole.WORDS else KeyRole.RECORD

    /**
     * Tries again only the keys the last erase left, and only while the wallet they belong to is still gone. Never touches
     * the lock, seal or throttle keys. Returns the ones that are still there.
     */
    fun retryKeyDeletes(): List<KeyRole> = synchronized(attempts) {
        val p = pendingKeys ?: return emptyList()
        if (p.id in files.dirs(WALLETS)) {
            pendingKeys = null
            return emptyList()
        }
        val own = setOf(seedAlias(p.id), walletAlias(p.id))
        p.aliases.retainAll(own)
        p.aliases.removeAll { dropKey(it) }
        if (p.aliases.isEmpty()) pendingKeys = null
        undeletedKeys()
    }

    /** The erase screen is closed: nothing is kept to retry. */
    fun forgetUndeletedKeys() = synchronized(attempts) { pendingKeys = null }

    /** True once if the shared keys could not be deleted by the last full reset. */
    fun takeResetKeysLeft(): Boolean = synchronized(attempts) { resetKeysLeft.also { resetKeysLeft = false } }

    /** Level 1: the words go into the vault. Needs the typed PIN or password. Refused on Android before 11. */
    fun addWithSeed(id: String, words: String, passphrase: String, name: String, secret: String): VaultOutcome<WalletMeta> {
        if (!LevelGate.allows(ColdLevel.ONE, sdk)) return VaultOutcome.Refused(Refusal.NEEDS_NEWER_ANDROID)
        cleanName(name) ?: return VaultOutcome.Refused(Refusal.BAD_NAME)
        val normalized = normalize(words) ?: return VaultOutcome.Refused(Refusal.BAD_WORDS)
        val account = Keygen.account(normalized, passphrase)
        if (isDuplicate(account.pubKey)) return VaultOutcome.Refused(Refusal.DUPLICATE)
        val meta = metaFor(id, name, ColdLevel.ONE, false, account, normalized.split(" ").size, passphrase.isNotEmpty())
        return withLockKey(secret) { lk ->
            val kind = readLock()?.kind ?: return@withLockKey VaultOutcome.Refused(Refusal.NO_LOCK)
            if (!LockRules.meets(kind, secret)) return@withLockKey VaultOutcome.Refused(Refusal.LOCK_TOO_WEAK_FOR_KEYS)
            synchronized(addLock) {
                if (walletCount() >= WalletLimit.MAX) return@withLockKey VaultOutcome.Refused(Refusal.WALLET_LIMIT)
                if (folderTaken(id)) return@withLockKey VaultOutcome.Refused(Refusal.DUPLICATE)
                val (key, seedKey) = try {
                    guarded { keys.create(walletAlias(id)) to keys.create(seedAlias(id)) }
                } catch (e: StoreFault) {
                    runCatching { dropKeys(id) }
                    return@withLockKey VaultOutcome.Refused(if (e.permanent) Refusal.KEY_UNAVAILABLE else Refusal.KEYSTORE_BUSY)
                }
                try {
                    writeSeed(id, normalized, lk, seedKey)
                    files.write(metaPath(id), sealMeta(meta, key))
                } catch (e: Exception) {
                    files.deleteTree(walletDir(id))
                    dropKeys(id)
                    throw e
                }
                VaultOutcome.Done(meta)
            }
        }
    }

    /** The seed is wrapped under its own Keystore key, so that deleting that key is what erases it. */
    private fun writeSeed(id: String, normalized: String, lk: ByteArray, seedKey: SecretKey) {
        val sealed = SeedEnvelope.seal(normalized, Hex.encode(lk))
        val (iv, ct) = kwrap(seedKey, sealed.pwBlob)
        sealed.pwBlob.fill(0)
        files.write(seedPath(id), encodeSeed(sealed, iv, ct, WRAP_OWN))
    }

    // ── changing the cold level (no coin moves, the xpub never changes) ─────────────────────────

    private fun <T> storeFaults(call: () -> VaultOutcome<T>): VaultOutcome<T> = try {
        call()
    } catch (e: StoreFault) {
        VaultOutcome.Refused(if (e.permanent) Refusal.KEY_UNAVAILABLE else Refusal.KEYSTORE_BUSY)
    }

    private fun metaToChange(id: String): VaultOutcome<WalletMeta> = metaOrRefusal(id)

    /** The record of [id] when it passes [test], else the refusal. Each move reads it again inside the lock. */
    private fun metaChecked(id: String, test: (WalletMeta) -> Refusal?): VaultOutcome<WalletMeta> {
        val meta = when (val m = metaToChange(id)) { is VaultOutcome.Done -> m.value; else -> return VaultOutcome.Refused(refusalOf(m)) }
        test(meta)?.let { return VaultOutcome.Refused(it) }
        return VaultOutcome.Done(meta)
    }

    private fun levelOneOnly(m: WalletMeta): Refusal? = if (m.level != ColdLevel.ONE || m.watchOnly) Refusal.NOT_LEVEL_ONE else null

    /** Level 2, or a level 3 wallet enrolled with a signer; never level 1 and never a wallet kept only for watching. */
    private fun raisable(m: WalletMeta): Refusal? = when {
        m.level == ColdLevel.ONE -> Refusal.NOT_THIS_LEVEL
        m.level == ColdLevel.THREE -> if (signerOf(m.id) == null) Refusal.NOT_THIS_LEVEL else null
        m.watchOnly -> Refusal.NOT_THIS_LEVEL
        else -> null
    }

    private fun pairable(m: WalletMeta): Refusal? = if (m.level == ColdLevel.THREE || m.watchOnly) Refusal.NOT_THIS_LEVEL else null

    /** A level 3 record: one enrolled with a signer, or a plain watch-only wallet (a restore of an old backup file's level 2 record). */
    private fun levelThreeWatch(m: WalletMeta): Refusal? = if (m.level != ColdLevel.THREE || !m.watchOnly) Refusal.NOT_THIS_LEVEL else null

    private fun typedWordsFault(meta: WalletMeta, words: String, passphrase: String): Refusal? {
        val normalized = normalize(words) ?: return Refusal.BAD_WORDS
        return if (sameXpub(Keygen.account(normalized, passphrase), meta)) null else Refusal.WORDS_DO_NOT_MATCH
    }

    /** The account key and its chain code both match the record's xpub: a doctored chain code is not this wallet. */
    private fun sameXpub(account: Bip32, meta: WalletMeta): Boolean {
        val stored = parseAccountXpub(meta.xpub) ?: return false
        return MessageDigest.isEqual(account.pubKey, meta.accountPub) && MessageDigest.isEqual(account.pubKey, stored.pubKey) &&
            MessageDigest.isEqual(account.chainCode, stored.chainCode)
    }

    private fun relevel(meta: WalletMeta, level: ColdLevel, watch: Boolean, words: Int, bit25: Boolean, move: Boolean = meta.movePending) =
        WalletMeta(meta.id, meta.name, level, watch, meta.xpub, meta.accountPub, words, bit25, meta.createdMillis, move)

    /** The sealed `wallet.json` for [meta], made before anything is deleted so that only one atomic write is left after. */
    private fun sealedFor(meta: WalletMeta): ByteArray {
        val key = guarded { keys.get(walletAlias(meta.id)) } ?: throw StoreFault(true)
        return sealMeta(meta, key)
    }

    /**
     * Removes every seed-shaped file of the wallet (and a stranded temp copy), then reads the folder back. True only when
     * no seed file is left. Safe to run on a wallet that has none.
     */
    private fun seedGone(id: String): Boolean {
        val dir = walletDir(id)
        return try {
            val named = files.names(dir).filter { it.startsWith("seed") }
            for (n in (named + SeedPresence.PRIMARY + (SeedPresence.PRIMARY + SeedPresence.TEMP_SUFFIX)).distinct()) files.deleteFile("$dir/$n")
            files.read(seedPath(id)) == null && !SeedPresence.seedIsPresent(files.names(dir), null)
        } catch (e: Exception) {
            false
        }
    }

    /** The real erase of a level 1 seed: the Keystore key that wraps it. Run after the file's deletion is read back. */
    private fun dropSeedKey(id: String) {
        guarded { keys.delete(seedAlias(id)) }
    }

    /** Best effort after a raise that failed: the seed file, its temp copy and its key. A failure is logged and start-up repeats it. */
    private fun cleanUpSeed(id: String) {
        for (n in listOf(SeedPresence.PRIMARY, SeedPresence.PRIMARY + SeedPresence.TEMP_SUFFIX)) {
            try {
                files.deleteFile("${walletDir(id)}/$n")
            } catch (e: Exception) {
                log("clean-up of a seed file failed (${e.javaClass.simpleName})")
            }
        }
        try {
            keys.delete(seedAlias(id))
        } catch (e: Exception) {
            log("clean-up of a seed key failed (${e.javaClass.simpleName})")
        }
    }

    /**
     * Level 1 to level 2. The typed words (and 25th word) must give this wallet's account key. The new record is sealed
     * first; then the stored seed goes and its deletion is read back; then the seed's Keystore key goes (the real erase);
     * only then is the one atomic write made. A fault at any point leaves a state [reconcileLevels] repairs. Needs the typed secret.
     */
    fun lowerToLevelTwo(id: String, words: String, passphrase: String, secret: String): VaultOutcome<WalletMeta> {
        val first = metaChecked(id) { levelOneOnly(it) }
        if (first !is VaultOutcome.Done) return VaultOutcome.Refused(refusalOf(first))
        typedWordsFault(first.value, words, passphrase)?.let { return VaultOutcome.Refused(it) }
        val normalized = normalize(words)!!
        return withLockKey(secret) {
            val meta = when (val m = metaChecked(id) { levelOneOnly(it) }) { is VaultOutcome.Done -> m.value; else -> return@withLockKey VaultOutcome.Refused(refusalOf(m)) }
            storeFaults {
                val next = relevel(meta, ColdLevel.TWO, false, normalized.split(" ").size, passphrase.isNotEmpty())
                val sealed = sealedFor(next)
                if (!seedGone(id)) return@storeFaults VaultOutcome.Refused(Refusal.DELETION_NOT_VERIFIED)
                dropSeedKey(id)
                files.write(metaPath(id), sealed)
                VaultOutcome.Done(next)
            }
        }
    }

    /**
     * Level 2 or an enrolled level 3 to level 1, on Android 11 and newer only. The typed words must give this wallet's
     * account key; they are stored under the lock, which must meet the level 1 floor ([Refusal.LOCK_TOO_WEAK_FOR_KEYS]
     * otherwise, and nothing is written). The word count and the 25th-word bit of the record are the proven ones.
     */
    fun raiseToLevelOne(id: String, words: String, passphrase: String, secret: String): VaultOutcome<WalletMeta> {
        if (!LevelGate.allows(ColdLevel.ONE, sdk)) return VaultOutcome.Refused(Refusal.NEEDS_NEWER_ANDROID)
        val first = metaChecked(id) { raisable(it) }
        if (first !is VaultOutcome.Done) return VaultOutcome.Refused(refusalOf(first))
        typedWordsFault(first.value, words, passphrase)?.let { return VaultOutcome.Refused(it) }
        val normalized = normalize(words)!!
        return withLockKey(secret) { lk ->
            val meta = when (val m = metaChecked(id) { raisable(it) }) { is VaultOutcome.Done -> m.value; else -> return@withLockKey VaultOutcome.Refused(refusalOf(m)) }
            val kind = readLock()?.kind ?: return@withLockKey VaultOutcome.Refused(Refusal.NO_LOCK)
            if (!LockRules.meets(kind, secret)) return@withLockKey VaultOutcome.Refused(Refusal.LOCK_TOO_WEAK_FOR_KEYS)
            storeFaults {
                val next = relevel(meta, ColdLevel.ONE, false, normalized.split(" ").size, passphrase.isNotEmpty())
                val sealed = sealedFor(next)
                val seedKey = guarded { keys.delete(seedAlias(id)); keys.create(seedAlias(id)) }
                try {
                    writeSeed(id, normalized, lk, seedKey)
                    files.write(metaPath(id), sealed)
                } catch (e: Exception) {
                    cleanUpSeed(id)
                    throw e
                }
                dropSigner(id)
                VaultOutcome.Done(next)
            }
        }
    }

    /**
     * Level 3 (with a signer, or a plain watch-only wallet) to level 2: the phone already holds only the xpub. An enrolled
     * signer proved the words at pairing; a plain watch-only wallet has no such proof, so [words] (and [passphrase]) must
     * give the stored xpub, key and chain code, and the word count and 25th-word bit are the typed ones.
     */
    fun lowerSignerToLevelTwo(id: String, wordCount: Int, uses25thWord: Boolean, secret: String, words: String? = null, passphrase: String = ""): VaultOutcome<WalletMeta> {
        if (words == null && wordCount !in WORD_COUNTS) return VaultOutcome.Refused(Refusal.BAD_WORD_COUNT)
        val first = metaChecked(id) { levelThreeWatch(it) }
        if (first !is VaultOutcome.Done) return VaultOutcome.Refused(refusalOf(first))
        val typed = if (words != null) {
            typedWordsFault(first.value, words, passphrase)?.let { return VaultOutcome.Refused(it) }
            normalize(words)!!
        } else null
        return withLockKey(secret) {
            val meta = when (val m = metaChecked(id) { levelThreeWatch(it) }) { is VaultOutcome.Done -> m.value; else -> return@withLockKey VaultOutcome.Refused(refusalOf(m)) }
            val needsWords = files.read(signerPath(id)) == null
            if (needsWords && typed == null) return@withLockKey VaultOutcome.Refused(Refusal.BAD_WORDS)
            if (!needsWords && wordCount !in WORD_COUNTS) return@withLockKey VaultOutcome.Refused(Refusal.BAD_WORD_COUNT)
            storeFaults {
                val next = if (needsWords) relevel(meta, ColdLevel.TWO, false, typed!!.split(" ").size, passphrase.isNotEmpty())
                else relevel(meta, ColdLevel.TWO, false, wordCount, uses25thWord)
                val sealed = sealedFor(next)
                if (!seedGone(id)) return@storeFaults VaultOutcome.Refused(Refusal.DELETION_NOT_VERIFIED)
                dropSeedKey(id)
                files.write(metaPath(id), sealed)
                if (files.read(signerPath(id)) != null) dropSigner(id)
                VaultOutcome.Done(next)
            }
        }
    }

    /**
     * Level 1 or 2 to level 3 with the same words. The signer must prove it holds them: [proof] is the key check of the
     * pairing (a signature by the key at m/0/0 of this wallet's own xpub over this phone's challenge) and is verified here,
     * and the xpub the signer was paired with must equal this wallet's. A level 1 wallet's seed and its key go (deleted and
     * read back) before the signer and the new record are written; both are sealed first.
     */
    fun pairToSigner(id: String, pairedXpub: String, signer: SignerEnrolment, proof: KeyCheckProof, secret: String): VaultOutcome<WalletMeta> {
        val first = metaChecked(id) { pairable(it) }
        if (first !is VaultOutcome.Done) return VaultOutcome.Refused(refusalOf(first))
        val node = parseAccountXpub(pairedXpub) ?: return VaultOutcome.Refused(Refusal.BAD_XPUB)
        if (!MessageDigest.isEqual(node.pubKey, first.value.accountPub)) return VaultOutcome.Refused(Refusal.WRONG_XPUB)
        if (!SignerWire.isKeyCheckChallenge(proof.challenge)) return VaultOutcome.Refused(Refusal.SIGNER_NOT_PROVEN)
        try {
            SignerWire.checkKeyCheck(proof.response, proof.challenge, first.value.xpub)
        } catch (e: Exception) {
            return VaultOutcome.Refused(Refusal.SIGNER_NOT_PROVEN)
        }
        return withLockKey(secret) {
            val meta = when (val m = metaChecked(id) { pairable(it) }) { is VaultOutcome.Done -> m.value; else -> return@withLockKey VaultOutcome.Refused(refusalOf(m)) }
            storeFaults {
                val key = guarded { keys.get(walletAlias(id)) } ?: throw StoreFault(true)
                val next = relevel(meta, ColdLevel.THREE, true, 0, false)
                val signerBytes = sealSigner(id, signer, key)
                val sealed = sealMeta(next, key)
                if (!seedGone(id)) return@storeFaults VaultOutcome.Refused(Refusal.DELETION_NOT_VERIFIED)
                dropSeedKey(id)
                files.write(signerPath(id), signerBytes)
                files.write(metaPath(id), sealed)
                VaultOutcome.Done(next)
            }
        }
    }

    /** The coins of a level 1 or 2 wallet are being moved to a fresh level 3 wallet: the old one is kept, with a banner, until they arrive. */
    fun markMovePending(id: String): VaultOutcome<WalletMeta> {
        val meta = when (val m = metaChecked(id) { if (it.level == ColdLevel.THREE || it.watchOnly) Refusal.NOT_THIS_LEVEL else null }) {
            is VaultOutcome.Done -> m.value
            else -> return VaultOutcome.Refused(refusalOf(m))
        }
        if (meta.movePending) return VaultOutcome.Done(meta)
        return storeFaults {
            val next = relevel(meta, meta.level, false, meta.wordCount, meta.uses25thWord, move = true)
            files.write(metaPath(id), sealedFor(next))
            VaultOutcome.Done(next)
        }
    }

    /**
     * After the move has confirmed: the old wallet is kept for watching only. A level 1 wallet's seed and its key go first
     * (the same verified deletion as a colder move); the typed secret is needed. The caller checks that the proven balance is 0.
     */
    fun finishMove(id: String, secret: String): VaultOutcome<WalletMeta> {
        val test = { m: WalletMeta -> if (!m.movePending || m.level == ColdLevel.THREE || m.watchOnly) Refusal.NOT_THIS_LEVEL else null }
        val first = metaChecked(id, test)
        if (first !is VaultOutcome.Done) return VaultOutcome.Refused(refusalOf(first))
        return withLockKey(secret) {
            val meta = when (val m = metaChecked(id, test)) { is VaultOutcome.Done -> m.value; else -> return@withLockKey VaultOutcome.Refused(refusalOf(m)) }
            storeFaults {
                val next = relevel(meta, meta.level, true, meta.wordCount, meta.uses25thWord, move = false)
                val sealed = sealedFor(next)
                if (meta.level == ColdLevel.ONE) {
                    if (!seedGone(id)) return@storeFaults VaultOutcome.Refused(Refusal.DELETION_NOT_VERIFIED)
                    dropSeedKey(id)
                }
                files.write(metaPath(id), sealed)
                VaultOutcome.Done(next)
            }
        }
    }

    /** The user gives up the move: the record loses "move pending" and nothing else changes. Needs the typed secret. */
    fun cancelMove(id: String, secret: String): VaultOutcome<WalletMeta> {
        val test = { m: WalletMeta -> if (!m.movePending || m.level == ColdLevel.THREE || m.watchOnly) Refusal.NOT_THIS_LEVEL else null }
        val first = metaChecked(id, test)
        if (first !is VaultOutcome.Done) return VaultOutcome.Refused(refusalOf(first))
        return withLockKey(secret) {
            val meta = when (val m = metaChecked(id, test)) { is VaultOutcome.Done -> m.value; else -> return@withLockKey VaultOutcome.Refused(refusalOf(m)) }
            storeFaults {
                val next = relevel(meta, meta.level, false, meta.wordCount, meta.uses25thWord, move = false)
                files.write(metaPath(id), sealedFor(next))
                VaultOutcome.Done(next)
            }
        }
    }

    /**
     * A level 2 wallet whose words were just typed for a paper spend and gave the wallet's account key: the word count and
     * the 25th-word bit they showed are written to the record. Needs no secret; the caller proved the words.
     */
    fun correctWordShape(id: String, wordCount: Int, uses25thWord: Boolean): VaultOutcome<WalletMeta> {
        if (wordCount !in WORD_COUNTS) return VaultOutcome.Refused(Refusal.BAD_WORD_COUNT)
        val meta = when (val m = metaChecked(id) { if (it.level != ColdLevel.TWO || it.watchOnly) Refusal.NOT_THIS_LEVEL else null }) {
            is VaultOutcome.Done -> m.value
            else -> return VaultOutcome.Refused(refusalOf(m))
        }
        if (meta.wordCount == wordCount && meta.uses25thWord == uses25thWord) return VaultOutcome.Done(meta)
        return storeFaults {
            val next = relevel(meta, meta.level, false, wordCount, uses25thWord)
            files.write(metaPath(id), sealedFor(next))
            VaultOutcome.Done(next)
        }
    }

    /** Level 2: the words are checked, the account key made, and the words are dropped. No secret is needed. */
    fun addWithoutSeed(id: String, words: String, passphrase: String, name: String): VaultOutcome<WalletMeta> {
        cleanName(name) ?: return VaultOutcome.Refused(Refusal.BAD_NAME)
        val normalized = normalize(words) ?: return VaultOutcome.Refused(Refusal.BAD_WORDS)
        val account = Keygen.account(normalized, passphrase)
        val meta = metaFor(id, name, ColdLevel.TWO, false, account, normalized.split(" ").size, passphrase.isNotEmpty())
        return addMetaOnly(meta)
    }

    /**
     * Level 2 without words: the vault keeps the account xpub, the seal inputs and the name, and nothing else. The
     * words were wiped by the caller before this is reached, so no word, seed or key can be passed in.
     */
    fun addLevelTwo(id: String, xpub: String, wordCount: Int, uses25thWord: Boolean, name: String): VaultOutcome<WalletMeta> {
        cleanName(name) ?: return VaultOutcome.Refused(Refusal.BAD_NAME)
        val node = parseAccountXpub(xpub) ?: return VaultOutcome.Refused(Refusal.BAD_XPUB)
        val meta = WalletMeta(id, name.trim(), ColdLevel.TWO, false, node.xpub(), node.pubKey, wordCount, uses25thWord, clock())
        return addMetaOnly(meta)
    }

    /** Level 3 and watch-only: an account xpub, nothing secret. Allowed on every Android version. */
    fun addWatch(id: String, xpub: String, name: String): VaultOutcome<WalletMeta> {
        cleanName(name) ?: return VaultOutcome.Refused(Refusal.BAD_NAME)
        val node = parseAccountXpub(xpub) ?: return VaultOutcome.Refused(Refusal.BAD_XPUB)
        val meta = WalletMeta(id, name.trim(), ColdLevel.THREE, true, node.xpub(), node.pubKey, 0, false, clock())
        return addMetaOnly(meta)
    }

    /**
     * Level 3 enrolled with an offline signer: the watch-only record of [addWatch] and, written first so a crash leaves
     * an unfinished folder that start-up sweeps, the sealed enrolment. No key, word or seed can be passed in.
     */
    fun addSigner(id: String, xpub: String, name: String, signer: SignerEnrolment): VaultOutcome<WalletMeta> {
        cleanName(name) ?: return VaultOutcome.Refused(Refusal.BAD_NAME)
        val node = parseAccountXpub(xpub) ?: return VaultOutcome.Refused(Refusal.BAD_XPUB)
        val meta = WalletMeta(id, name.trim(), ColdLevel.THREE, true, node.xpub(), node.pubKey, 0, false, clock())
        return addMetaOnly(meta) { key -> files.write(signerPath(id), sealSigner(id, signer, key)) }
    }

    /** The signer a level 3 wallet was enrolled with, or null for a wallet with none (or one this build cannot read). */
    fun signerOf(id: String): SignerEnrolment? {
        val raw = files.read(signerPath(id)) ?: return null
        return try {
            val env = JsonReader.parseObject(String(raw, Charsets.UTF_8), MAX_FILE_CHARS)
            if (SealedFile.kindOf(false, env.intOrNull("v")) != SealedFile.Kind.SEALED || env.str("alg") != SealedFile.ALGORITHM) return null
            val key = guarded { keys.get(walletAlias(id)) } ?: return null
            val sealed = SealedFile.Sealed(Base64Std.decode(env.str("iv")), Base64Std.decode(env.str("ct")))
            val m = JsonReader.parseObject(String(guarded { SealedFile.open(key, signerSealedName(id), sealed) }, Charsets.UTF_8), MAX_FILE_CHARS)
            if (StoredFormat.classify(m.intOrNull("v"), SIGNER_VERSION) != StoredFormat.Verdict.USABLE) return null
            SignerEnrolment(m.str("instance"), m.str("account_ref"), m.str("device"), m.str("label"), m.str("name"))
        } catch (e: Exception) {
            null
        }
    }

    private fun sealSigner(id: String, s: SignerEnrolment, key: SecretKey): ByteArray {
        val inner = JsonWriter.write(
            linkedMapOf(
                "v" to SIGNER_VERSION, "instance" to s.instance, "account_ref" to s.accountRef, "device" to s.device,
                "label" to s.label, "name" to s.name,
            ),
        )
        val sealed = SealedFile.seal(key, signerSealedName(id), inner.toByteArray(Charsets.UTF_8))
        return JsonWriter.write(
            linkedMapOf("v" to SealedFile.VERSION, "alg" to SealedFile.ALGORITHM, "iv" to Base64Std.encode(sealed.iv), "ct" to Base64Std.encode(sealed.ct)),
        ).toByteArray(Charsets.UTF_8)
    }

    private fun addMetaOnly(meta: WalletMeta, beforeMeta: ((SecretKey) -> Unit)? = null): VaultOutcome<WalletMeta> {
        if (isDuplicate(meta.accountPub)) return VaultOutcome.Refused(Refusal.DUPLICATE)
        return synchronized(addLock) {
            if (walletCount() >= WalletLimit.MAX) return@synchronized VaultOutcome.Refused(Refusal.WALLET_LIMIT)
            if (folderTaken(meta.id)) return@synchronized VaultOutcome.Refused(Refusal.DUPLICATE)
            val key = try { guarded { keys.create(walletAlias(meta.id)) } } catch (e: StoreFault) {
                return@synchronized VaultOutcome.Refused(if (e.permanent) Refusal.KEY_UNAVAILABLE else Refusal.KEYSTORE_BUSY)
            }
            try {
                beforeMeta?.invoke(key)
                files.write(metaPath(meta.id), sealMeta(meta, key))
            } catch (e: Exception) {
                files.deleteTree(walletDir(meta.id))
                keys.delete(walletAlias(meta.id))
                throw e
            }
            VaultOutcome.Done(meta)
        }
    }

    fun rename(id: String, name: String): VaultOutcome<WalletMeta> {
        val clean = cleanName(name) ?: return VaultOutcome.Refused(Refusal.BAD_NAME)
        val old = meta(id, fresh = true) ?: return VaultOutcome.Refused(Refusal.NOT_FOUND)
        val key = try { guarded { keys.get(walletAlias(id)) } } catch (e: StoreFault) {
            return VaultOutcome.Refused(if (e.permanent) Refusal.KEY_UNAVAILABLE else Refusal.KEYSTORE_BUSY)
        } ?: return VaultOutcome.Refused(Refusal.KEY_UNAVAILABLE)
        val next = WalletMeta(old.id, clean, old.level, old.watchOnly, old.xpub, old.accountPub, old.wordCount, old.uses25thWord, old.createdMillis, old.movePending)
        files.write(metaPath(id), sealMeta(next, key))
        return VaultOutcome.Done(next)
    }

    /**
     * Needs the typed PIN or password. Removes this wallet's folder and key; no other wallet is touched. This also
     * removes a wallet that cannot be read. Deleting the Keystore key is the real erase: overwriting a file on flash
     * does not reach the old blocks.
     */
    fun erase(id: String, secret: String, onAccepted: () -> Unit = {}): VaultOutcome<Unit> {
        if (id !in files.dirs(WALLETS)) return VaultOutcome.Refused(Refusal.NOT_FOUND)
        synchronized(attempts) { pendingKeys = null }
        return withLockKey(secret) {
            // the typed secret is right: only now does anything that depends on the wallet stop
            onAccepted()
            dropCached(id)
            files.deleteTree(walletDir(id))
            files.deleteTree(scanDir(id))
            files.deleteTree(frozenDir(id))
            val left = dropKeys(id)
            synchronized(attempts) { pendingKeys = if (left.isEmpty()) null else PendingKeys(id, left.toMutableList()) }
            if (currentId() == id) setCurrentId(null)
            VaultOutcome.Done(Unit)
        }
    }

    /** Counts what the lock looks like at an app start, for the two-starts rule of [unreadable]. Called once per start. */
    fun observeStart() { observeStart(null, true) }

    /**
     * [scan] is the fresh list of this start, when the caller has one, so the wallets are not opened again. [count] is
     * false for a look that is not a new run of the app (a Retry, or Back and open again in the same process): it may
     * still clear what a good read ends, but it never adds to a busy streak or to the lost-lock note.
     */
    fun observeStart(scan: ListResult?, count: Boolean) = synchronized(attempts) {
        when (rawLockHealth()) {
            LockHealth.KEYSTORE_BUSY -> if (count && !lockLookFailed) busy.note()
            LockHealth.OK, LockHealth.NONE -> busy.clear()
            else -> Unit
        }
        if (rawLockHealth() == LockHealth.OK) {
            if (allBusy(scan ?: list(fresh = true))) { if (count) walletBusy.note() } else walletBusy.clear()
        }
        val lost = lockUnreadable() == Unreadable.LOCK_LOST
        val health = if (lost) null else lockHealth()
        if (lost) {
            if (count) ProcessStarts.lostVerdict = lockLost.observe(true)
            else ProcessStarts.lostVerdict?.let { lockLost.adopt(it) }
        } else if (health == LockHealth.OK || health == LockHealth.NONE) {
            lockLost.observe(false)
            ProcessStarts.lostVerdict = null
        }
        Unit
    }

    private fun lockUnreadable(): Unreadable = when (lockHealth()) {
        LockHealth.CANNOT_OPEN -> Unreadable.LOCK_LOST
        LockHealth.NONE -> if (files.dirs(WALLETS).any { folderKind(it) != Folder.EMPTY }) Unreadable.LOCK_LOST else Unreadable.NONE
        else -> Unreadable.NONE
    }

    /**
     * What cannot be opened at all, if anything, so the app can offer to erase it and restore from the words. A lost
     * lock is [Unreadable.LOCK_LOST] only once [observeStart] has seen it on two separate starts; before that it is
     * [Unreadable.LOCK_RETRY], which offers no erase.
     */
    fun unreadable(): Unreadable = unreadable(null)

    /** [scan] is the fresh list of this start when the caller has one; without it the wallets are opened fresh here. */
    fun unreadable(scan: ListResult?): Unreadable = synchronized(attempts) {
        when (lockHealth()) {
            LockHealth.CANNOT_OPEN -> gated()
            LockHealth.NONE -> if (files.dirs(WALLETS).any { folderKind(it) != Folder.EMPTY }) gated() else Unreadable.NONE
            LockHealth.NEWER_FORMAT, LockHealth.KEYSTORE_BUSY -> Unreadable.NONE
            LockHealth.OK -> {
                val l = scan ?: list(fresh = true)
                if (l.wallets.isEmpty() && l.damaged.any { it.reason == DamageReason.UNREADABLE }) Unreadable.WALLETS_DAMAGED
                else if (allBusy(l) && walletBusy.exhausted) Unreadable.WALLETS_DAMAGED
                else Unreadable.NONE
            }
        }
    }

    private fun gated() = if (ProcessStarts.lostVerdict == LockLostVerdict.LOST) Unreadable.LOCK_LOST else Unreadable.LOCK_RETRY

    /**
     * Starts again from the words when the vault cannot be opened ([unreadable]). A lost lock needs no secret, because
     * none can be checked; damaged wallets under a lock that reads need the typed secret. A vault that reads fine is
     * refused, so this is never a way round the PIN. Nothing is erased on a wrong secret.
     */
    fun eraseUnreadable(secret: String?): VaultOutcome<Unit> = synchronized(attempts) {
        when (unreadable()) {
            Unreadable.NONE, Unreadable.LOCK_RETRY -> VaultOutcome.Refused(Refusal.NOT_DAMAGED)
            Unreadable.LOCK_LOST -> {
                for (id in files.dirs(WALLETS)) runCatching { dropKeys(id) }
                files.deleteTree(WALLETS)
                files.deleteTree(LedgerStore.DIR)
                files.deleteTree(VaultFrozenCoins.DIR)
                files.deleteTree(LOCK_FILE)
                files.deleteTree(CURRENT_FILE)
                files.deleteTree(FiatRecord.FILE)
                for (rec in listOf(DeviceSeal.ADDRESS_BOOK, DeviceSeal.TX_NOTES)) {
                    files.deleteFile(rec.name)
                    val dir = rec.name.substringBeforeLast('/', "")
                    val prefix = rec.name.substringAfterLast('/') + ".unreadable-"
                    for (n in files.names(dir)) if (n.startsWith(prefix)) files.deleteFile("$dir/$n")
                }
                pendingKeys = null
                forgetCache()
                // No lock and no wallet exist here, so a second try inside this one reset cannot hit a live key.
                // map runs every delete (no short circuit); each key gets a second try inside this one reset.
                val results = listOf(LOCK_MAC_ALIAS, DeviceSeal.ALIAS, DeviceSeal.THROTTLE_ALIAS).map { dropKey(it) || dropKey(it) }
                resetKeysLeft = results.any { !it }
                lockLost.reset()
                ProcessStarts.lostVerdict = null
                busy.clear()
                throttle.recordSuccess()
                VaultOutcome.Done(Unit)
            }
            Unreadable.WALLETS_DAMAGED -> withLockKey(secret.orEmpty()) {
                val scanned = list(fresh = true)
                val busyGone = allBusy(scanned) && walletBusy.exhausted
                for (d in scanned.damaged.filter { it.reason == DamageReason.UNREADABLE || busyGone }) {
                    files.deleteTree(walletDir(d.id))
                    files.deleteTree(scanDir(d.id))
                    files.deleteTree(frozenDir(d.id))
                    runCatching { dropKeys(d.id) }
                }
                setCurrentId(null)
                walletBusy.clear()
                VaultOutcome.Done(Unit)
            }
        }
    }

    /** The words of a level 1 wallet, after the typed PIN or password. */
    fun reveal(id: String, secret: String): VaultOutcome<List<String>> {
        val meta = when (val m = metaOrRefusal(id)) { is VaultOutcome.Done -> m.value; else -> return VaultOutcome.Refused(refusalOf(m)) }
        if (meta.level != ColdLevel.ONE || meta.watchOnly) return VaultOutcome.Refused(Refusal.NOT_LEVEL_ONE)
        return withLockKey(secret) { lk ->
            val words = when (val r = openSeedOrRefuse(id, lk)) {
                is VaultOutcome.Done -> r.value
                else -> return@withLockKey VaultOutcome.Refused(refusalOf(r))
            }
            try {
                VaultOutcome.Done(splitWords(words))
            } finally {
                words.fill('\u0000')
            }
        }
    }

    /**
     * The phrases (single-spaced words) of several level 1 wallets after one check of the typed PIN or password (the
     * backup file). An empty list only checks the secret. The caller wipes every array it is given; when this refuses,
     * the arrays opened so far are already zeroed.
     */
    fun revealMany(ids: List<String>, secret: String): VaultOutcome<Map<String, CharArray>> {
        for (id in ids) {
            val meta = when (val m = metaOrRefusal(id)) { is VaultOutcome.Done -> m.value; else -> return VaultOutcome.Refused(refusalOf(m)) }
            if (meta.level != ColdLevel.ONE || meta.watchOnly) return VaultOutcome.Refused(Refusal.NOT_LEVEL_ONE)
        }
        return withLockKey(secret) { lk ->
            val out = LinkedHashMap<String, CharArray>()
            for (id in ids) {
                when (val r = openSeedOrRefuse(id, lk)) {
                    is VaultOutcome.Done -> out[id] = r.value
                    else -> {
                        out.values.forEach { it.fill('\u0000') }
                        return@withLockKey VaultOutcome.Refused(refusalOf(r))
                    }
                }
            }
            VaultOutcome.Done(out)
        }
    }

    private fun refusalOf(r: VaultOutcome<*>): Refusal = (r as? VaultOutcome.Refused)?.reason ?: Refusal.SEED_UNREADABLE

    /** One record, always asked of the Keystore: every caller goes on to use a secret or to change the wallet. */
    private fun metaOrRefusal(id: String): VaultOutcome<WalletMeta> {
        val raw = files.read(metaPath(id)) ?: return VaultOutcome.Refused(Refusal.NOT_FOUND)
        val reason = try {
            return VaultOutcome.Done(readMeta(id, raw, true))
        } catch (e: Damaged) {
            e.reason
        } catch (e: Exception) {
            DamageReason.UNREADABLE
        }
        dropCached(id)
        return VaultOutcome.Refused(
            when (reason) {
                DamageReason.NEWER_FORMAT -> Refusal.NEWER_FORMAT
                DamageReason.KEYSTORE_BUSY -> Refusal.KEYSTORE_BUSY
                DamageReason.UNREADABLE -> Refusal.KEY_UNAVAILABLE
            },
        )
    }

    /** A wallet's words in a wipeable array (the caller zeroes it), or why not: a lost wallet key is permanent, a Keystore fault is for now. */
    private fun openSeedOrRefuse(id: String, lk: ByteArray): VaultOutcome<CharArray> = try {
        VaultOutcome.Done(openSeedChars(id, lk))
    } catch (e: StoreFault) {
        VaultOutcome.Refused(if (e.permanent) Refusal.SEED_UNREADABLE else Refusal.KEYSTORE_BUSY)
    } catch (e: Damaged) {
        VaultOutcome.Refused(damageRefusal(e.reason))
    } catch (e: Exception) {
        VaultOutcome.Refused(Refusal.SEED_UNREADABLE)
    }

    /**
     * Runs [block] with the private account node, for one signature, then lets it go. The 25th word is asked
     * every time and checked against the account key on file: a typo stops here and nothing is signed.
     */
    fun <T> withAccount(id: String, secret: String, passphrase: String, block: (Bip32) -> T): VaultOutcome<T> =
        withWordsAndAccount(id, secret, passphrase) { _, account -> block(account) }

    /**
     * As [withAccount], with the words too: one check of the typed secret, for the one printed sheet that holds both.
     * The words reach [block] as the single-spaced phrase in a char array that is zeroed when [block] returns, so
     * [block] copies what it keeps. The account key is derived from the array; no String of the phrase is made here
     * (the one transient normalised String inside [Bip39.seed] is the residual, see docs/seed-wipe-s5.md).
     */
    fun <T> withWordsAndAccount(id: String, secret: String, passphrase: String, block: (CharArray, Bip32) -> T): VaultOutcome<T> {
        val meta = when (val m = metaOrRefusal(id)) { is VaultOutcome.Done -> m.value; else -> return VaultOutcome.Refused(refusalOf(m)) }
        if (meta.level != ColdLevel.ONE || meta.watchOnly) return VaultOutcome.Refused(Refusal.NOT_LEVEL_ONE)
        return withLockKey(secret) { lk ->
            val words = when (val r = openSeedOrRefuse(id, lk)) {
                is VaultOutcome.Done -> r.value
                else -> return@withLockKey VaultOutcome.Refused(refusalOf(r))
            }
            val pass = passphrase.toCharArray()
            try {
                val account = Keygen.account(words, pass)
                if (!sameXpub(account, meta)) {
                    return@withLockKey VaultOutcome.Refused(Refusal.WRONG_25TH_WORD)
                }
                VaultOutcome.Done(block(words, account))
            } finally {
                words.fill('\u0000')
                pass.fill('\u0000')
            }
        }
    }

    /** The re-entry gate for a wallet on the phone: do these words (and 25th word) give this wallet's account key? */
    fun wordsMatch(id: String, words: String, passphrase: String): Boolean {
        val meta = meta(id) ?: return false
        val normalized = normalize(words) ?: return false
        return sameXpub(Keygen.account(normalized, passphrase), meta)
    }

    private fun openSeedChars(id: String, lk: ByteArray): CharArray {
        val dir = walletDir(id)
        val raw = files.read(seedPath(id))
        val declared = raw?.let { JsonReader.parseObject(String(it, Charsets.UTF_8), MAX_FILE_CHARS).intOrNull("v") }
        if (declared != null && declared > SeedEnvelope.FORMAT_VERSION) throw Damaged(DamageReason.NEWER_FORMAT, "seed_state.json is from a newer version")
        val usable = declared?.let { SeedEnvelope.isSupportedVersion(it) }
        check(SeedPresence.classify(files.names(dir), usable) == SeedPresence.Verdict.READABLE) { "seed is not readable" }
        val m = JsonReader.parseObject(String(raw!!, Charsets.UTF_8), MAX_FILE_CHARS)
        val alias = when (m.str("wrapKey")) {
            WRAP_OWN -> seedAlias(id)
            else -> throw IllegalStateException("seed is wrapped by a key this build does not know")
        }
        val key = guarded { keys.get(alias) } ?: throw StoreFault(true)
        val pwBlob = guarded { kunwrap(key, Hex.decode(m.str("wrapIv")), Hex.decode(m.str("wrappedDek"))) }
        try {
            return SeedEnvelope.openChars(
                version = m.int("v"),
                seedCt = Hex.decode(m.str("seedCt")),
                seedIv = Hex.decode(m.str("seedIv")),
                pwBlob = pwBlob,
                salt = Hex.decode(m.str("pwSalt")),
                params = SeedPassphraseWrap.Params(m.int("argonMemKiB"), m.int("argonIters"), m.int("argonPar")),
                passphrase = Hex.encode(lk),
            )
        } finally {
            pwBlob.fill(0)
        }
    }

    private fun encodeSeed(s: SeedEnvelope.Sealed, wrapIv: ByteArray, wrapped: ByteArray, wrapKey: String): ByteArray = JsonWriter.write(
        linkedMapOf(
            "v" to s.version,
            "seedCt" to Hex.encode(s.seedCt),
            "seedIv" to Hex.encode(s.seedIv),
            "wrappedDek" to Hex.encode(wrapped),
            "wrapIv" to Hex.encode(wrapIv),
            "pwSalt" to Hex.encode(s.salt),
            "argonMemKiB" to s.params.memoryKiB,
            "argonIters" to s.params.iterations,
            "argonPar" to s.params.parallelism,
            "wrapKey" to wrapKey,
        ),
    ).toByteArray(Charsets.UTF_8)

    private fun metaFor(id: String, name: String, level: ColdLevel, watch: Boolean, account: Bip32, words: Int, bit25: Boolean) =
        WalletMeta(id, name.trim(), level, watch, account.xpub(), account.pubKey, words, bit25, clock())

    private fun sealMeta(m: WalletMeta, key: SecretKey): ByteArray {
        val inner = JsonWriter.write(
            linkedMapOf(
                "v" to META_VERSION,
                "id" to m.id,
                "name" to m.name,
                "level" to m.level.number,
                "watch" to m.watchOnly,
                "xpub" to m.xpub,
                "pub" to Hex.encode(m.accountPub),
                "words" to m.wordCount,
                "bit25" to m.uses25thWord,
                "created" to m.createdMillis,
            ).also { if (m.movePending) it["move"] = true },
        )
        val sealed = SealedFile.seal(key, sealedName(m.id), inner.toByteArray(Charsets.UTF_8))
        return JsonWriter.write(
            linkedMapOf(
                "v" to SealedFile.VERSION,
                "alg" to SealedFile.ALGORITHM,
                "iv" to Base64Std.encode(sealed.iv),
                "ct" to Base64Std.encode(sealed.ct),
            ),
        ).toByteArray(Charsets.UTF_8)
    }

    private fun readMeta(id: String, raw: ByteArray, fresh: Boolean): WalletMeta {
        if (!fresh) synchronized(metaCache) { metaCache[id] }?.let { if (it.raw.contentEquals(raw)) return it.meta }
        val m = openMeta(id, raw)
        synchronized(metaCache) { metaCache[id] = CachedMeta(raw.copyOf(), m) }
        return m
    }

    private fun openMeta(id: String, raw: ByteArray): WalletMeta {
        val env = try { JsonReader.parseObject(String(raw, Charsets.UTF_8), MAX_FILE_CHARS) } catch (e: Exception) {
            throw Damaged(DamageReason.UNREADABLE, "wallet.json is not JSON")
        }
        when (SealedFile.kindOf(false, env.intOrNull("v"))) {
            SealedFile.Kind.SEALED -> Unit
            SealedFile.Kind.FROM_THE_FUTURE -> throw Damaged(DamageReason.NEWER_FORMAT, "wallet.json is from a newer version")
            else -> throw Damaged(DamageReason.UNREADABLE, "wallet.json declares no usable format")
        }
        if (env.str("alg") != SealedFile.ALGORITHM) throw Damaged(DamageReason.UNREADABLE, "unknown algorithm")
        val sealed = SealedFile.Sealed(Base64Std.decode(env.str("iv")), Base64Std.decode(env.str("ct")))
        val inner = try {
            // an iv or ciphertext that cannot be a sealed record is damaged for good: decided by size, before any Keystore call
            if (sealed.iv.size != GCM_IV_BYTES || sealed.ct.size < GCM_TAG_BYTES) throw StoreFault(true)
            val key = guarded { keys.get(walletAlias(id)) } ?: throw Damaged(DamageReason.UNREADABLE, "the wallet key is gone")
            String(guarded { SealedFile.open(key, sealedName(id), sealed) }, Charsets.UTF_8)
        } catch (e: StoreFault) {
            throw Damaged(if (e.permanent) DamageReason.UNREADABLE else DamageReason.KEYSTORE_BUSY, "the wallet key does not answer")
        }
        val m = JsonReader.parseObject(inner, MAX_FILE_CHARS)
        when (StoredFormat.classify(m.intOrNull("v"), META_VERSION)) {
            StoredFormat.Verdict.USABLE -> Unit
            StoredFormat.Verdict.FROM_THE_FUTURE -> throw Damaged(DamageReason.NEWER_FORMAT, "wallet contents are from a newer version")
            StoredFormat.Verdict.UNREADABLE -> throw Damaged(DamageReason.UNREADABLE, "wallet contents have no usable version")
        }
        if (m.str("id") != id) throw Damaged(DamageReason.UNREADABLE, "wallet.json belongs to another wallet")
        val level = ColdLevel.values().firstOrNull { it.number == m.int("level") } ?: throw Damaged(DamageReason.UNREADABLE, "level")
        return WalletMeta(
            id, m.str("name"), level, m.bool("watch"), m.str("xpub"), Hex.decode(m.str("pub")),
            m.int("words"), m.bool("bit25"), m.long("created"), m["move"] as? Boolean ?: false,
        )
    }

    /** Whether this phone already holds the wallet of [accountPub]. Public so a restore can say so before it scans. */
    fun holdsAccount(accountPub: ByteArray): Boolean = isDuplicate(accountPub)

    private fun isDuplicate(accountPub: ByteArray): Boolean =
        list().wallets.any { MessageDigest.isEqual(it.accountPub, accountPub) }

    private fun folderTaken(id: String): Boolean =
        id in files.dirs(WALLETS) || SeedPresence.seedIsPresent(files.names(walletDir(id)), null)

    private fun normalize(words: String): String? {
        val joined = Bip39.normalizeWords(words).joinToString(" ")
        return joined.takeIf { Bip39.isValidMnemonic(it) }
    }

    private fun cleanName(name: String): String? {
        val t = name.trim()
        return t.takeIf { it.isNotEmpty() && it.length <= MAX_NAME && t.none { c -> c.isISOControl() } }
    }

    // ── Keystore layer ──────────────────────────────────────────────────────────────────────────

    /**
     * Runs a Keystore call. A key that is gone, one that failed authentication, or one that can never be used again is
     * permanent; any other failure (the Keystore busy, a provider error) is for now and nothing is lost.
     */
    private fun <T> guarded(call: () -> T): T = try {
        call()
    } catch (e: StoreFault) {
        throw e
    } catch (e: Exception) {
        val permanent = SealedFile.isPermanentOpenFailure(e) || e is KeyAbsent || KeystoreFailure.keyErased(e)
        throw StoreFault(permanent)
    }

    /** A plain AES-256-GCM Keystore key: the cipher chooses the IV. */
    private fun kwrap(key: SecretKey, plain: ByteArray): Pair<ByteArray, ByteArray> {
        val c = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, key) }
        return c.iv to c.doFinal(plain)
    }

    private fun kunwrap(key: SecretKey, iv: ByteArray, ct: ByteArray): ByteArray {
        val c = Cipher.getInstance(TRANSFORM).apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv)) }
        return c.doFinal(ct)
    }

    /** AES-256-GCM under a 32-byte key derived in software; this function owns the fresh IV (`iv || ct+tag`). */
    private fun gcmSeal(key: ByteArray, plain: ByteArray, aad: ByteArray): ByteArray {
        val iv = ByteArray(GCM_IV_BYTES).also { random.nextBytes(it) }
        val c = Cipher.getInstance(TRANSFORM).apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            updateAAD(aad)
        }
        return iv + c.doFinal(plain)
    }

    private fun gcmOpen(key: ByteArray, blob: ByteArray, aad: ByteArray): ByteArray {
        if (blob.size < GCM_IV_BYTES + 16) throw GeneralSecurityException("wrapped lock key is too short")
        val c = Cipher.getInstance(TRANSFORM).apply {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, blob.copyOfRange(0, GCM_IV_BYTES)))
            updateAAD(aad)
        }
        val plain = c.doFinal(blob, GCM_IV_BYTES, blob.size - GCM_IV_BYTES)
        if (plain.size != LOCK_KEY_BYTES) throw GeneralSecurityException("lock key has the wrong size")
        return plain
    }

    /** The authenticated header of the lock: its own declared version, cost and salt. */
    private fun lockAad(version: Int, p: SeedPassphraseWrap.Params, salt: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("SimplySats-lock-v$version".toByteArray(Charsets.US_ASCII))
        for (v in intArrayOf(version, p.memoryKiB, p.iterations, p.parallelism)) {
            out.write(byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte()))
        }
        out.write(salt)
        return out.toByteArray()
    }

    private fun walletDir(id: String) = "$WALLETS/$id"
    private fun scanDir(id: String) = "${LedgerStore.DIR}/$id"
    private fun frozenDir(id: String) = "${VaultFrozenCoins.DIR}/$id"
    private fun metaPath(id: String) = "$WALLETS/$id/$META_FILE"
    private fun seedPath(id: String) = "$WALLETS/$id/${SeedPresence.PRIMARY}"
    private fun sealedName(id: String) = "wallet-$id.json"
    private fun signerPath(id: String) = "$WALLETS/$id/$SIGNER_FILE"
    private fun signerSealedName(id: String) = "signer-$id.json"
    private fun walletAlias(id: String) = "$WALLET_ALIAS_PREFIX$id"
    private fun seedAlias(id: String) = "$WALLET_ALIAS_PREFIX$id$SEED_ALIAS_SUFFIX"

    private fun Map<String, Any?>.str(k: String): String = this[k] as? String ?: throw IllegalArgumentException(k)
    private fun Map<String, Any?>.bool(k: String): Boolean = this[k] as? Boolean ?: throw IllegalArgumentException(k)
    private fun Map<String, Any?>.long(k: String): Long = this[k] as? Long ?: throw IllegalArgumentException(k)
    private fun Map<String, Any?>.int(k: String): Int =
        long(k).takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt() ?: throw IllegalArgumentException(k)
    private fun Map<String, Any?>.intOrNull(k: String): Int? =
        (this[k] as? Long)?.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt()

    companion object {
        const val LOCK_FILE = "lock.json"
        const val WALLETS = "wallets"
        const val CURRENT_FILE = "current.txt"
        const val META_FILE = "wallet.json"
        const val SIGNER_FILE = "signer.json"
        const val SIGNER_VERSION = 1

        /** The non-exportable Keystore HMAC key that binds every guess of the lock to this phone */
        const val LOCK_MAC_ALIAS = "simplysats.lock.mac.v2"
        const val WALLET_ALIAS_PREFIX = "simplysats.wallet."

        /** The version of `lock.json`, the only one read and written. */
        const val LOCK_VERSION = 2
        const val META_VERSION = 1

        /** A seed wrapped under its own Keystore key, `simplysats.wallet.<id>.seed`. */
        const val WRAP_OWN = "v3"
        const val WRAP_OWN_VERSION = 3
        const val SEED_ALIAS_SUFFIX = ".seed"

        /** The word counts of BIP 39. */
        val WORD_COUNTS = setOf(12, 15, 18, 21, 24)
        const val MAX_NAME = 40
        const val BIND_NAME = "keystore-hmac-sha256"

        /** A public account node at depth 3 below a hardened step, as `m/44'/0'/0'` gives. Null for anything else. */
        fun parseAccountXpub(xpub: String): Bip32? {
            val node = try { ExtendedFormat.parseXpub(xpub.trim()) } catch (e: Exception) { return null }
            return node.takeIf { it.privKey == null && it.depth == 3 && it.childNumber == Bip32.HARDENED }
        }

        private val BIND_LABEL = "SimplySats-lock-bind-v2".toByteArray(Charsets.US_ASCII)
        private val SEAL_LABEL = "SimplySats-lock-seal-v2".toByteArray(Charsets.US_ASCII)
        private const val LOCK_KEY_BYTES = 32
        private const val GCM_IV_BYTES = 12
        private const val GCM_TAG_BYTES = 16
        private const val MAX_FILE_CHARS = 1024 * 1024
        private const val TRANSFORM = "AES/GCM/NoPadding"
    }
}
