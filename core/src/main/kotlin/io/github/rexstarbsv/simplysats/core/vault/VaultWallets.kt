// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vault

import io.github.rexstarbsv.simplysats.core.Bip39
import io.github.rexstarbsv.simplysats.core.DiceOnly
import io.github.rexstarbsv.simplysats.core.Keygen
import io.github.rexstarbsv.simplysats.core.NewWords
import io.github.rexstarbsv.simplysats.core.data.AddressBook
import io.github.rexstarbsv.simplysats.core.data.BackupGate
import io.github.rexstarbsv.simplysats.core.data.BackupSource
import io.github.rexstarbsv.simplysats.core.data.CommitResult
import io.github.rexstarbsv.simplysats.core.data.LevelChange
import io.github.rexstarbsv.simplysats.core.data.LevelChangeResult
import io.github.rexstarbsv.simplysats.core.data.NewWalletRequest
import io.github.rexstarbsv.simplysats.core.data.RevealResult
import io.github.rexstarbsv.simplysats.core.data.SealProvider
import io.github.rexstarbsv.simplysats.core.data.StorageProblem
import io.github.rexstarbsv.simplysats.core.data.UnlockResult
import io.github.rexstarbsv.simplysats.core.data.UnreadableKind
import io.github.rexstarbsv.simplysats.core.data.UnreadableWallet
import io.github.rexstarbsv.simplysats.core.data.WalletNetwork
import io.github.rexstarbsv.simplysats.core.data.WalletRepository
import io.github.rexstarbsv.simplysats.core.model.Balance
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.model.RouteState
import io.github.rexstarbsv.simplysats.core.model.Seal
import io.github.rexstarbsv.simplysats.core.model.StartFailureCause
import io.github.rexstarbsv.simplysats.core.model.StartResult
import io.github.rexstarbsv.simplysats.core.model.WalletInfo
import io.github.rexstarbsv.simplysats.core.signer.Level3
import io.github.rexstarbsv.simplysats.core.signer.SignerEnrolment
import java.security.MessageDigest

/**
 * The real wallets: creation, restore, the backup gate, the words behind the PIN or password, rename and
 * erase, all through the [Vault]. Balance, route and the rest of the network side come from [network].
 *
 * A new or restored wallet waits in memory as a pending wallet. Nothing is written until its backup gate
 * has passed and [commit] is called, so a wallet whose words were never written down cannot be saved.
 */
class VaultWallets(
    private val vault: Vault,
    private val seals: SealProvider,
    private val network: WalletNetwork,
    private val sdk: Int,
    private val afterStart: (Set<String>) -> Unit = {},
    private val newWords: (Int, String?) -> String = { n, rolls -> NewWords.generate(n, rolls) },
) : WalletRepository, BackupGate, BackupSource {

    private class Pending(
        val id: String,
        var name: String,
        val level: ColdLevel,
        /** Level 2 drops them the moment the gate passes (or never holds them, on a restore): only the xpub is kept. */
        var words: List<String>?,
        var passphrase: String,
        val accountPub: ByteArray,
        val xpub: String,
        val wordCount: Int,
        val usesWord: Boolean,
        val watchXpub: String?,
        var gatePassed: Boolean,
        /** Level 3 enrolled with an offline signer: saved beside the watch-only record. */
        val signer: SignerEnrolment? = null,
    ) {
        /** Set while [commit] runs its vault calls outside the lock: a discard leaves the record to its owner. */
        var committing = false

        /** A discard arrived during the commit: if the commit does not save the wallet, the record goes. */
        var discardAsked = false
    }

    /**
     * Wallets begun and not yet saved.
     *
     * Touched from more than one thread: Set at the PIN step runs commit on a background dispatcher
     * while backgrounding the app runs discardUnpassed on the main thread. [pendingLock] guards the
     * two against each other, because the blanking used to be able to land inside commit's own read of
     * the record and write the words with an empty 25th word: a different, empty wallet saved with the
     * 25th-word bit off (sweep finding D1). The lock is never held across the vault calls (Argon2id, the
     * Keystore): a record being committed is marked, and a discard leaves it to the commit.
     */
    private val pending = LinkedHashMap<String, Pending>()
    private val pendingLock = Any()
    @Volatile private var stored: List<WalletMeta> = emptyList()
    @Volatile private var current: String? = null
    @Volatile private var previous: String? = null
    @Volatile private var startProgress: ((Int, Int) -> Unit)? = null

    override fun startProgress(listener: ((done: Int, total: Int) -> Unit)?) { startProgress = listener }
    private val sealCache = java.util.concurrent.ConcurrentHashMap<String, Seal>()

    private fun refresh() { stored = vault.list().wallets }

    private fun sealOf(pub: ByteArray): Seal =
        sealCache.getOrPut(pub.joinToString("") { "%02x".format(it) }) { seals.wallet(pub) }

    private val signerKnown = HashMap<String, Boolean>()

    private fun signerStored(m: WalletMeta): Boolean =
        m.level == ColdLevel.THREE && signerKnown.getOrPut(m.id) { vault.signerOf(m.id) != null }

    private fun enrolled(m: WalletMeta): Boolean = Level3.enabled && signerStored(m)

    private fun info(m: WalletMeta) = WalletInfo(
        id = m.id, title = m.name, level = m.level, seal = sealOf(m.accountPub), watchOnly = m.watchOnly,
        backupPassed = true, wordCount = m.wordCount, hasPassphrase = m.uses25thWord, signer = enrolled(m),
        movePending = m.movePending, signerFile = signerStored(m),
    )

    private fun info(p: Pending) = WalletInfo(
        id = p.id, title = p.name, level = p.level, seal = sealOf(p.accountPub), watchOnly = p.watchXpub != null,
        backupPassed = false, wordCount = p.wordCount, hasPassphrase = p.usesWord, signer = p.signer != null,
    )

    override fun addSigner(xpub: String, signer: SignerEnrolment, name: String): WalletInfo? {
        if (!Level3.enabled) return null
        val node = Vault.parseAccountXpub(xpub) ?: return null
        val label = name.trim().ifEmpty { defaultName() }.take(Vault.MAX_NAME)
        return begin(Pending(vault.newId(), label, ColdLevel.THREE, null, "", node.pubKey, node.xpub(), 0, false, node.xpub(), gatePassed = true, signer = signer))
    }

    override fun signerOf(walletId: String): SignerEnrolment? = if (Level3.enabled) vault.signerOf(walletId) else null

    /** The erase, with what depends on the wallet stopped only once the typed secret is accepted, and undone if the erase does not happen. */
    private fun eraseWith(id: String, secret: String): VaultOutcome<Unit> {
        var done = false
        try {
            return vault.erase(id, secret) { network.forget(id) }.also { done = it is VaultOutcome.Done }
        } finally {
            if (!done) network.unforget(id)
        }
    }

    override fun walletRoom(): Int = vault.walletRoom()

    override fun start(): StartResult = vault.withLockHealthMemo { startPass() }

    private fun startPass(): StartResult {
        discardUnpassed()
        vault.sweepUnfinished()
        // One Keystore pass over the wallets: the repair, the start list and the two-starts counting share it.
        var result = vault.list(fresh = true, progress = startProgress)
        if (vault.reconcileLevels(result.wallets)) result = vault.list()
        stored = result.wallets
        damagedNow = result.damaged
        // The two-starts rules count runs of the app: a Retry, or Back and open again in this process, only clear
        vault.observeStart(result, ProcessStarts.takeFirst())
        if (vault.unreadable(result) != Unreadable.NONE) return StartResult.Failed(StartFailureCause.DATA_DAMAGED)
        when (vault.lockHealth()) {
            LockHealth.KEYSTORE_BUSY -> return StartResult.Failed(StartFailureCause.STORAGE_UNREADABLE)
            LockHealth.NEWER_FORMAT -> return StartResult.Failed(StartFailureCause.DATA_NEWER)
            else -> Unit
        }
        if (stored.isEmpty()) {
            if (damagedNow.any { it.reason == DamageReason.NEWER_FORMAT }) return StartResult.Failed(StartFailureCause.DATA_NEWER)
            if (damagedNow.any { it.reason == DamageReason.KEYSTORE_BUSY }) return StartResult.Failed(StartFailureCause.STORAGE_UNREADABLE)
        }
        current = vault.currentId()?.takeIf { id -> stored.any { it.id == id } } ?: stored.firstOrNull()?.id
        afterStart(stored.map { it.id }.toSet() + damagedNow.map { it.id })
        // each wallet's seal picture is worked out once, here behind the start screen, so the unlock and Home do not wait for it
        runCatching { stored.forEach { sealOf(it.accountPub) } }
        return if (stored.isEmpty()) StartResult.FirstRun else StartResult.Ready
    }

    @Volatile private var damagedNow: List<DamagedWallet> = emptyList()

    override fun damaged(): List<UnreadableWallet> = damagedNow.map { d ->
        UnreadableWallet(
            d.id,
            when (d.reason) {
                DamageReason.NEWER_FORMAT -> StorageProblem.NEWER_VERSION
                DamageReason.KEYSTORE_BUSY -> StorageProblem.BUSY
                DamageReason.UNREADABLE -> StorageProblem.LOST
            },
        )
    }

    override fun undeletedKeys(): List<Vault.KeyRole> = vault.undeletedKeys()

    override fun retryKeyDeletes(): List<Vault.KeyRole> = vault.retryKeyDeletes()

    override fun forgetUndeletedKeys() = vault.forgetUndeletedKeys()

    override fun takeResetKeysLeft(): Boolean = vault.takeResetKeysLeft()

    override fun eraseDamaged(id: String, secret: String): UnlockResult {
        if (damagedNow.none { it.id == id }) return UnlockResult.Wrong
        // the entry may be older than the wallet's state: if it opens now it is not damaged, and nothing is erased
        // Go on only if the fresh look still finds it damaged for good: unreadable, or from a newer version (the person may
        // still erase that one). A wallet that opens now, or that is only busy now, is never erased from an old entry.
        val now = vault.list(fresh = true)
        val still = now.damaged.firstOrNull { it.id == id }
        if (still == null || still.reason == DamageReason.KEYSTORE_BUSY) {
            stored = now.wallets
            damagedNow = now.damaged
            return UnlockResult.CannotOpen(StorageProblem.CHANGED_NOW)
        }
        val r = eraseWith(id, secret)
        if (r is VaultOutcome.Done) {
            damagedNow = vault.list().damaged
            return UnlockResult.Ok
        }
        return unlockOf(r)
    }

    override fun unreadable(): UnreadableKind = when (vault.unreadable()) {
        Unreadable.NONE -> UnreadableKind.NONE
        Unreadable.LOCK_LOST -> UnreadableKind.LOCK_LOST
        Unreadable.LOCK_RETRY -> UnreadableKind.LOCK_RETRY
        Unreadable.WALLETS_DAMAGED -> UnreadableKind.WALLETS_DAMAGED
    }

    override fun eraseUnreadable(secret: String?): UnlockResult {
        val r = vault.eraseUnreadable(secret)
        if (r is VaultOutcome.Done) {
            ProcessStarts.reset()
            stored = emptyList()
            damagedNow = emptyList()
            current = null
            return UnlockResult.Ok
        }
        return unlockOf(r)
    }

    private fun unlockOf(r: VaultOutcome<*>): UnlockResult = when (r) {
        is VaultOutcome.Done -> UnlockResult.Ok
        is VaultOutcome.Throttled -> UnlockResult.Throttled(r.waitSeconds)
        is VaultOutcome.Refused ->
            if (r.reason == Refusal.DELETION_NOT_VERIFIED) UnlockResult.NotVerified
            else r.reason.storageProblem()?.let { UnlockResult.CannotOpen(it) } ?: UnlockResult.Wrong
        else -> UnlockResult.Wrong
    }

    /** One wallet's line without building the whole list. */
    fun walletInfo(id: String): WalletInfo? = synchronized(pendingLock) {
        stored.firstOrNull { it.id == id }?.let { info(it) } ?: pending[id]?.let { info(it) }
    }

    override fun wallets(): List<WalletInfo> = synchronized(pendingLock) { stored.map { info(it) } + pending.values.map { info(it) } }
    override fun currentId(): String? = current

    override fun select(id: String) {
        if (stored.none { it.id == id }) return
        current = id
        vault.setCurrentId(id)
    }

    override fun selectChecked(id: String, secret: String): UnlockResult {
        if (stored.none { it.id == id }) return UnlockResult.Wrong
        val r = unlockOf(vault.verify(secret))
        if (r == UnlockResult.Ok) select(id)
        return r
    }

    override fun renameChecked(id: String, title: String, secret: String): UnlockResult {
        if (synchronized(pendingLock) { pending.containsKey(id) }) { rename(id, title); return UnlockResult.Ok }
        val r = unlockOf(vault.verify(secret))
        if (r == UnlockResult.Ok) rename(id, title)
        return r
    }

    override fun balance(id: String): Balance? = network.balance(id)
    override fun balanceLoaded(id: String): Boolean = network.balanceLoaded(id)
    override fun <T> batched(block: () -> T): T = network.batched(block)
    override fun forget(id: String) = network.forget(id)
    override fun unforget(id: String) = network.unforget(id)
    override fun route(): RouteState = network.route()
    override fun retryRoute() = network.retryRoute()

    override fun mayHoldKeys(): Boolean = LevelGate.mayHoldKeys(sdk)

    private fun defaultName(): String = synchronized(pendingLock) { "Wallet " + (stored.size + pending.size + 1) }

    private fun begin(p: Pending): WalletInfo = synchronized(pendingLock) {
        pending[p.id] = p
        previous = current
        current = p.id
        info(p)
    }

    override fun beginNew(request: NewWalletRequest): WalletInfo {
        check(LevelGate.allows(request.level, sdk)) { "a wallet with keys needs Android 11 or newer" }
        val made = if (request.diceOnly) DiceOnly.words(request.diceEntropy.orEmpty(), request.wordCount)
        else newWords(request.wordCount, request.diceEntropy)
        val words = made.split(" ")
        val pass = request.passphrase.orEmpty()
        val account = Keygen.account(words.joinToString(" "), pass)
        return begin(
            Pending(vault.newId(), defaultName(), request.level, words, pass, account.pubKey, account.xpub(),
                words.size, pass.isNotEmpty(), null, false),
        )
    }

    private fun validWords(words: List<String>): String? {
        val joined = words.joinToString(" ") { it.trim() }
        return Bip39.normalizeWords(joined).joinToString(" ").takeIf { Bip39.isValidMnemonic(it) }
    }

    override fun previewRestore(words: List<String>, passphrase: String?): Seal? {
        val w = validWords(words) ?: return null
        return sealOf(Keygen.account(w, passphrase.orEmpty()).pubKey)
    }

    override fun alreadyHolds(words: List<String>, passphrase: String?): Boolean {
        val w = validWords(words) ?: return false
        return vault.holdsAccount(Keygen.account(w, passphrase.orEmpty()).pubKey)
    }

    override fun commitRestore(words: List<String>, passphrase: String?, level: ColdLevel): WalletInfo {
        check(LevelGate.allows(level, sdk)) { "a wallet with keys needs Android 11 or newer" }
        val w = validWords(words) ?: throw IllegalArgumentException("not a valid phrase")
        val pass = passphrase.orEmpty()
        val account = Keygen.account(w, pass)
        val list = w.split(" ")
        // a level 2 restore keeps the xpub only: the typed words are not held a moment longer than this call
        return begin(
            Pending(vault.newId(), defaultName(), level, if (level == ColdLevel.TWO) null else list, if (level == ColdLevel.TWO) "" else pass,
                account.pubKey, account.xpub(), list.size, pass.isNotEmpty(), null, gatePassed = true),
        )
    }

    override fun beginFromFile(words: List<String>, passphrase: String?, level: ColdLevel, name: String): WalletInfo? {
        if (!LevelGate.allows(level, sdk)) return null
        val w = validWords(words) ?: return null
        val pass = passphrase.orEmpty()
        val account = Keygen.account(w, pass)
        val list = w.split(" ")
        val p = Pending(vault.newId(), name.trim().ifEmpty { defaultName() }.take(Vault.MAX_NAME).trim(), level, list, pass, account.pubKey, account.xpub(),
            list.size, pass.isNotEmpty(), null, gatePassed = false)
        return begin(p)
    }

    override fun addWatch(xpub: String): WalletInfo? {
        val node = Vault.parseAccountXpub(xpub) ?: return null
        return begin(
            Pending(vault.newId(), defaultName(), ColdLevel.THREE, null, "", node.pubKey, node.xpub(), 0, false,
                node.xpub(), gatePassed = true),
        )
    }

    override fun addLevelTwo(xpub: String, wordCount: Int, usesPassphrase: Boolean): WalletInfo? {
        if (wordCount !in Vault.WORD_COUNTS) return null
        val node = Vault.parseAccountXpub(xpub) ?: return null
        return begin(Pending(vault.newId(), defaultName(), ColdLevel.TWO, null, "", node.pubKey, node.xpub(), wordCount, usesPassphrase, null, gatePassed = true))
    }

    override fun commit(id: String, secret: String?): CommitResult {
        val p: Pending
        synchronized(pendingLock) {
            p = pending[id] ?: return CommitResult.Failed
            if (p.committing || !p.gatePassed) return CommitResult.Failed
            if (!vault.lockIsSet) return CommitResult.NoLock
            p.committing = true
        }
        var saved = false
        try {
            val result = commitOutsideLock(p, secret)
            saved = result is CommitResult.Saved
            return result
        } finally {
            synchronized(pendingLock) {
                p.committing = false
                if (!saved && p.discardAsked) {
                    p.passphrase = ""
                    pending.remove(id)
                    resetCurrentAfterDiscard()
                }
            }
        }
    }

    /** The vault work of [commit], with no lock held: the record is marked committing, so a discard cannot touch it. */
    private fun commitOutsideLock(p: Pending, secret: String?): CommitResult {
        if (p.signer != null || p.watchXpub != null || p.level != ColdLevel.ONE) {
            when (val v = vault.verify(secret.orEmpty())) {
                is VaultOutcome.Done -> {}
                VaultOutcome.WrongSecret, is VaultOutcome.Invalid -> return CommitResult.WrongSecret
                is VaultOutcome.Throttled -> return CommitResult.Throttled(v.waitSeconds)
                is VaultOutcome.Refused -> return v.reason.storageProblem()?.let { CommitResult.CannotOpen(it) } ?: CommitResult.Failed
            }
        }
        val out: VaultOutcome<WalletMeta> = when {
            p.signer != null -> vault.addSigner(p.id, p.xpub, p.name, p.signer)
            p.watchXpub != null -> vault.addWatch(p.id, p.watchXpub, p.name)
            p.level == ColdLevel.ONE -> {
                if (!LevelGate.allows(ColdLevel.ONE, sdk)) return CommitResult.NeedsNewerAndroid
                vault.addWithSeed(p.id, p.words!!.joinToString(" "), p.passphrase, p.name, secret.orEmpty())
            }
            else -> vault.addLevelTwo(p.id, p.xpub, p.wordCount, p.usesWord, p.name)
        }
        return when (out) {
            is VaultOutcome.Done -> synchronized(pendingLock) {
                p.passphrase = ""
                pending.remove(p.id)
                refresh()
                current = p.id
                previous = null
                vault.setCurrentId(p.id)
                CommitResult.Saved(info(out.value))
            }
            VaultOutcome.WrongSecret -> CommitResult.WrongSecret
            is VaultOutcome.Throttled -> CommitResult.Throttled(out.waitSeconds)
            is VaultOutcome.Invalid -> CommitResult.WrongSecret
            is VaultOutcome.Refused -> when (out.reason) {
                Refusal.NEEDS_NEWER_ANDROID -> CommitResult.NeedsNewerAndroid
                Refusal.DUPLICATE -> CommitResult.Duplicate
                Refusal.WALLET_LIMIT -> CommitResult.WalletLimit
                Refusal.NO_LOCK -> CommitResult.NoLock
                Refusal.LOCK_TOO_WEAK_FOR_KEYS -> CommitResult.LockTooWeak
                else -> out.reason.storageProblem()?.let { CommitResult.CannotOpen(it) } ?: CommitResult.Failed
            }
        }
    }

    override fun rename(id: String, title: String) {
        synchronized(pendingLock) {
            pending[id]?.let { if (title.isNotBlank()) it.name = title.trim(); return }
        }
        if (vault.rename(id, title) is VaultOutcome.Done) refresh()
    }

    override fun changeLevel(id: String, change: LevelChange, secret: String): LevelChangeResult {
        val out = try {
            when (change) {
                is LevelChange.ToTwo -> vault.lowerToLevelTwo(id, change.words.joinToString(" "), change.passphrase.orEmpty(), secret)
                is LevelChange.ToOne -> vault.raiseToLevelOne(id, change.words.joinToString(" "), change.passphrase.orEmpty(), secret)
                is LevelChange.SignerToTwo -> vault.lowerSignerToLevelTwo(id, change.wordCount, change.usesPassphrase, secret, change.words?.joinToString(" "), change.passphrase.orEmpty())
                is LevelChange.ToSigner -> vault.pairToSigner(id, change.xpub, change.signer, change.proof, secret)
            }
        } catch (e: Exception) {
            settle()
            return LevelChangeResult.Failed
        }
        if (out !is VaultOutcome.Done) settle()
        signerKnown.remove(id)
        refresh()
        return when (out) {
            is VaultOutcome.Done -> LevelChangeResult.Done(info(out.value))
            VaultOutcome.WrongSecret -> LevelChangeResult.WrongSecret
            is VaultOutcome.Throttled -> LevelChangeResult.Throttled(out.waitSeconds)
            is VaultOutcome.Invalid -> LevelChangeResult.Failed
            is VaultOutcome.Refused -> when (out.reason) {
                Refusal.SIGNER_NOT_PROVEN -> LevelChangeResult.NotProven
                Refusal.BAD_WORDS, Refusal.WORDS_DO_NOT_MATCH, Refusal.WRONG_25TH_WORD -> LevelChangeResult.WrongWords
                Refusal.NOT_THIS_LEVEL, Refusal.NOT_LEVEL_ONE, Refusal.NOT_FOUND -> LevelChangeResult.NotThisLevel
                Refusal.NEEDS_NEWER_ANDROID -> LevelChangeResult.NeedsNewerAndroid
                Refusal.LOCK_TOO_WEAK_FOR_KEYS -> LevelChangeResult.LockTooWeak
                Refusal.WRONG_XPUB, Refusal.BAD_XPUB -> LevelChangeResult.WrongXpub
                Refusal.DELETION_NOT_VERIFIED -> LevelChangeResult.DeletionNotVerified
                else -> out.reason.storageProblem()?.let { LevelChangeResult.CannotOpen(it) } ?: LevelChangeResult.Failed
            }
        }
    }

    /** After a move that did not finish, the record and the folder are put back in step at once, not only at the next start. */
    private fun settle() {
        runCatching { vault.reconcileLevels() }
    }

    override fun markMovePending(id: String): Boolean {
        val done = runCatching { vault.markMovePending(id) }.getOrNull() is VaultOutcome.Done
        refresh()
        return done
    }

    override fun finishMove(id: String, secret: String): UnlockResult {
        val r = try { vault.finishMove(id, secret) } catch (e: Exception) { settle(); return UnlockResult.CannotOpen(StorageProblem.LOST) }
        if (r !is VaultOutcome.Done) settle()
        refresh()
        return unlockOf(r)
    }

    override fun cancelMove(id: String, secret: String): UnlockResult {
        val r = try { vault.cancelMove(id, secret) } catch (e: Exception) { settle(); return UnlockResult.CannotOpen(StorageProblem.LOST) }
        refresh()
        return unlockOf(r)
    }

    override fun correctWordShape(id: String, wordCount: Int, usesPassphrase: Boolean) {
        runCatching { vault.correctWordShape(id, wordCount, usesPassphrase) }
        refresh()
    }

    override fun erase(id: String, secret: String): UnlockResult {
        val r = eraseWith(id, secret)
        return when (r) {
            is VaultOutcome.Done -> {
                refresh()
                if (current == id) current = stored.firstOrNull()?.id
                vault.setCurrentId(current)
                UnlockResult.Ok
            }
            else -> unlockOf(r)
        }
    }

    override fun discardUnpassed() = synchronized(pendingLock) {
        if (pending.isEmpty()) return
        val iter = pending.values.iterator()
        while (iter.hasNext()) {
            val p = iter.next()
            if (p.committing) { p.discardAsked = true; continue }
            p.passphrase = ""
            iter.remove()
        }
        resetCurrentAfterDiscard()
    }

    /** Under [pendingLock]: after records are dropped, selection goes back to a saved wallet unless a commit is still running. */
    private fun resetCurrentAfterDiscard() {
        if (pending.isNotEmpty()) return
        if (current !in stored.map { it.id }) current = previous?.takeIf { id -> stored.any { it.id == id } } ?: stored.firstOrNull()?.id
        previous = null
    }

    override fun wordsMatchOwnPassphrase(walletId: String, words: List<String>): Boolean {
        val w = validWords(words) ?: return false
        val pass: String
        val pub: ByteArray
        synchronized(pendingLock) {
            val p = pending[walletId] ?: return false
            pass = p.passphrase
            pub = p.accountPub
        }
        return MessageDigest.isEqual(Keygen.account(w, pass).pubKey, pub)
    }

    // The backup gate: the typed words, with the 25th word, must give this wallet's account key.
    override fun verify(walletId: String, words: List<String>, passphrase: String?): Boolean {
        val w = validWords(words) ?: return false
        val pass = passphrase.orEmpty()
        val p = synchronized(pendingLock) { pending[walletId] }
        if (p != null) {
            if (!MessageDigest.isEqual(Keygen.account(w, pass).pubKey, p.accountPub)) return false
            synchronized(pendingLock) {
                if (pending[walletId] !== p) return false
                p.gatePassed = true
                if (p.level == ColdLevel.TWO) {
                    p.words = null
                    p.passphrase = ""
                }
            }
            return true
        }
        return vault.wordsMatch(walletId, w, pass)
    }

    override fun words(walletId: String): List<String>? = synchronized(pendingLock) { pending[walletId]?.words }

    override fun reveal(walletId: String, secret: String): RevealResult = when (val r = vault.reveal(walletId, secret)) {
        is VaultOutcome.Done -> RevealResult.Words(r.value)
        VaultOutcome.WrongSecret -> RevealResult.Wrong
        is VaultOutcome.Throttled -> RevealResult.Throttled(r.waitSeconds)
        is VaultOutcome.Refused -> r.reason.storageProblem()?.let { RevealResult.CannotOpen(it) } ?: RevealResult.Unavailable
        else -> RevealResult.Unavailable
    }

    override fun pathLine(walletId: String): String = Keygen.PATH_LINE

    /** The account xpub of a saved or waiting wallet, for the XPUB screen. */
    fun xpubOf(id: String): String? = stored.firstOrNull { it.id == id }?.xpub ?: synchronized(pendingLock) { pending[id]?.xpub }

    /** [inner] with the real xpub in place of the fixture one. */
    fun addressBook(inner: AddressBook): AddressBook = object : AddressBook by inner {
        override fun xpub(walletId: String): String = xpubOf(walletId) ?: inner.xpub(walletId)
    }
}
