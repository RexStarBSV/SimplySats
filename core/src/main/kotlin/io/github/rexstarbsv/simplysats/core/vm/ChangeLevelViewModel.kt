// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vm

import io.github.rexstarbsv.simplysats.core.data.LevelChange
import io.github.rexstarbsv.simplysats.core.data.LevelChangeResult
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.data.current
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.lock.LockRules
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.model.WalletInfo
import io.github.rexstarbsv.simplysats.core.radio.Radio
import io.github.rexstarbsv.simplysats.core.signer.KeyCheckProof
import io.github.rexstarbsv.simplysats.core.signer.Level3
import io.github.rexstarbsv.simplysats.core.signer.SignerEnrolment
import io.github.rexstarbsv.simplysats.core.vault.Vault
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome

/** Where a wallet can go. SIGNER_SAME and SIGNER_FRESH are the two ways to level 3 and exist only while level 3 is switched on. */
enum class LevelTarget { TWO, ONE, SIGNER_SAME, SIGNER_FRESH }

enum class LevelStep {
    CHOOSE,

    /** Says exactly what will happen, and what it does not do. */
    REVIEW,

    /** Level 3 only: how many words, and whether a 25th word is used (the phone does not know). */
    DETAILS,

    /** Every word, and the 25th word, typed again; the phone checks they give this wallet's xpub. */
    WORDS,

    /** Same words to level 3: the offline signer is paired through the pairing flow ([ChangeLevelViewModel.pairing]). */
    PAIR,

    /** The typed PIN or password, never the fingerprint. */
    SECRET,

    /** The lock is too weak to guard words on the phone: a stronger one is typed first. */
    STRENGTHEN,

    /** Fresh words on the signer: a new level 3 wallet is paired, then one payment moves the coins. */
    FRESH,
    DONE,
}

enum class LevelError {
    WORDS_INCOMPLETE, WORD_UNKNOWN, MISMATCH, PASSPHRASE_EMPTY, NEEDS_NEWER_ANDROID, SECRET_EMPTY, WRONG_SECRET, THROTTLED,
    LOCK_WEAK, LOCK_MISMATCH, NOT_THIS_LEVEL, WRONG_XPUB, NOT_PROVEN, DELETION, STORAGE, FAILED, RADIOS_ON,

    /** This app is a copy or runs in an unusual place: no level is changed, no words are taken. See [Services.copy]. */
    COPY_REFUSED,
}

data class LevelState(
    val step: LevelStep = LevelStep.CHOOSE,
    val target: LevelTarget? = null,
    val wordCount: Int = 24,
    val usesPassphrase: Boolean = false,
    val typed: List<String> = emptyList(),
    val typedPassphrase: String = "",
    val secret: String = "",
    val lockKind: LockKind = LockKind.PASSWORD,
    val newSecret: String = "",
    val newSecretConfirm: String = "",
    val waitSeconds: Int = 0,
    val working: Boolean = false,
    val error: LevelError? = null,
    val done: WalletInfo? = null,
    val radiosOn: List<Radio> = emptyList(),
) {
    override fun toString(): String = "LevelState(step=$step, target=$target, error=$error)"
}

/**
 * "Change cold level". One review, then the words or the pairing the move needs, then the typed PIN or password. No coin
 * moves and the xpub never changes: the addresses are the same before and after. The words typed here are kept only
 * until the change is made, fails for good, or the screen is left.
 */
class ChangeLevelViewModel(private val s: Services) : Store<LevelState>(LevelState()), Wipeable {
    val wallet: WalletInfo get() = s.wallets.current()!!
    private var pairedXpub: String? = null
    private var pairedSigner: SignerEnrolment? = null
    private var pairedProof: KeyCheckProof? = null

    /** The pairing flow of "same words to level 3". Its seals step hands the signer over here instead of making a wallet. */
    val pairing: SignerEnrolViewModel get() = pairingVm ?: newPairing().also { pairingVm = it }
    private var pairingVm: SignerEnrolViewModel? = null

    private fun newPairing() = SignerEnrolViewModel(s, pairing = Pairing(wallet.seal) { xpub, signer, proof ->
        pairedXpub = xpub
        pairedSigner = signer
        pairedProof = proof
        update { it.copy(step = LevelStep.SECRET, secret = "", error = null) }
    })

    fun options(): List<LevelTarget> {
        val w = wallet
        val three = Level3.enabled
        return when {
            w.level == ColdLevel.ONE && !w.watchOnly -> listOf(LevelTarget.TWO) + if (three) listOf(LevelTarget.SIGNER_SAME, LevelTarget.SIGNER_FRESH) else emptyList()
            w.level == ColdLevel.TWO && !w.watchOnly ->
                listOf(LevelTarget.ONE) + if (three) listOf(LevelTarget.SIGNER_SAME, LevelTarget.SIGNER_FRESH) else emptyList()
            w.level == ColdLevel.THREE && three && w.signer -> listOf(LevelTarget.TWO, LevelTarget.ONE)
            // a watch-only wallet with no signer (an old backup file's level 2 record): only the word shape is missing for a paper spend
            w.level == ColdLevel.THREE && w.watchOnly && !w.signerFile -> listOf(LevelTarget.TWO)
            else -> emptyList()
        }
    }

    /** A plain watch-only wallet has no signer to have proven the words: they are typed with the radios off before it is a paper wallet. */
    private fun needsWords(): Boolean = wallet.level == ColdLevel.THREE && wallet.watchOnly && !wallet.signerFile

    /** Whether the menu row shows at all for the current wallet. */
    fun available(): Boolean = s.wallets.current() != null && options().isNotEmpty()

    private var from: ColdLevel? = null

    private var hadSigner = false

    /** The change just made started from level 3 with a signer (a plain watch-only wallet has none that holds words). */
    val cameFromSigner: Boolean get() = from == ColdLevel.THREE && hadSigner

    /** Debug gallery only: shows a state without running anything. */
    fun preview(next: LevelState) {
        from = wallet.level
        hadSigner = wallet.signer
        state = next
    }

    /** True, with the error set, when this app is flagged as a copy: no level is changed and no words are taken. */
    private fun copyRefused(): Boolean {
        if (!s.copyGate.refuses) return false
        update { it.copy(error = LevelError.COPY_REFUSED) }
        return true
    }

    fun choose(target: LevelTarget) {
        if (state.step != LevelStep.CHOOSE || target !in options() || copyRefused()) return
        from = wallet.level
        hadSigner = wallet.signer
        if (target == LevelTarget.ONE && !s.wallets.mayHoldKeys()) return update { it.copy(target = target, error = LevelError.NEEDS_NEWER_ANDROID) }
        update { it.copy(target = target, step = LevelStep.REVIEW, error = null, wordCount = wallet.wordCount.takeIf { n -> n > 0 } ?: 24, usesPassphrase = wallet.hasPassphrase) }
    }

    /** After the review: the words, the pairing, the fresh-words page or the PIN, as the move needs. */
    fun confirmReview() {
        val st = state
        if (st.step != LevelStep.REVIEW) return
        val next = when (st.target) {
            LevelTarget.SIGNER_FRESH -> LevelStep.FRESH
            LevelTarget.SIGNER_SAME -> LevelStep.PAIR
            LevelTarget.TWO -> if (wallet.level == ColdLevel.THREE && !needsWords()) LevelStep.DETAILS else LevelStep.WORDS
            LevelTarget.ONE -> if (wallet.level == ColdLevel.THREE) LevelStep.DETAILS else LevelStep.WORDS
            null -> return
        }
        if (next == LevelStep.PAIR) pairing.begin(wallet.title)
        update { it.copy(step = next, typed = if (next == LevelStep.WORDS) List(it.wordCount) { "" } else it.typed, error = null) }
    }

    /** The review is not fresh words: "Use fresh words on the signer instead". */
    fun useFreshWords() {
        if (state.step == LevelStep.REVIEW && LevelTarget.SIGNER_FRESH in options() && !copyRefused()) update { it.copy(target = LevelTarget.SIGNER_FRESH, step = LevelStep.FRESH, error = null) }
    }

    /**
     * The word count (12, 15, 18, 21 or 24). On the words step of 2 to 1 and 3 to 1 it resizes the fields: the phone's
     * record may be a guess (a level 3 wallet's never was on the phone), and the words typed prove the real count.
     */
    fun setWordCount(n: Int) {
        if (n !in Vault.WORD_COUNTS) return
        val st = state
        if (st.step == LevelStep.WORDS) {
            if (wallet.level == ColdLevel.ONE) return
            return update { it.copy(wordCount = n, typed = List(n) { i -> it.typed.getOrElse(i) { "" } }, error = null) }
        }
        update { it.copy(wordCount = n, error = null) }
    }

    fun setUsesPassphrase(on: Boolean) {
        if (state.step == LevelStep.WORDS && wallet.level == ColdLevel.ONE) return
        update { it.copy(usesPassphrase = on, typedPassphrase = if (on) it.typedPassphrase else "", error = null) }
    }

    /** The radios are read about twice a second on the words step: one that comes on wipes what was typed and covers the step. */
    fun radioTick() {
        val on = s.radios.read().on()
        if (on != state.radiosOn) update { it.copy(radiosOn = on) }
        if (on.isNotEmpty() && state.step == LevelStep.WORDS && !state.working) {
            update { it.copy(typed = List(it.typed.size) { "" }, typedPassphrase = "", error = LevelError.RADIOS_ON) }
        }
    }

    /** Level 3 to 2 needs nothing else; level 3 to 1 goes on to type the words. */
    fun submitDetails() {
        val st = state
        if (st.step != LevelStep.DETAILS) return
        if (st.target == LevelTarget.TWO) return update { it.copy(step = LevelStep.SECRET, secret = "", error = null) }
        update { it.copy(step = LevelStep.WORDS, typed = List(it.wordCount) { "" }, error = null) }
    }

    fun setWord(index: Int, text: String) {
        val st = state
        if (index !in st.typed.indices || s.copyGate.refuses) return
        update { it.copy(typed = st.typed.toMutableList().also { l -> l[index] = text.trim().lowercase() }, error = null) }
    }

    fun suggestions(index: Int): List<String> {
        val w = state.typed.getOrNull(index).orEmpty()
        if (w.isEmpty() || s.words.contains(w)) return emptyList()
        return s.words.suggest(w)
    }

    fun setTypedPassphrase(text: String) { if (!s.copyGate.refuses) update { it.copy(typedPassphrase = text, error = null) } }

    /** The re-entry gate: every word (and the 25th word) typed again must give this wallet's xpub. */
    fun submitWords() {
        val st = state
        if (st.step != LevelStep.WORDS || copyRefused()) return
        if (s.radios.read().on().isNotEmpty()) return radioTick()
        if (st.typed.isEmpty() || st.typed.any { it.isEmpty() }) return update { it.copy(error = LevelError.WORDS_INCOMPLETE) }
        if (st.typed.any { !s.words.contains(it) }) return update { it.copy(error = LevelError.WORD_UNKNOWN) }
        if (st.usesPassphrase && st.typedPassphrase.isEmpty()) return update { it.copy(error = LevelError.PASSPHRASE_EMPTY) }
        if (!s.gate.verify(wallet.id,st.typed, if (st.usesPassphrase) st.typedPassphrase else null)) {
            return update { it.copy(error = LevelError.MISMATCH) }
        }
        update { it.copy(step = LevelStep.SECRET, secret = "", error = null) }
    }

    fun setSecret(text: String) = update { it.copy(secret = text, error = null) }

    /** The typed PIN or password: the change is made here. Blocking (Argon2id); the screen runs it off the main thread. */
    fun confirm(): Unit = work {
        val st = state
        if (st.step != LevelStep.SECRET || copyRefused()) return@work
        if (st.secret.isEmpty()) return@work update { it.copy(error = LevelError.SECRET_EMPTY) }
        apply(st.secret)
    }

    private fun changeOf(st: LevelState): LevelChange? {
        val pass = if (st.usesPassphrase) st.typedPassphrase else null
        return when (st.target) {
            LevelTarget.TWO -> when {
                wallet.level != ColdLevel.THREE -> LevelChange.ToTwo(st.typed, pass)
                needsWords() -> LevelChange.SignerToTwo(st.typed.size, st.usesPassphrase, st.typed, pass)
                else -> LevelChange.SignerToTwo(st.wordCount, st.usesPassphrase)
            }
            LevelTarget.ONE -> LevelChange.ToOne(st.typed, pass)
            LevelTarget.SIGNER_SAME -> LevelChange.ToSigner(pairedXpub ?: return null, pairedSigner ?: return null, pairedProof ?: return null)
            else -> null
        }
    }

    private fun apply(secret: String) {
        val st = state
        val change = changeOf(st) ?: return update { it.copy(error = LevelError.FAILED) }
        update { it.copy(working = true) }
        val back = { step: LevelStep, e: LevelError -> update { it.copy(step = step, working = false, secret = "", error = e) } }
        val r = s.wallets.changeLevel(wallet.id, change, secret)
        // The change itself is stored whole or not at all. The screen that asked for it was wiped while it ran: nothing more here.
        if (stale) return
        when (r) {
            is LevelChangeResult.Done -> {
                clearSecrets()
                update { it.copy(step = LevelStep.DONE, working = false, done = r.wallet, secret = "", newSecret = "", newSecretConfirm = "", typed = emptyList(), typedPassphrase = "", error = null) }
            }
            LevelChangeResult.WrongWords -> back(LevelStep.WORDS, LevelError.MISMATCH)
            LevelChangeResult.WrongSecret -> back(LevelStep.SECRET, LevelError.WRONG_SECRET)
            is LevelChangeResult.Throttled -> { update { it.copy(waitSeconds = r.waitSeconds) }; back(LevelStep.SECRET, LevelError.THROTTLED) }
            LevelChangeResult.NeedsNewerAndroid -> back(LevelStep.CHOOSE, LevelError.NEEDS_NEWER_ANDROID)
            LevelChangeResult.NotThisLevel -> back(LevelStep.CHOOSE, LevelError.NOT_THIS_LEVEL)
            LevelChangeResult.WrongXpub, LevelChangeResult.NotProven -> {
                pairedXpub = null; pairedSigner = null; pairedProof = null
                val why = if (r == LevelChangeResult.NotProven) LevelError.NOT_PROVEN else LevelError.WRONG_XPUB
                update { it.copy(step = LevelStep.PAIR, working = false, secret = "", error = why) }
                pairing.begin(wallet.title)
            }
            LevelChangeResult.DeletionNotVerified -> back(LevelStep.SECRET, LevelError.DELETION)
            is LevelChangeResult.CannotOpen -> back(LevelStep.SECRET, LevelError.STORAGE)
            LevelChangeResult.Failed -> back(LevelStep.SECRET, LevelError.FAILED)
            LevelChangeResult.LockTooWeak ->
                update { it.copy(step = LevelStep.STRENGTHEN, working = false, secret = secret, newSecret = "", newSecretConfirm = "", lockKind = LockKind.PASSWORD, error = null) }
        }
    }

    fun setLockKind(kind: LockKind) = update { it.copy(lockKind = kind, newSecret = "", newSecretConfirm = "", error = null) }
    fun setNewSecret(text: String) = update { it.copy(newSecret = text, error = null) }
    fun setNewSecretConfirm(text: String) = update { it.copy(newSecretConfirm = text, error = null) }

    /** The Strengthen step: a password of 8 or more characters or a PIN of 10 or more digits, then the change goes on. */
    fun submitStronger(): Unit = work {
        val st = state
        if (st.step != LevelStep.STRENGTHEN) return@work
        if (LockRules.check(st.lockKind, st.newSecret, forKeys = true) != null) return@work update { it.copy(error = LevelError.LOCK_WEAK) }
        if (st.newSecret != st.newSecretConfirm) return@work update { it.copy(error = LevelError.LOCK_MISMATCH) }
        // working keeps the screen on while the lock changes under Argon2id
        update { it.copy(working = true) }
        val r = s.lock.change(st.secret, st.lockKind, st.newSecret)
        if (stale) return@work
        when (r) {
            is VaultOutcome.Done -> apply(st.newSecret)
            is VaultOutcome.Invalid -> update { it.copy(working = false, error = LevelError.LOCK_WEAK) }
            VaultOutcome.WrongSecret -> update { it.copy(working = false, step = LevelStep.SECRET, secret = "", newSecret = "", newSecretConfirm = "", error = LevelError.WRONG_SECRET) }
            is VaultOutcome.Throttled ->
                update { it.copy(working = false, step = LevelStep.SECRET, secret = "", newSecret = "", newSecretConfirm = "", waitSeconds = r.waitSeconds, error = LevelError.THROTTLED) }
            is VaultOutcome.Refused -> update { it.copy(working = false, error = LevelError.FAILED) }
        }
    }

    /** One step back. False when there is nowhere to go (the screen then closes). */
    fun back(): Boolean {
        val st = state
        val to = when (st.step) {
            LevelStep.CHOOSE, LevelStep.DONE -> return false
            LevelStep.REVIEW -> LevelStep.CHOOSE
            LevelStep.DETAILS, LevelStep.FRESH, LevelStep.PAIR -> LevelStep.REVIEW
            LevelStep.WORDS -> if (wallet.level == ColdLevel.THREE && !needsWords()) LevelStep.DETAILS else LevelStep.REVIEW
            LevelStep.SECRET -> when (st.target) {
                LevelTarget.SIGNER_SAME -> LevelStep.PAIR
                LevelTarget.TWO -> if (wallet.level == ColdLevel.THREE && !needsWords()) LevelStep.DETAILS else LevelStep.WORDS
                else -> LevelStep.WORDS
            }
            LevelStep.STRENGTHEN -> LevelStep.SECRET
        }
        if (to == LevelStep.CHOOSE) clearSecrets()
        update { it.copy(step = to, secret = "", newSecret = "", newSecretConfirm = "", error = null, target = if (to == LevelStep.CHOOSE) null else it.target) }
        return true
    }

    private fun clearSecrets() {
        pairedXpub = null
        pairedSigner = null
        pairedProof = null
        pairingVm?.reset()
    }

    override fun wipe() {
        markWiped()
        clearSecrets()
        reset(LevelState())
    }
}
