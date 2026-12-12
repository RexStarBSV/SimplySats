// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vm

import io.github.rexstarbsv.simplysats.core.Address
import io.github.rexstarbsv.simplysats.core.Bip39Word
import io.github.rexstarbsv.simplysats.core.Keygen
import io.github.rexstarbsv.simplysats.core.WatchOnly
import io.github.rexstarbsv.simplysats.core.DiceEntropy
import io.github.rexstarbsv.simplysats.core.DiceOnly
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.signer.Level3
import io.github.rexstarbsv.simplysats.core.backup.BackupKind
import io.github.rexstarbsv.simplysats.core.backup.BackupFrozenCoin
import io.github.rexstarbsv.simplysats.core.backup.BackupPayee
import io.github.rexstarbsv.simplysats.core.backup.BackupTxNote
import io.github.rexstarbsv.simplysats.core.model.AddressBookStore
import io.github.rexstarbsv.simplysats.core.model.FrozenCoinsStore
import io.github.rexstarbsv.simplysats.core.model.MemoryAddressBookStore
import io.github.rexstarbsv.simplysats.core.model.MemoryFrozenCoinsStore
import io.github.rexstarbsv.simplysats.core.model.MemoryTxNoteStore
import io.github.rexstarbsv.simplysats.core.model.TxNoteStore
import io.github.rexstarbsv.simplysats.core.model.UserListMerge
import io.github.rexstarbsv.simplysats.core.backup.BackupWallet
import io.github.rexstarbsv.simplysats.core.data.CommitResult
import io.github.rexstarbsv.simplysats.core.data.NewWalletRequest
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.data.StorageProblem
import io.github.rexstarbsv.simplysats.core.lock.LockError
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.lock.LockRules
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.model.Seal
import io.github.rexstarbsv.simplysats.core.radio.Radio
import io.github.rexstarbsv.simplysats.core.vault.Vault
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome

enum class SetupStep {
    CHOOSE, NEW_OPTIONS,

    /** The page that explains what the dice can and cannot do. Opened from the options, nothing typed is lost. */
    DICE_INFO,
    PASSPHRASE, WORDS, GATE, PASSWORD,

    /** The lock set so far is too weak for a wallet with keys on the phone: a stronger one is asked for first. */
    STRENGTHEN,
    RESTORE_WORDS, RESTORE_SEAL, RESTORE_SCAN, WATCH, DONE,

    /** Restore from a backup file: pick, password, the wallets with their seals, the choice. */
    FILE,

    /** A wallet from the file has a 25th word: typed twice, then its seal is shown. */
    FILE_PASSPHRASE,

    /** Level 3, new or restored: enrolling an offline signer (invite, export, seals, key check). See [SetupViewModel.signer]. */
    SIGNER,
}

/** The steps of a level 2 setup that show or take words (or the 25th word): every radio must be off at each of them. */
private val RADIO_STEPS = setOf(SetupStep.PASSPHRASE, SetupStep.WORDS, SetupStep.GATE, SetupStep.RESTORE_WORDS, SetupStep.RESTORE_SEAL)
/** New wallets are 24 or 12 words; a restore takes any BIP 39 length. */
val NEW_WORD_COUNTS = listOf(24, 12)
val RESTORE_WORD_COUNTS = listOf(24, 21, 18, 15, 12)
/** The steps whose work is lost when the app leaves the screen: the words shown or typed back, and the restore scan. */
private val INTERRUPTED_STEPS = setOf(SetupStep.WORDS, SetupStep.GATE, SetupStep.RESTORE_WORDS, SetupStep.RESTORE_SEAL, SetupStep.RESTORE_SCAN)
private val AFTER_WORDS_STEPS = setOf(SetupStep.PASSWORD, SetupStep.STRENGTHEN, SetupStep.RESTORE_SCAN, SetupStep.DONE)

enum class SetupError {
    /** Level 2: a radio is on. Nothing moves until it is off. */
    RADIOS_ON,
    WORDS_INCOMPLETE, WORD_UNKNOWN, MISMATCH, PASSPHRASE_EMPTY, PASSPHRASE_MISMATCH,
    PASSWORD_SHORT, PASSWORD_COMMON, PASSWORD_SEQUENCE, PIN_COMMON, PIN_SEQUENCE, PASSWORD_MISMATCH, XPUB_INVALID,
    PIN_SHORT, PIN_SHORT_KEYS, PIN_NOT_DIGITS, LOCK_TOO_LONG, LOCK_WRONG, LOCK_THROTTLED,
    STORAGE_LOST, STORAGE_NEWER, STORAGE_BUSY,
    KEYS_NEED_NEWER_ANDROID, WORDS_INVALID, DUPLICATE, SAVE_FAILED, DICE_TOO_FEW,

    /** This app is a copy or runs in an unusual place: no wallet is made, no words are taken. See [Services.copy]. */
    COPY_REFUSED,
}

data class SetupState(
    val step: SetupStep = SetupStep.CHOOSE,
    /** Started from "Import from SimplyCash": once the new wallet is made and its backup checked, the import screen opens. */
    val thenImport: Boolean = false,
    val level: ColdLevel = ColdLevel.ONE,
    val wordCount: Int = 24,
    val dice: String = "",
    /** Dice only: the words come from the rolls alone and can be rebuilt elsewhere. Off: the rolls are mixed with the phone's random bytes. */
    val diceOnly: Boolean = false,
    /** SHA-256 of the rolls, shown with the words in dice-only mode so the user can check it elsewhere. */
    val diceDigest: String = "",
    val useFingerprint: Boolean = false,
    val usePassphrase: Boolean = false,
    val passphrase: String = "",
    val passphraseConfirm: String = "",
    val walletId: String? = null,
    val shownWords: List<String> = emptyList(),
    val pathLine: String = "",
    val seal: Seal? = null,
    /**
     * A wallet with a 25th word has no seal on its paper, so the restore shows its first receive address and that address's
     * seal instead (the receive card is the one printed page that keeps an address seal). Null for any other wallet.
     */
    val receiveAddress: String? = null,
    val addressSeal: Seal? = null,
    val typed: List<String> = emptyList(),
    val typedPassphrase: String = "",
    val password: String = "",
    val passwordConfirm: String = "",
    /** The lock secret just typed, kept only while the lock is made stronger for a level 1 wallet. Never printed. */
    val currentSecret: String = "",
    val scanPercent: Int = 0,
    /** The real restore scan is running (the screen runs it off the main thread). */
    val scanRunning: Boolean = false,
    /** Addresses read so far and the time the running restore scan has taken. */
    val scanProgress: io.github.rexstarbsv.simplysats.core.model.ScanProgress = io.github.rexstarbsv.simplysats.core.model.ScanProgress(),
    /** Why the restore scan did not read everything, or null when it did: the wallet can still be kept and checked again. */
    val scanNotice: io.github.rexstarbsv.simplysats.core.ledger.Notice? = null,
    /** How many sources the restore scan asked (0 before it ran). */
    val scanSources: Int = 0,
    /** The scan finished and the result screen waits for "Continue": with a single source the count is read first. */
    val scanHold: Boolean = false,
    /** The minimum of sources was 1 when the scan ran. */
    val scanSingleSource: Boolean = false,
    val xpub: String = "",
    /** Watch a wallet: the camera is open to read an xpub QR. */
    val scanningXpub: Boolean = false,
    val lockKind: LockKind = LockKind.PIN,
    val waitSeconds: Int = 0,
    val error: SetupError? = null,
    /** Restoring from a backup file: the wallet being restored now, its place in the list, and whether its words came from the file. */
    val fileName: String = "",
    val fileIndex: Int = 0,
    val fileTotal: Int = 0,
    val fromFile: Boolean = false,
    /** Names of level 2 wallets from the file that came back watching only, because the file had no word count or 25th-word answer for them. */
    val fileNoWordShape: List<String> = emptyList(),
    /** Level 2: the radios that are on now. Words are shown or typed only while this is empty. */
    val radiosOn: List<Radio> = emptyList(),
    /** Setup was stopped because the app left the screen while words or a restore were in progress. Shown once on the first step. */
    val stopped: Boolean = false,
) {
    /** Level 2 at a step that shows or takes words, with a radio on: the screen is covered and the flow waits. */
    val covered: Boolean get() = level == ColdLevel.TWO && step in RADIO_STEPS && radiosOn.isNotEmpty()

    /** Level 2 after the words are wiped (lock, restore scan, done): the radios may come back on. */
    val radiosMayComeBack: Boolean get() = level == ColdLevel.TWO && step in AFTER_WORDS_STEPS

    /** How many rolls dice-only mode needs for the chosen word count. */
    val diceNeeded: Int get() = DiceOnly.minRolls(wordCount)
    val diceCount: Int get() = DiceEntropy.cleanRolls(dice).length

    /** The 25th word starts or ends with a space. BIP 39 keeps it as part of the word, so the screen warns. */
    val passphraseEdgeSpace: Boolean get() = usePassphrase && Bip39Word.hasEdgeSpace(passphrase)

    /** The words, the 25th word, the rolls and the password are never printed. */
    override fun toString(): String = "SetupState(step=$step, level=$level, error=$error)"
}

private fun LockError.toSetupError(): SetupError = when (this) {
    LockError.PIN_TOO_SHORT -> SetupError.PIN_SHORT
    LockError.PIN_TOO_SHORT_FOR_KEYS -> SetupError.PIN_SHORT_KEYS
    LockError.STORAGE_FAILED -> SetupError.SAVE_FAILED
    LockError.PIN_NOT_DIGITS -> SetupError.PIN_NOT_DIGITS
    LockError.PASSWORD_TOO_SHORT -> SetupError.PASSWORD_SHORT
    LockError.PASSWORD_COMMON -> SetupError.PASSWORD_COMMON
    LockError.PASSWORD_SEQUENCE -> SetupError.PASSWORD_SEQUENCE
    LockError.PIN_COMMON -> SetupError.PIN_COMMON
    LockError.PIN_SEQUENCE -> SetupError.PIN_SEQUENCE
    LockError.TOO_LONG -> SetupError.LOCK_TOO_LONG
}

@Suppress("unused")
private fun SetupState.storageError(p: StorageProblem): SetupError = when (p) {
    StorageProblem.LOST -> SetupError.STORAGE_LOST
    StorageProblem.NEWER_VERSION -> SetupError.STORAGE_NEWER
    StorageProblem.BUSY -> SetupError.STORAGE_BUSY
}

class SetupViewModel(
    private val s: Services,
    /** A restore from a file merges its address book and notes into these (what is here stays). Memory for the gallery and the tests. */
    private val addressBook: AddressBookStore = MemoryAddressBookStore(),
    private val txNotes: TxNoteStore = MemoryTxNoteStore(),
    /** A restore writes the file's frozen coins into every restored wallet's set (a union). Memory for the gallery and the tests. */
    private val frozen: FrozenCoinsStore = MemoryFrozenCoinsStore(),
) : Store<SetupState>(SetupState()), Wipeable {
    val finished: Boolean get() = state.step == SetupStep.DONE

    /** The backup file being opened. Its records are zeroed when setup ends, is abandoned or the app goes to the background. */
    val opener = BackupOpenViewModel(s, keepRecords = true)
    /** The enrolment of an offline signer. When its key check passes the wallet is made and setup goes on to the lock and Home. */
    val signer = SignerEnrolViewModel(s, onCreated = { w -> signerCreated(w) })
    private var signerFromOptions = false

    private var queue = ArrayDeque<BackupWallet>()
    private var queueOpen = false

    /** The PIN or password typed for the first wallet of a file, kept in memory only until the file's last wallet. */
    private var queueSecret: String? = null
    private var saved = 0

    private val diceMax = 500

    private fun at(step: SetupStep) = state.step == step

    /** True, with the error set, when this app is flagged as a copy: nothing that makes a wallet or takes words goes on. */
    private fun copyRefused(): Boolean {
        if (!s.copyGate.refuses) return false
        update { it.copy(error = SetupError.COPY_REFUSED) }
        return true
    }

    /** Reads the radios; the screen calls it about twice a second while a level 2 setup is open. Nothing is ever switched. */
    fun radioTick() {
        val on = s.radios.read().on()
        if (on != state.radiosOn) update { it.copy(radiosOn = on) }
    }

    /** Level 2 only: true when every radio is off. Otherwise the error is set and the step does not move. */
    private fun radiosQuiet(): Boolean {
        if (state.level != ColdLevel.TWO) return true
        radioTick()
        if (state.radiosOn.isEmpty()) return true
        update { it.copy(error = SetupError.RADIOS_ON) }
        return false
    }

    fun chooseNew() {
        if (at(SetupStep.CHOOSE) && !copyRefused()) update { it.copy(step = SetupStep.NEW_OPTIONS, error = null, stopped = false) }
    }

    /** "Import from SimplyCash" with no wallet yet: the same new wallet, then the import screen. */
    fun chooseImport() {
        if (at(SetupStep.CHOOSE) && !copyRefused()) update { it.copy(step = SetupStep.NEW_OPTIONS, thenImport = true, error = null, stopped = false) }
    }

    fun chooseRestore() {
        if (at(SetupStep.CHOOSE) && !copyRefused()) update { it.copy(step = SetupStep.RESTORE_WORDS, typed = List(it.wordCount) { "" }, error = null, stopped = false) }
    }

    fun chooseWatch() {
        if (at(SetupStep.CHOOSE)) goWatch()
    }

    /** Restore a level 3 wallet with an existing signer: the same enrolment as for a new one. */
    fun chooseSigner() {
        if (!Level3.enabled || !at(SetupStep.CHOOSE) || copyRefused()) return
        signerFromOptions = false
        goSigner()
    }

    private fun goSigner() {
        if (!Level3.enabled) return
        signer.begin()
        update { it.copy(step = SetupStep.SIGNER, level = ColdLevel.THREE, error = null, stopped = false) }
    }

    private fun signerCreated(w: io.github.rexstarbsv.simplysats.core.model.WalletInfo) {
        if (!at(SetupStep.SIGNER)) return
        update { it.copy(walletId = w.id, level = ColdLevel.THREE, usePassphrase = false, error = null) }
        afterWallet()
    }

    fun chooseFile() {
        if (!at(SetupStep.CHOOSE) || copyRefused()) return
        opener.reset()
        update { it.copy(step = SetupStep.FILE, error = null, stopped = false) }
    }

    /**
     * The chosen wallets of the opened file are restored one after the other. Nothing here calls the network: each wallet that is
     * saved is owed the two-operator restore check, which runs at the next online moment, as for a restore from words.
     */
    fun restoreChosen() {
        if (!at(SetupStep.FILE) || opener.state.phase != OpenPhase.SHOWN) return
        val records = opener.chosenRecords()
        if (records.isEmpty()) return
        if (records.any { it.kind == BackupKind.WORDS } && copyRefused()) return opener.wipe()
        if (records.any { it.kind == BackupKind.WORDS } && !s.wallets.mayHoldKeys()) {
            return update { it.copy(error = SetupError.KEYS_NEED_NEWER_ANDROID) }
        }
        fileBook = opener.fileAddressBook()
        fileNotes = opener.fileTxNotes()
        fileFrozen = opener.fileFrozenCoins()
        queue = ArrayDeque(records)
        queueOpen = true
        saved = 0
        skipReason = null
        update { it.copy(fileTotal = records.size, fileIndex = 0, fileNoWordShape = emptyList(), error = null) }
        nextRecord()
    }

    private fun levelOf(rec: BackupWallet): ColdLevel = if (rec.coldLevel == 2) ColdLevel.TWO else ColdLevel.ONE

    private var currentRecord: BackupWallet? = null

    private fun nextRecord() {
        val rec = queue.removeFirstOrNull()
        if (rec == null) return endFileRestore()
        currentRecord = rec
        update { it.copy(fileIndex = it.fileIndex + 1, fileName = rec.name, fromFile = true, error = null) }
        when (rec.kind) {
            BackupKind.WATCH -> {
                val shape = if (rec.coldLevel == 2) rec.paper else null
                val w = if (shape != null) s.wallets.addLevelTwo(rec.xpub.orEmpty(), shape.wordCount, shape.uses25thWord) else s.wallets.addWatch(rec.xpub.orEmpty())
                if (w == null) {
                    skipReason = SetupError.XPUB_INVALID
                    return nextRecord()
                }
                s.wallets.rename(w.id, rec.name.take(Vault.MAX_NAME).trim())
                val level = if (shape != null) ColdLevel.TWO else ColdLevel.THREE
                update { it.copy(walletId = w.id, level = level, usePassphrase = false, error = null) }
                afterWallet()
            }
            BackupKind.WORDS ->
                if (rec.hasPassphrase) {
                    update { it.copy(step = SetupStep.FILE_PASSPHRASE, level = levelOf(rec), usePassphrase = true, passphrase = "", passphraseConfirm = "", seal = null, receiveAddress = null, addressSeal = null) }
                } else {
                    beginWords(rec, null)
                }
        }
    }

    private fun beginWords(rec: BackupWallet, pass: String?) {
        if (copyRefused()) return stopQueue()
        val level = levelOf(rec)
        val words = String(rec.words ?: CharArray(0)).split(" ")
        val w = s.wallets.beginFromFile(words, pass, level, rec.name)
        if (w == null) {
            skipReason = SetupError.WORDS_INVALID
            return nextRecord()
        }
        update {
            it.copy(
                step = SetupStep.WORDS, walletId = w.id, level = level, usePassphrase = pass != null,
                shownWords = s.backup.words(w.id).orEmpty(), pathLine = s.backup.pathLine(w.id), seal = w.seal,
                passphrase = "", passphraseConfirm = "", typedPassphrase = "", diceDigest = "", error = null,
            )
        }
    }

    /** The 25th word of a wallet from the file, typed twice. Its seal is shown next so the user can compare it with the paper. */
    fun submitFilePassphrase() {
        if (!at(SetupStep.FILE_PASSPHRASE)) return
        val st = state
        val rec = currentRecord ?: return
        if (st.passphrase.isEmpty()) return update { it.copy(error = SetupError.PASSPHRASE_EMPTY) }
        if (!Bip39Word.restoreWordAccepted(st.passphrase, st.passphraseConfirm)) return update { it.copy(error = SetupError.PASSPHRASE_MISMATCH) }
        val seal = s.wallets.previewRestore(String(rec.words ?: CharArray(0)).split(" "), st.passphrase)
            ?: return update { it.copy(error = SetupError.WORDS_INVALID) }
        val first = firstAddress(String(rec.words ?: CharArray(0)).split(" "), st.passphrase)
            ?: return update { it.copy(error = SetupError.WORDS_INVALID) }
        update { it.copy(seal = seal, receiveAddress = first.first, addressSeal = first.second, error = null) }
    }

    /** The first receive address of the account and its seal, worked out here from the words and the 25th word. No network. */
    private fun firstAddress(words: List<String>, passphrase: String): Pair<String, Seal>? = try {
        val xpub = Keygen.account(words.joinToString(" "), passphrase).xpub()
        val address = WatchOnly.receiveAddress(xpub, 0, Address.P2PKH_MAINNET)
        address to s.seals.address(address)
    } catch (e: Exception) {
        null
    }

    /** The user compared the seal and goes on: the words are shown once, then the gate follows. */
    fun confirmFilePassphrase() {
        if (!at(SetupStep.FILE_PASSPHRASE) || state.seal == null) return
        val rec = currentRecord ?: return
        update { it.copy(receiveAddress = null, addressSeal = null) }
        beginWords(rec, state.passphrase)
    }

    /** Back to retyping the 25th word, or, from the first screen of it, to the list. */
    private fun backFromFilePassphrase() {
        if (state.seal != null) return update { it.copy(seal = null, receiveAddress = null, addressSeal = null, error = null) }
        stopQueue()
        update { it.copy(step = SetupStep.FILE, passphrase = "", passphraseConfirm = "", usePassphrase = false, fromFile = false, error = null) }
    }

    private fun stopQueue() {
        queue.clear()
        queueOpen = false
        queueSecret = null
        currentRecord = null
    }

    private fun endFileRestore() {
        val any = saved > 0
        // A file restored onto a phone that already holds all of its wallets must still bring back the file's address book,
        // transaction notes and frozen coins, so a user who reinstalled and re-added their watch wallets does not silently
        // lose that metadata. Merge the file's user data whenever nothing was saved only because every wallet was a duplicate.
        val hasUserData = fileBook.isNotEmpty() || fileNotes.isNotEmpty() || fileFrozen.isNotEmpty()
        val duplicatesOnly = skipReason == null || skipReason == SetupError.DUPLICATE
        stopQueue()
        if (any || (hasUserData && duplicatesOnly)) {
            mergeFileLists()
            opener.wipe()
            update { it.copy(step = SetupStep.DONE, fromFile = false, error = null) }
        } else {
            val why = skipReason ?: SetupError.DUPLICATE
            update { it.copy(step = SetupStep.FILE, fromFile = false, error = why) }
        }
    }

    private var skipReason: SetupError? = null

    /** The address book and notes of the file being restored: not secret, kept only until the restore ends. */
    private var fileBook: List<BackupPayee> = emptyList()
    private var fileNotes: List<BackupTxNote> = emptyList()
    private var fileFrozen: List<BackupFrozenCoin> = emptyList()

    /**
     * Once a wallet of the file is saved, the file's address book and notes join the ones on the phone: a union, and an entry
     * that is already here (same kind and value, same txid) is kept as it is. A failure to save them never undoes the restore.
     */
    private fun mergeFileLists() {
        val book = fileBook
        val notes = fileNotes
        val coins = fileFrozen
        fileBook = emptyList()
        fileNotes = emptyList()
        fileFrozen = emptyList()
        if (book.isNotEmpty()) runCatching { addressBook.save(UserListMerge.payees(addressBook.load(), book)) }
        if (notes.isNotEmpty()) runCatching { txNotes.save(UserListMerge.notes(txNotes.load(), notes)) }
        // The flat frozen list has no wallet id, so it goes into EVERY wallet on the phone, not just the freshly-saved ones: a
        // wallet already here as a duplicate of a restored one is covered too, and an outpoint a wallet does not own is inert at
        // the spend filter (a UTXO outpoint is globally unique, so it can only ever match its real owner).
        if (coins.isNotEmpty()) for (id in s.wallets.wallets().map { it.id }) runCatching { frozen.save(id, UserListMerge.frozen(frozen.load(id).orEmpty(), coins)) }
    }

    private fun goWatch() = update { it.copy(step = SetupStep.WATCH, error = null, stopped = false) }

    /** Whether this phone may create or restore a wallet that holds spendable keys. */
    val keysAllowed: Boolean get() = s.wallets.mayHoldKeys()
    val lockIsSet: Boolean get() = s.lock.isSet
    val existingLockKind: LockKind? get() = s.lock.kind

    /** The level is chosen on the options or the restore words and nowhere else, so a later call cannot change what is saved. */
    fun setLevel(level: ColdLevel) {
        if (state.step != SetupStep.NEW_OPTIONS && state.step != SetupStep.RESTORE_WORDS) return
        if (level == ColdLevel.THREE && !Level3.enabled) return
        update { it.copy(level = level, error = null) }
        if (level == ColdLevel.TWO) {
            radioTick()
            // words typed before level 2 was chosen were typed with a radio possibly on: they are dropped
            if (state.step == SetupStep.RESTORE_WORDS && state.typed.any { it.isNotEmpty() }) {
                update { it.copy(typed = List(it.wordCount) { "" }, passphrase = "", passphraseConfirm = "") }
            }
        }
    }

    fun setDiceOnly(on: Boolean) = update { it.copy(diceOnly = on, error = null) }
    fun setUseFingerprint(on: Boolean) = update { it.copy(useFingerprint = on) }

    /** Whether the phone may offer the fingerprint add-on when the lock is first set. */
    val fingerprintOffered: Boolean get() = s.lock.hasSecureHardware && !s.lock.isSet
    fun setLockKind(kind: LockKind) = update { it.copy(lockKind = kind, password = "", passwordConfirm = "", error = null) }

    /** The way out of the Android 11 line: from the options or the restore words, go to a watch-only wallet. */
    fun useWatchOnly() {
        if (state.step == SetupStep.NEW_OPTIONS || state.step == SetupStep.RESTORE_WORDS) {
            update { it.copy(level = ColdLevel.THREE, typed = emptyList(), error = null) }
            goWatch()
        }
    }

    private fun keysRefused(): Boolean = state.level == ColdLevel.ONE && !s.wallets.mayHoldKeys()

    fun setWordCount(n: Int) {
        val allowed = if (state.step == SetupStep.RESTORE_WORDS) RESTORE_WORD_COUNTS else NEW_WORD_COUNTS
        if (n !in allowed) return
        update { it.copy(wordCount = n, typed = if (it.step == SetupStep.RESTORE_WORDS) List(n) { "" } else it.typed) }
    }

    fun setDice(text: String) = update { it.copy(dice = text.filter { c -> c in '1'..'6' }.take(diceMax)) }
    fun setUsePassphrase(on: Boolean) = update { it.copy(usePassphrase = on, error = null) }
    fun setPassphrase(text: String) { if (!s.copyGate.refuses) update { it.copy(passphrase = text, error = null) } }
    fun setPassphraseConfirm(text: String) = update { it.copy(passphraseConfirm = text, error = null) }
    fun setTypedPassphrase(text: String) { if (!s.copyGate.refuses) update { it.copy(typedPassphrase = text, error = null) } }
    fun setPassword(text: String) = update { it.copy(password = text, error = null) }
    fun setPasswordConfirm(text: String) = update { it.copy(passwordConfirm = text, error = null) }
    fun setXpub(text: String) = update { it.copy(xpub = text.trim(), error = null) }

    /** The camera for an xpub QR is opened or closed (only at the Watch step). A scanned text lands in the field, to be checked at Next. */
    fun scanXpub(on: Boolean) {
        if (state.step == SetupStep.WATCH) update { it.copy(scanningXpub = on) }
    }

    fun scannedXpub(text: String) {
        if (state.step == SetupStep.WATCH) update { it.copy(xpub = text.trim(), scanningXpub = false, error = null) }
    }

    fun setWord(index: Int, text: String) {
        val st = state
        if (index !in st.typed.indices || s.copyGate.refuses) return
        val list = st.typed.toMutableList()
        list[index] = text.trim().lowercase()
        update { it.copy(typed = list, error = null) }
    }

    fun suggestions(index: Int): List<String> {
        val w = state.typed.getOrNull(index).orEmpty()
        if (w.isEmpty() || s.words.contains(w)) return emptyList()
        return s.words.suggest(w)
    }

    fun openDiceInfo() {
        if (!at(SetupStep.NEW_OPTIONS)) return
        update { it.copy(step = SetupStep.DICE_INFO, error = null) }
    }

    fun nextFromOptions() {
        if (!at(SetupStep.NEW_OPTIONS) || copyRefused()) return
        if (state.level == ColdLevel.THREE) {
            signerFromOptions = true
            goSigner()
        } else if (keysRefused()) update { it.copy(error = SetupError.KEYS_NEED_NEWER_ANDROID) }
        else if (state.diceOnly && state.diceCount < state.diceNeeded) update { it.copy(error = SetupError.DICE_TOO_FEW) }
        else if (!radiosQuiet()) Unit
        else update { it.copy(step = SetupStep.PASSPHRASE, error = null) }
    }

    fun nextFromPassphrase() {
        if (!at(SetupStep.PASSPHRASE) || copyRefused() || !radiosQuiet()) return
        val st = state
        val pass = if (st.usePassphrase) st.passphrase else null
        if (st.usePassphrase) {
            if (st.passphrase.isEmpty()) return update { it.copy(error = SetupError.PASSPHRASE_EMPTY) }
            if (st.passphrase != st.passphraseConfirm) return update { it.copy(error = SetupError.PASSPHRASE_MISMATCH) }
        }
        s.wallets.discardUnpassed()
        val w = s.wallets.beginNew(NewWalletRequest(st.level, st.wordCount, pass, st.dice.ifEmpty { null }, st.diceOnly))
        update {
            it.copy(
                step = SetupStep.WORDS,
                diceDigest = if (st.diceOnly) Hex.encode(DiceEntropy.userEntropy(st.dice)) else "",
                walletId = w.id,
                shownWords = s.backup.words(w.id).orEmpty(),
                pathLine = s.backup.pathLine(w.id),
                seal = w.seal,
                error = null,
            )
        }
    }

    fun nextFromWords() {
        if (!at(SetupStep.WORDS) || !radiosQuiet()) return
        update { it.copy(step = SetupStep.GATE, typed = List(it.shownWords.size) { "" }, typedPassphrase = "", error = null) }
    }

    /** The only way to open the gate: the typed words must derive the wallet's own account. */
    fun submitGate() {
        if (!at(SetupStep.GATE) || copyRefused() || !radiosQuiet()) return
        val st = state
        val id = st.walletId ?: return
        val err = checkTyped(st)
        if (err != null) return update { it.copy(error = err) }
        if (st.usePassphrase && st.typedPassphrase.isEmpty()) return update { it.copy(error = SetupError.PASSPHRASE_EMPTY) }
        val pass = if (st.usePassphrase) st.typedPassphrase else null
        if (!s.gate.verify(id, st.typed, pass)) return update { it.copy(error = SetupError.MISMATCH) }
        update { it.copy(typed = emptyList(), typedPassphrase = "", shownWords = emptyList(), dice = "", diceDigest = "", error = null) }
        afterWallet()
    }

    private fun checkTyped(st: SetupState): SetupError? {
        if (st.typed.isEmpty() || st.typed.any { it.isEmpty() }) return SetupError.WORDS_INCOMPLETE
        if (st.typed.any { !s.words.contains(it) }) return SetupError.WORD_UNKNOWN
        return null
    }

    /**
     * The wallet is ready to be saved. The app lock is always set, so a first wallet sets it here. A level 1
     * wallet also needs the typed PIN or password to seal its words. Others are saved at once.
     */
    private fun afterWallet() {
        val typed = queueSecret
        if (!s.lock.isSet || typed == null) update { it.copy(step = SetupStep.PASSWORD, error = null) }
        else save(typed)
    }

    private fun save(secret: String?) {
        val id = state.walletId ?: return
        when (val r = s.wallets.commit(id, secret)) {
            is CommitResult.Saved -> {
                saved++
                queueSecret = if (queueOpen) secret else null
                if (queueOpen) s.ledger.deferRestore(r.wallet.id)
                val noShape = currentRecord?.let { queueOpen && it.kind == BackupKind.WATCH && it.coldLevel == 2 && it.paper == null }
                update {
                    it.copy(
                        password = "", passwordConfirm = "", currentSecret = "", walletId = r.wallet.id, error = null,
                        fileNoWordShape = if (noShape == true) it.fileNoWordShape + r.wallet.title else it.fileNoWordShape,
                    )
                }
                if (queueOpen) nextRecord() else update { it.copy(step = SetupStep.DONE) }
            }
            CommitResult.Duplicate -> if (queueOpen) {
                // a wallet from the file that is already here is skipped; the file's frozen coins still reach it because mergeFileLists fans them into every wallet on the phone
                s.wallets.discardUnpassed()
                skipReason = SetupError.DUPLICATE
                update { it.copy(password = "", passwordConfirm = "", error = null) }
                nextRecord()
            } else update { it.copy(step = SetupStep.PASSWORD, error = SetupError.DUPLICATE) }
            CommitResult.LockTooWeak -> update {
                it.copy(step = SetupStep.STRENGTHEN, currentSecret = secret.orEmpty(), password = "", passwordConfirm = "", lockKind = LockKind.PASSWORD, error = null)
            }
            is CommitResult.CannotOpen -> update {
                it.copy(step = SetupStep.PASSWORD, password = "", error = it.storageError(r.problem))
            }
            CommitResult.WrongSecret -> update { it.copy(step = SetupStep.PASSWORD, password = "", error = SetupError.LOCK_WRONG) }
            is CommitResult.Throttled ->
                update { it.copy(step = SetupStep.PASSWORD, password = "", waitSeconds = r.waitSeconds, error = SetupError.LOCK_THROTTLED) }
            CommitResult.NeedsNewerAndroid -> update { it.copy(step = SetupStep.PASSWORD, error = SetupError.KEYS_NEED_NEWER_ANDROID) }
            CommitResult.NoLock, CommitResult.Failed -> update { it.copy(step = SetupStep.PASSWORD, error = SetupError.SAVE_FAILED) }
        }
    }

    /** Sets the app lock on a first run, or asks for the existing one, then saves the wallet. */
    fun submitPassword() {
        if (!at(SetupStep.PASSWORD)) return
        val st = state
        if (s.lock.isSet) {
            if (st.password.isEmpty()) return update { it.copy(error = SetupError.LOCK_WRONG) }
            return save(st.password)
        }
        // a lock that will guard keys on the phone has the stronger floor from the start
        val forKeys = st.level == ColdLevel.ONE
        val floor = LockRules.check(st.lockKind, st.password, forKeys)
        if (floor != null) return update { it.copy(error = floor.toSetupError()) }
        if (st.password != st.passwordConfirm) return update { it.copy(error = SetupError.PASSWORD_MISMATCH) }
        val err = s.lock.setSecret(st.lockKind, st.password, forKeys)
        if (err != null) return update { it.copy(error = err.toSetupError()) }
        save(st.password)
        // the fingerprint is an add-on to the lock just set, and the typed secret is what switches it on
        if (st.useFingerprint && s.lock.hasSecureHardware && (state.step == SetupStep.DONE || saved > 0)) s.lock.setFingerprint(st.password, true)
    }

    /**
     * The lock set so far (a 6 digit PIN, say) is too weak to guard the words of a level 1 wallet. The user types a
     * stronger one: a password of 8 or more characters, or a PIN of 10 or more digits. The lock changes, then the wallet is saved.
     */
    fun submitStronger() {
        if (!at(SetupStep.STRENGTHEN)) return
        val st = state
        val floor = LockRules.check(st.lockKind, st.password, forKeys = true)
        if (floor != null) return update { it.copy(error = floor.toSetupError()) }
        if (st.password != st.passwordConfirm) return update { it.copy(error = SetupError.PASSWORD_MISMATCH) }
        when (val r = s.lock.change(st.currentSecret, st.lockKind, st.password)) {
            is VaultOutcome.Done -> save(st.password)
            is VaultOutcome.Invalid -> update { it.copy(error = r.error.toSetupError()) }
            VaultOutcome.WrongSecret -> update { it.copy(step = SetupStep.PASSWORD, currentSecret = "", password = "", passwordConfirm = "", error = SetupError.LOCK_WRONG) }
            is VaultOutcome.Throttled ->
                update { it.copy(step = SetupStep.PASSWORD, currentSecret = "", password = "", passwordConfirm = "", waitSeconds = r.waitSeconds, error = SetupError.LOCK_THROTTLED) }
            is VaultOutcome.Refused -> update { it.copy(error = SetupError.SAVE_FAILED) }
        }
    }

    /** True on a phone before Android 11: words typed into a level 2 wallet go into a phone without security updates. */
    val oldPhoneWarning: Boolean get() = !s.wallets.mayHoldKeys()

    fun submitRestoreWords() {
        if (!at(SetupStep.RESTORE_WORDS) || copyRefused() || !radiosQuiet()) return
        val st = state
        val err = checkTyped(st)
        if (err != null) return update { it.copy(error = err) }
        if (st.usePassphrase) {
            if (st.passphrase.isEmpty()) return update { it.copy(error = SetupError.PASSPHRASE_EMPTY) }
            if (!Bip39Word.restoreWordAccepted(st.passphrase, st.passphraseConfirm)) {
                return update { it.copy(error = SetupError.PASSPHRASE_MISMATCH) }
            }
        }
        if (keysRefused()) return update { it.copy(error = SetupError.KEYS_NEED_NEWER_ANDROID) }
        val seal = s.wallets.previewRestore(st.typed, if (st.usePassphrase) st.passphrase else null)
            ?: return update { it.copy(error = SetupError.WORDS_INVALID) }
        val first = if (st.usePassphrase) firstAddress(st.typed, st.passphrase) ?: return update { it.copy(error = SetupError.WORDS_INVALID) } else null
        update { it.copy(step = SetupStep.RESTORE_SEAL, seal = seal, receiveAddress = first?.first, addressSeal = first?.second, error = null) }
    }

    fun confirmRestoreSeal() {
        if (!at(SetupStep.RESTORE_SEAL) || copyRefused() || !radiosQuiet()) return
        val st = state
        val w = s.wallets.commitRestore(st.typed, if (st.usePassphrase) st.passphrase else null, st.level)
        update {
            it.copy(
                step = SetupStep.RESTORE_SCAN, walletId = w.id, typed = emptyList(), receiveAddress = null, addressSeal = null,
                passphrase = "", passphraseConfirm = "", scanPercent = 0,
            )
        }
    }

    fun tickScan() {
        if (state.step != SetupStep.RESTORE_SCAN) return
        update { it.copy(scanPercent = minOf(100, it.scanPercent + 20)) }
    }

    /**
     * The restore scan: two operators for every address, on until 20 unused follow the last used one (blocking, so
     * the screen runs it off the main thread). A scan that cannot read everything says why and waits for a choice.
     */
    fun runRestoreScan() {
        val id = state.walletId
        if (state.step != SetupStep.RESTORE_SCAN || id == null || state.scanRunning) return
        val declined = {
            update { it.copy(scanRunning = false, scanPercent = 100, scanNotice = io.github.rexstarbsv.simplysats.core.ledger.Notice.NO_ROUTE) }
        }
        if (!s.net.ensure(::runRestoreScan, declined)) return
        scanStartedAt = s.clock()
        update {
            it.copy(
                scanRunning = true, scanNotice = null, scanPercent = 0, scanHold = false, scanSingleSource = s.net.state.singleSource,
                scanProgress = io.github.rexstarbsv.simplysats.core.model.ScanProgress(),
            )
        }
        if (retryRoute) {
            retryRoute = false
            s.wallets.retryRoute()
            s.net.awaitTor()
        }
        s.ledger.restore(id)
        val status = s.ledger.status(id)
        val notice = status.notice
        val clean = notice == io.github.rexstarbsv.simplysats.core.ledger.Notice.NONE || notice == io.github.rexstarbsv.simplysats.core.ledger.Notice.PARTIAL   // a pass that set something aside read the rest: Home lists it
        update {
            it.copy(
                scanRunning = false, scanPercent = 100, scanSources = status.restoreSources,
                scanNotice = notice.takeIf { !clean },
                scanHold = clean && s.net.state.singleSource, scanSingleSource = s.net.state.singleSource,
            )
        }
    }

    /** What the progress line of the running restore scan shows now. */
    fun scanUi(nowMillis: Long): ScanUi = state.walletId?.let { scanUi(s.ledger.status(it), nowMillis) } ?: ScanUi.Idle

    /** "Cancel" on the restore scan: it stops incomplete, blames nobody, and the wallet can retry or continue. */
    fun cancelRestoreScan() { state.walletId?.let { s.ledger.cancel(it) } }

    /** Keeps the wallet though the scan could not read everything: the figures come with a later check. */
    fun continueAnyway() {
        if (state.step != SetupStep.RESTORE_SCAN || state.scanRunning || state.scanPercent < 100) return
        state.walletId?.let { s.ledger.deferRestore(it) }
        afterWallet()
    }

    @Volatile
    private var scanStartedAt = 0L

    /** Reads the running scan's counters and the clock into [SetupState.scanProgress]; the screen calls it every few seconds. */
    fun refreshScanProgress() {
        val id = state.walletId
        if (state.step != SetupStep.RESTORE_SCAN || !state.scanRunning || id == null) return
        val status = s.ledger.status(id)
        val seconds = ((s.clock() - scanStartedAt) / 1000).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        update { it.copy(scanProgress = it.scanProgress.with(status.checkedReceive, status.checkedChange, seconds)) }
    }

    /** Set by a retry: the next scan starts Tor again first when it is down, and waits for the outcome. */
    @Volatile
    private var retryRoute = false

    fun retryRestoreScan() {
        if (state.step != SetupStep.RESTORE_SCAN || state.scanRunning) return
        retryRoute = true
        update { it.copy(scanPercent = 0, scanNotice = null, scanHold = false) }
    }

    fun finishScan() {
        if (state.step == SetupStep.RESTORE_SCAN && state.scanPercent >= 100) {
            update { it.copy(scanHold = false) }
            afterWallet()
        }
    }

    fun submitWatch() {
        if (!at(SetupStep.WATCH)) return
        val w = s.wallets.addWatch(state.xpub)
        if (w == null) return update { it.copy(error = SetupError.XPUB_INVALID) }
        update { it.copy(walletId = w.id, xpub = "", level = ColdLevel.THREE, error = null) }
        afterWallet()
    }

    /** Steps back. Returns false at the first screen or where going back is not allowed. */
    /** The note about level 2 wallets that came back watching only was read: the setup may close. */
    fun noShapeNoted() {
        if (state.step == SetupStep.DONE) update { it.copy(fileNoWordShape = emptyList()) }
    }

    fun back(): Boolean {
        val st = state
        val to = when (st.step) {
            SetupStep.CHOOSE, SetupStep.DONE, SetupStep.PASSWORD, SetupStep.STRENGTHEN, SetupStep.RESTORE_SCAN -> return false
            SetupStep.FILE -> {
                opener.reset()
                SetupStep.CHOOSE
            }
            SetupStep.FILE_PASSPHRASE -> {
                backFromFilePassphrase()
                return true
            }
            SetupStep.NEW_OPTIONS, SetupStep.RESTORE_WORDS, SetupStep.WATCH -> SetupStep.CHOOSE
            SetupStep.SIGNER -> {
                // nothing was saved before the key check passed: leaving throws the enrolment away
                signer.reset()
                if (signerFromOptions) SetupStep.NEW_OPTIONS else SetupStep.CHOOSE
            }
            SetupStep.DICE_INFO -> {
                update { it.copy(step = SetupStep.NEW_OPTIONS) }
                return true
            }
            SetupStep.PASSPHRASE -> SetupStep.NEW_OPTIONS
            SetupStep.WORDS -> {
                // words read from a file are shown once; the way out is to abandon the restore, not to step back
                if (st.fromFile) return false
                s.wallets.discardUnpassed()
                SetupStep.PASSPHRASE
            }
            SetupStep.GATE -> SetupStep.WORDS
            SetupStep.RESTORE_SEAL -> SetupStep.RESTORE_WORDS
        }
        update {
            it.copy(
                step = to, error = null, receiveAddress = null, addressSeal = null,
                thenImport = it.thenImport && to != SetupStep.CHOOSE,
                // coming back from the seal check keeps the typed words, so one wrong word can be fixed
                typed = if (to == SetupStep.RESTORE_WORDS) (if (st.step == SetupStep.RESTORE_SEAL) it.typed else List(it.wordCount) { "" }) else emptyList(),
                typedPassphrase = "",
                shownWords = if (to == SetupStep.WORDS) it.shownWords else if (to == SetupStep.PASSPHRASE) emptyList() else it.shownWords,
            )
        }
        return true
    }

    /**
     * Called when the user abandons setup. Drops any wallet that has not passed its gate. [leftScreen] is true when the app
     * went to the background: if words or a restore were in progress, the first step then says setup was stopped.
     */
    fun abandon(leftScreen: Boolean = false) {
        val interrupted = leftScreen && state.step in INTERRUPTED_STEPS
        signer.reset()
        s.wallets.discardUnpassed()
        stopQueue()
        opener.reset()
        state = SetupState(stopped = interrupted)
    }

    /** The app goes to the background: whatever was read from a file is zeroed. */
    override fun wipe() {
        stopQueue()
        opener.wipe()
    }}
