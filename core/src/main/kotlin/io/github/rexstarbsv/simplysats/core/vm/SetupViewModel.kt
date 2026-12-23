// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vm

import io.github.rexstarbsv.simplysats.core.Address
import io.github.rexstarbsv.simplysats.core.Bip39Word
import io.github.rexstarbsv.simplysats.core.Keygen
import io.github.rexstarbsv.simplysats.core.SeedOrigin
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
/**
 * The steps whose work is lost when the app leaves the screen: the words shown or typed back, the restore
 * scan, and the two lock steps that follow them.
 *
 * PASSWORD and STRENGTHEN are in this set because the work is already lost there and nothing said so. A
 * clean two-source scan auto-advances to PASSWORD by itself, so the usual way to reach it is to put the
 * phone down during a multi-minute scan and come back to a display that has timed out. [abandon] then
 * discards the pending wallet, correctly, since nothing is written to the vault before the PIN, but
 * with these steps absent the "Setup was stopped" line was suppressed as well, and a first-run user
 * landed on a bare chooser and concluded the restore had failed. Level 2 makes it worse: that very step
 * prints "You can turn the radios back on", and following it into Settings destroys the restore.
 */
private val INTERRUPTED_STEPS = setOf(
    SetupStep.WORDS, SetupStep.GATE, SetupStep.RESTORE_WORDS, SetupStep.RESTORE_SEAL, SetupStep.RESTORE_SCAN,
    SetupStep.PASSWORD, SetupStep.STRENGTHEN,
)
private val AFTER_WORDS_STEPS = setOf(SetupStep.PASSWORD, SetupStep.STRENGTHEN, SetupStep.RESTORE_SCAN, SetupStep.DONE)


/** A file restore that was stopped before its end: wallets saved, wallets in the file, and whether the file has lists still to bring back. */
data class InterruptedRestore(val saved: Int, val total: Int, val lists: Boolean)

/**
 * An action that would destroy what has been typed, held until the user agrees to it.
 *
 * Four controls used to do this silently, and none of them looks destructive: re-selecting the level
 * already selected, changing level, stepping back from the words, and the system Back gesture at a
 * step whose top bar shows no arrow. Every one of them threw away a phrase somebody was holding on
 * paper in front of them. They all go through here now, so a control added later is destructive only
 * if its author routes it through this deliberately.
 */
sealed interface Discard {
    /** Change the cold level, which clears words typed under the old one. */
    data class ChangeLevel(val to: ColdLevel) : Discard

    /** Step back from the typed words. */
    data object BackFromWords : Discard

    /** Leave setup entirely from a step with no visible way back: the scan or the lock steps. */
    data object LeaveSetup : Discard

    /** Swap a restore for a watch-only wallet, which has no use for the words. */
    data object WatchOnly : Discard
}

enum class SetupError {
    /** Level 2: a radio is on. Nothing moves until it is off. */
    RADIOS_ON,
    WORDS_INCOMPLETE, WORD_UNKNOWN, MISMATCH, PASSPHRASE_EMPTY, PASSPHRASE_MISMATCH,
    PASSWORD_SHORT, PASSWORD_COMMON, PASSWORD_SEQUENCE, PIN_COMMON, PIN_SEQUENCE, PASSWORD_MISMATCH, XPUB_INVALID,
    PIN_SHORT, PASSWORD_DIGITS_SHORT, PIN_NOT_DIGITS, LOCK_TOO_LONG, LOCK_WRONG, LOCK_THROTTLED,
    STORAGE_LOST, STORAGE_NEWER, STORAGE_BUSY,
    KEYS_NEED_NEWER_ANDROID, WORDS_INVALID, DUPLICATE, SAVE_FAILED, DICE_TOO_FEW,

    /** The phone holds the most wallets it takes; nothing is added until one is removed. */
    WALLET_LIMIT,


    /** More wallets of the file are ticked than there is room for; nothing is written until some are unticked. */
    FILE_TOO_MANY,

    /** The app lock was created but the wallet was not saved, because setup was interrupted inside save. */
    WALLET_LOST_LOCK_SET,

    /** At the backup gate the words match this wallet, but the 25th word does not. */
    GATE_PASSPHRASE_WRONG,

    /** This app is a copy or runs in an unusual place: no wallet is made, no words are taken. See [Services.copy]. */
    COPY_REFUSED,
}

/** Setup may close by itself: nothing is left to read or to retry. */
val SetupState.leavesSetup: Boolean
    get() = step == SetupStep.DONE && fileNoWordShape.isEmpty() && fileSkipped == 0 && fileFailed == 0 && !listsNotSaved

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
    /**
     * What the refused words actually look like, when [error] is [SetupError.WORDS_INVALID]. Read ONLY
     * alongside that error, so a hint from an earlier attempt can never be shown against a later one.
     * Holds no word, only a format name and at most a word position. See [SeedOrigin].
     */
    val originHint: SeedOrigin? = null,
    /**
     * The exact phrase and 25th word the shown seal was computed from, captured when the seal was made.
     * [confirmRestoreSeal] commits THESE, never whatever the fields hold at the moment of the tap: the
     * word setters have no step guard, so a keystroke still in flight when Next was tapped arrived
     * after the seal was computed and a different wallet was committed than the one just confirmed
     * (sweep finding A5).
     */
    /**
     * True when the level now chosen cannot hold keys on this phone, so the restore screen can say so
     * BEFORE any word is typed. It used to arrive only after every field was filled and in the
     * wordlist, because the check sat behind checkTyped, although it depends only on the level and the
     * SDK. Both ways out then destroyed the phrase (B4).
     */
    val keysRefusedHere: Boolean = false,

    /** 1-based positions of typed words that are not on the wordlist, so the fields can be marked. */
    val unknownWords: List<Int> = emptyList(),

    /** Backup gate: 1-based positions of typed boxes that are blank or differ from the shown words. Each clears when its box is edited. */
    val wrongWords: List<Int> = emptyList(),

    /** Backup gate: the typed 25th word is the wrong one (the words themselves are right). Clears when that box is edited. */
    val wrongPassphrase: Boolean = false,

    /** Set while an action that would destroy typed words waits for the user to agree. */
    val pendingDiscard: Discard? = null,
    val sealedTyped: List<String> = emptyList(),
    val sealedPassphrase: String? = null,
    /** Restoring from a backup file: the wallet being restored now, its place in the list, and whether its words came from the file. */
    val fileName: String = "",
    val fileIndex: Int = 0,
    val fileTotal: Int = 0,
    /** Wallets of the file saved so far, and wallets skipped because this phone already held them. */
    val fileSaved: Int = 0,
    val fileSkipped: Int = 0,
    /** Wallets of the file that could not be restored (words or xpub not valid), and the reason of the last one. */
    val fileFailed: Int = 0,
    val fileFailReason: SetupError? = null,
    /** From the press of the save button until the save (of every wallet of a file) has ended: the screen shows the work, not the lock fields. */
    val saving: Boolean = false,
    val fromFile: Boolean = false,
    /** Names of level 2 wallets from the file that came back watching only, because the file had no word count or 25th-word answer for them. */
    val fileNoWordShape: List<String> = emptyList(),
    /** The file's address book, notes or frozen coins could not all be saved: the restore is done for the wallets, the person is told to open the file again. */
    val listsNotSaved: Boolean = false,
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

internal fun LockError.toSetupError(): SetupError = when (this) {
    LockError.PIN_TOO_SHORT -> SetupError.PIN_SHORT
    LockError.STORAGE_FAILED -> SetupError.SAVE_FAILED
    LockError.PIN_NOT_DIGITS -> SetupError.PIN_NOT_DIGITS
    LockError.PASSWORD_TOO_SHORT -> SetupError.PASSWORD_SHORT
    LockError.PASSWORD_DIGITS_TOO_SHORT -> SetupError.PASSWORD_DIGITS_SHORT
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
    StorageProblem.BUSY, StorageProblem.CHANGED_NOW -> SetupError.STORAGE_BUSY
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

    private val queueLock = Any()
    private var queue = ArrayDeque<BackupWallet>()
    @Volatile private var queueOpen = false

    /** The PIN or password typed for the first wallet of a file, kept in memory only until the file's last wallet. */
    private var queueSecret: String? = null

    /**
     * The PIN or password typed when a level 1 wallet of the file turned out to be a duplicate. That refusal comes before the lock is
     * checked, so this was never verified: it is tried on the next wallet that is saved, and a wrong one is refused there as always.
     */
    private var triedSecret: String? = null
    private var saved = 0

    private var queueTotal = 0

    /**
     * "k of n" of a file restore that was stopped halfway (the app left the screen, the lock came). It lives here, not in [SetupState],
     * because the state is wiped with the stop; the next screen shows it until the person closes it ([clearInterrupted]).
     */
    @Volatile private var interruptedAt: InterruptedRestore? = null

    /** Wallets of the running file restore that are saved. [saved] is reset when setup is abandoned; this one only when a restore starts. */
    @Volatile private var restoredTotal = 0
    private var queueHasLists = false

    private fun noteInterrupted() {
        if (queueOpen && queueTotal > 0 && interruptedAt == null) interruptedAt = InterruptedRestore(restoredTotal, queueTotal, queueHasLists)
    }

    /** A wallet finished saving after the stop was noted: the note is made again from the count as it stands now, never added to. */
    private fun noteSavedAfterStop() {
        interruptedAt = InterruptedRestore(restoredTotal, queueTotal, queueHasLists)
    }

    /**
     * What to say about a file restore that was stopped halfway, or null: nothing is said when every wallet is back and the file had no
     * lists to bring back. It stays until the person closes it ([clearInterrupted]), or the wallets are erased.
     */
    val interrupted: InterruptedRestore? get() = interruptedAt?.takeIf { it.saved < it.total || it.lists }

    fun clearInterrupted() {
        interruptedAt = null
    }

    /** Every wallet of the open file is already here and the file has lists to bring back: Restore needs no tick then. */
    val listsOnlyRestore: Boolean
        get() {
            val st = opener.state
            if (st.phase != OpenPhase.SHOWN || st.selected.isNotEmpty()) return false
            val restorable = st.views.filter { it.restorable }
            if (restorable.isEmpty()) return false
            // some wallets of the file are new: lists alone are offered only when there is no room for them
            if (restorable.any { it.onPhone == null } && s.wallets.walletRoom() > 0) return false
            return opener.fileAddressBook().isNotEmpty() || opener.fileTxNotes().isNotEmpty() || opener.fileFrozenCoins().isNotEmpty()
        }

    /** Lists-only is offered because the phone is full while the file also holds wallets that are not here: the screen says so. */
    val listsOnlyPartly: Boolean
        get() = listsOnlyRestore && opener.state.views.any { it.restorable && it.onPhone == null }

    /**
     * Brings back the lists of a file whose wallets are all here. It writes one sealed file per wallet, so it runs as work with the
     * saving state on (the screen calls it off the main thread and shows the working state), and a wipe or lock in the middle stops it:
     * the lists are then merged by the next run of the same file.
     */
    private fun mergeListsOnly() = work {
        update { it.copy(saving = true, error = null) }
        try {
            fileBook = opener.fileAddressBook()
            fileNotes = opener.fileTxNotes()
            fileFrozen = opener.fileFrozenCoins()
            if (stale) return@work
            val listsOk = mergeFileLists()
            opener.wipe()
            // the lists are here: a halfway note of an earlier run no longer has anything to say (but only if they were saved)
            if (listsOk) interruptedAt = null
            update { it.copy(step = SetupStep.DONE, fromFile = false, fileSaved = 0, fileSkipped = 0, fileFailed = 0, listsNotSaved = !listsOk, error = null) }
        } finally {
            update { it.copy(saving = false) }
        }
    }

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

    /**
     * A new wallet is 24 or 12 words. [wordCount] can hold 15, 18 or 21 from a restore the user stepped
     * back out of, and [diceNeeded] is evaluated on every composition of the options screen, outside any
     * level or dice test: DiceOnly.minRolls throws for any other count, inside composition, with no
     * uncaught handler anywhere, so the process died. Three taps from a cold start (B6).
     */
    fun chooseNew() {
        if (at(SetupStep.CHOOSE) && !copyRefused()) {
            update { it.copy(step = SetupStep.NEW_OPTIONS, wordCount = newWordCount(it.wordCount), level = firstLevel, keysRefusedHere = !keysAllowed, error = null, stopped = false) }
            if (!keysAllowed) radioTick()
        }
    }

    /** The level a new or restored wallet starts on: level 2 on a phone before Android 11, which cannot hold a level 1 wallet. */
    private val firstLevel: ColdLevel get() = if (keysAllowed) ColdLevel.ONE else ColdLevel.TWO

    /** [n] when a new wallet may have that many words, else the default 24. */
    private fun newWordCount(n: Int): Int = if (n in NEW_WORD_COUNTS) n else NEW_WORD_COUNTS.first()

    /** "Import from SimplyCash" with no wallet yet: the same new wallet, then the import screen. */
    fun chooseImport() {
        if (at(SetupStep.CHOOSE) && !copyRefused()) {
            update { it.copy(step = SetupStep.NEW_OPTIONS, thenImport = true, wordCount = newWordCount(it.wordCount), level = firstLevel, keysRefusedHere = !keysAllowed, error = null, stopped = false) }
            if (!keysAllowed) radioTick()
        }
    }

    /**
     * Start a restore from a clean slate.
     *
     * Everything a previous visit could have left behind is reset here. A 25th word switched on and
     * typed earlier in the same setup visit used to survive into this restore with the switch still
     * on and both fields filled, so a correct phrase for a wallet with NO 25th word was saved as a
     * wallet that needs one, a wallet its owner can never open again (sweep finding A1). The level
     * survived the same way and could leave a restore at level THREE, where every radio check is
     * skipped because they test for ONE and TWO (A4).
     */
    fun chooseRestore() {
        if (!at(SetupStep.CHOOSE) || copyRefused()) return
        update {
            it.copy(
                step = SetupStep.RESTORE_WORDS, typed = List(it.wordCount) { "" }, error = null, stopped = false,
                usePassphrase = false, passphrase = "", passphraseConfirm = "", typedPassphrase = "",
                level = firstLevel, originHint = null, keysRefusedHere = !keysAllowed,
                unknownWords = emptyList(),
            )
        }
        if (!keysAllowed) radioTick()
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
        // nothing ticked: only the file's lists come back, when there is a reason to (every wallet is here, or there is no room)
        if (records.isEmpty()) {
            if (listsOnlyRestore) mergeListsOnly()
            return
        }
        // wallets already on the phone are not additions; if more are new than there is room for, nothing is written
        if (fileAdditions() > s.wallets.walletRoom()) return update { it.copy(error = SetupError.FILE_TOO_MANY) }
        if (records.any { it.kind == BackupKind.WORDS } && copyRefused()) return opener.wipe()
        if (records.any { it.kind == BackupKind.WORDS } && !s.wallets.mayHoldKeys()) {
            return update { it.copy(error = SetupError.KEYS_NEED_NEWER_ANDROID) }
        }
        fileBook = opener.fileAddressBook()
        fileNotes = opener.fileTxNotes()
        fileFrozen = opener.fileFrozenCoins()
        synchronized(queueLock) { queue = ArrayDeque(records) }
        queueOpen = true
        saved = 0
        restoredTotal = 0
        queueTotal = records.size
        queueHasLists = fileBook.isNotEmpty() || fileNotes.isNotEmpty() || fileFrozen.isNotEmpty()
        interruptedAt = null
        skipReason = null
        // wallets the file holds that this phone already has and the person left unticked are skipped too, and the end says so
        val alreadyHere = opener.state.views.count { it.onPhone != null && it.index !in opener.state.selected }
        update { it.copy(fileTotal = records.size, fileIndex = 0, fileSaved = 0, fileSkipped = alreadyHere, fileFailed = 0, fileFailReason = null, fileNoWordShape = emptyList(), listsNotSaved = false, error = null) }
        nextRecord()
    }

    /** How many of the ticked wallets of the opened file are new to this phone. */
    fun fileAdditions(): Int = opener.state.views.count { it.index in opener.state.selected && it.onPhone == null }

    /** How many more wallets this phone takes. */
    fun walletRoom(): Int = s.wallets.walletRoom()

    /** Wallets of this phone that cannot be opened (they take a place too). */
    fun damagedCount(): Int = s.wallets.damaged().size

    private fun levelOf(rec: BackupWallet): ColdLevel = if (rec.coldLevel == 2) ColdLevel.TWO else ColdLevel.ONE

    private var currentRecord: BackupWallet? = null

    private fun nextRecord() {
        // a wipe landed while the last wallet was saving: the rest of the file is not restored from the background
        if (stale) { noteInterrupted(); return stopQueue() }
        val rec = synchronized(queueLock) { queue.removeFirstOrNull() }
        if (rec == null) return endFileRestore()
        currentRecord = rec
        update { it.copy(fileIndex = it.fileIndex + 1, fileName = rec.name, fromFile = true, error = null) }
        when (rec.kind) {
            BackupKind.WATCH -> {
                val shape = if (rec.coldLevel == 2) rec.paper else null
                val w = if (shape != null) s.wallets.addLevelTwo(rec.xpub.orEmpty(), shape.wordCount, shape.uses25thWord) else s.wallets.addWatch(rec.xpub.orEmpty())
                if (w == null) {
                    skipReason = SetupError.XPUB_INVALID
                    update { it.copy(fileFailed = it.fileFailed + 1, fileFailReason = SetupError.XPUB_INVALID) }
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
            update { it.copy(fileFailed = it.fileFailed + 1, fileFailReason = SetupError.WORDS_INVALID) }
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
        // C5: previewRestore returns null only when the WORDS fail, never because of the 25th word, so
        // the bare "these words are not valid" under two 25th-word fields pointed at the wrong thing.
        val fileWords = String(rec.words ?: CharArray(0)).split(" ")
        val seal = s.wallets.previewRestore(fileWords, st.passphrase)
            ?: return update { it.copy(error = SetupError.WORDS_INVALID, originHint = SeedOrigin.detect(fileWords.joinToString(" "))) }
        val first = firstAddress(fileWords, st.passphrase)
            ?: return update { it.copy(error = SetupError.WORDS_INVALID, originHint = SeedOrigin.detect(fileWords.joinToString(" "))) }
        filePassphraseSealed = st.passphrase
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
        // The two 25th-word fields leave the screen when the seal shows and the state may still hold
        // what was typed: the word the seal was made from is the one used, never the typed fields.
        val pass = filePassphraseSealed ?: return
        filePassphraseSealed = null
        beginWords(rec, pass)
    }

    /** Back to retyping the 25th word, or, from the first screen of it, to the list. */
    private fun backFromFilePassphrase() {
        if (state.seal != null) {
            filePassphraseSealed = null
            return update { it.copy(seal = null, receiveAddress = null, addressSeal = null, error = null) }
        }
        stopQueue()
        update { it.copy(step = SetupStep.FILE, passphrase = "", passphraseConfirm = "", usePassphrase = false, fromFile = false, error = null) }
    }

    /** The 25th word of a file wallet as it was when its seal was shown, kept because the fields wipe themselves from the screen. */
    private var filePassphraseSealed: String? = null

    private fun stopQueue() {
        synchronized(queueLock) { queue.clear() }
        queueOpen = false
        queueSecret = null
        triedSecret = null
        currentRecord = null
        filePassphraseSealed = null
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
            val listsOk = mergeFileLists()
            opener.wipe()
            update { it.copy(step = SetupStep.DONE, fromFile = false, error = null, listsNotSaved = !listsOk) }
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
    private fun mergeFileLists(): Boolean {
        var ok = true
        val book = fileBook
        val notes = fileNotes
        val coins = fileFrozen
        fileBook = emptyList()
        fileNotes = emptyList()
        fileFrozen = emptyList()
        if (book.isNotEmpty() && runCatching { addressBook.save(UserListMerge.payees(addressBook.load(), book)) }.isFailure) ok = false
        if (notes.isNotEmpty() && runCatching { txNotes.save(UserListMerge.notes(txNotes.load(), notes)) }.isFailure) ok = false
        // The flat frozen list has no wallet id, so it goes into EVERY wallet on the phone, not just the freshly-saved ones: a
        // wallet already here as a duplicate of a restored one is covered too, and an outpoint a wallet does not own is inert at
        // the spend filter (a UTXO outpoint is globally unique, so it can only ever match its real owner).
        if (coins.isNotEmpty()) s.wallets.batched {
            for (id in s.wallets.wallets().map { it.id }) if (runCatching { frozen.save(id, UserListMerge.frozen(frozen.load(id).orEmpty(), coins)) }.isFailure) ok = false
        }
        return ok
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
        // The whole row is the click target and Material3 fires onClick on an already-selected radio,
        // so a re-tap used to run the level-2 wipe and blank every word. Choosing the level you are
        // already on is not a change and must do nothing at all.
        if (level == state.level) return
        // Only a move TO level 2 discards anything: those words may have been typed with a radio on,
        // which is the whole point of level 2. Every other change keeps them.
        val discards = level == ColdLevel.TWO && state.step == SetupStep.RESTORE_WORDS
        if (discards) guarded(Discard.ChangeLevel(level)) { applyLevel(level) } else applyLevel(level)
    }

    private fun applyLevel(level: ColdLevel) {
        update { it.copy(level = level, error = null, keysRefusedHere = !keysAllowed) }
        if (level == ColdLevel.TWO) {
            radioTick()
            if (state.step == SetupStep.RESTORE_WORDS && hasTypedWork()) {
                update {
                    it.copy(
                        typed = List(it.wordCount) { "" }, passphrase = "", passphraseConfirm = "", usePassphrase = false,
                        unknownWords = emptyList(), sealedTyped = emptyList(), sealedPassphrase = null,
                    )
                }
            }
        }
    }

    /** Whether anything has been typed that an action would destroy. */
    private fun hasTypedWork(): Boolean =
        state.typed.any { it.isNotEmpty() } || state.passphrase.isNotEmpty() || state.passphraseConfirm.isNotEmpty()

    /**
     * Run [act], or hold it until the user agrees when it would destroy typed words. Returns true when
     * it ran. Nothing destructive in setup should call anything but this.
     */
    private fun guarded(what: Discard, act: () -> Unit): Boolean {
        if (!hasTypedWork()) { act(); return true }
        update { it.copy(pendingDiscard = what, error = null) }
        return false
    }

    /** The user agreed: carry out the held action. */
    fun confirmDiscard() {
        val what = state.pendingDiscard ?: return
        update { it.copy(pendingDiscard = null) }
        when (what) {
            is Discard.ChangeLevel -> applyLevel(what.to)
            is Discard.BackFromWords -> applyBack()
            is Discard.LeaveSetup -> leaveSetup()
            is Discard.WatchOnly -> applyWatchOnly()
        }
    }

    /** The user said no: the words stay exactly as they were. */
    fun cancelDiscard() = update { it.copy(pendingDiscard = null) }

    /** Leaving setup from a step with no back arrow: the pending wallet goes, as it always did. */
    private fun leaveSetup() {
        abandon()
    }

    fun setDiceOnly(on: Boolean) = update { it.copy(diceOnly = on, error = null) }
    fun setUseFingerprint(on: Boolean) = update { it.copy(useFingerprint = on) }

    /** Whether the phone may offer the fingerprint add-on when the lock is first set. */
    val fingerprintOffered: Boolean get() = s.lock.hasSecureHardware && !s.lock.isSet
    fun setLockKind(kind: LockKind) = update { it.copy(lockKind = kind, password = "", passwordConfirm = "", error = null) }

    /** The way out of the Android 11 line: from the options or the restore words, go to a watch-only wallet. */
    fun useWatchOnly() {
        if (state.step != SetupStep.NEW_OPTIONS && state.step != SetupStep.RESTORE_WORDS) return
        guarded(Discard.WatchOnly) { applyWatchOnly() }
    }

    private fun applyWatchOnly() {
        update {
            it.copy(
                level = ColdLevel.THREE, typed = emptyList(), error = null, unknownWords = emptyList(),
                sealedTyped = emptyList(), sealedPassphrase = null,
                passphrase = "", passphraseConfirm = "", usePassphrase = false,
            )
        }
        goWatch()
    }

    private fun keysRefused(): Boolean = state.level == ColdLevel.ONE && !s.wallets.mayHoldKeys()

    fun setWordCount(n: Int) {
        val allowed = if (state.step == SetupStep.RESTORE_WORDS) RESTORE_WORD_COUNTS else NEW_WORD_COUNTS
        if (n !in allowed) return
        update {
            if (it.step != SetupStep.RESTORE_WORDS) return@update it.copy(wordCount = n)
            // KEEP what was typed. This used to replace the list with n empty strings, so somebody
            // who had typed twelve words and noticed the count at the top said 24 lost all twelve
            // the moment they corrected it, with nothing warning them and no way back (operator,
            // 2026-12-15). Growing pads with blanks; shrinking keeps the first n, which is what a
            // reader who is correcting the count meant. Nothing is derived from a partial list, so
            // carrying it costs nothing.
            val kept = List(n) { i -> it.typed.getOrElse(i) { "" } }
            it.copy(wordCount = n, typed = kept, error = null, unknownWords = emptyList())
        }
    }

    fun setDice(text: String) = update { it.copy(dice = text.filter { c -> c in '1'..'6' }.take(diceMax)) }
    fun setUsePassphrase(on: Boolean) = update { it.copy(usePassphrase = on, error = null) }
    fun setPassphrase(text: String) { if (!s.copyGate.refuses) update { it.copy(passphrase = text, error = null) } }
    fun setPassphraseConfirm(text: String) = update { it.copy(passphraseConfirm = text, error = null) }
    fun setTypedPassphrase(text: String) { if (!s.copyGate.refuses) update { it.copy(typedPassphrase = text, error = null, wrongPassphrase = false) } }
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
        if (st.unknownWords.isNotEmpty()) update { it.copy(unknownWords = emptyList()) }
        if ((index + 1) in st.wrongWords) update { it.copy(wrongWords = it.wrongWords - (index + 1)) }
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
        update { it.copy(step = SetupStep.GATE, typed = List(it.shownWords.size) { "" }, typedPassphrase = "", error = null, unknownWords = emptyList(), wrongWords = emptyList(), wrongPassphrase = false) }
    }

    /** The only way to open the gate: the typed words must derive the wallet's own account. */
    fun submitGate() {
        if (!at(SetupStep.GATE) || copyRefused() || !radiosQuiet()) return
        val st = state
        val id = st.walletId ?: return
        val wrong = wrongGatePositions(st)
        val err = checkTyped(st)
        if (err != null) return update { it.copy(error = err, wrongWords = wrong, wrongPassphrase = false) }
        if (st.usePassphrase && st.typedPassphrase.isEmpty()) return update { it.copy(error = SetupError.PASSPHRASE_EMPTY, wrongWords = emptyList(), wrongPassphrase = true) }
        val pass = if (st.usePassphrase) st.typedPassphrase else null
        if (!s.gate.verify(id, st.typed, pass)) {
            // C6: verify returns one false for a failing checksum, for another wallet's valid words AND
            // for a wrong 25th word, so somebody whose 24 words were all correct was sent to re-check 24
            // correct words. The words are judged again with the wallet's OWN 25th word: if they match
            // that way, the words are right and the 25th word is what differs. Verifying with NO
            // passphrase cannot do this, because a wallet whose account key was derived with a 25th word
            // never matches words alone, so every case would still look like wrong words.
            val wordsAlone = !pass.isNullOrEmpty() && s.gate.wordsMatchOwnPassphrase(id, st.typed)
            return update {
                if (wordsAlone) it.copy(error = SetupError.GATE_PASSPHRASE_WRONG, wrongWords = emptyList(), wrongPassphrase = true)
                else it.copy(error = SetupError.MISMATCH, wrongWords = wrong, wrongPassphrase = false)
            }
        }
        update { it.copy(typed = emptyList(), typedPassphrase = "", passphrase = "", passphraseConfirm = "", shownWords = emptyList(), dice = "", diceDigest = "", error = null) }
        afterWallet()
    }

    /** 1-based positions of gate boxes that are blank or differ from the words shown on the previous step. */
    private fun wrongGatePositions(st: SetupState): List<Int> =
        st.typed.mapIndexedNotNull { i, w -> if (w.isEmpty() || w != st.shownWords.getOrNull(i)) i + 1 else null }

    /**
     * What a refusal from [checkTyped] is really looking at, or null.
     *
     * Needed because [checkTyped] runs BEFORE the phrase is ever derived, so the two refusals it can
     * give are the only place most origins can be named at all. A phrase in another language and a
     * four-letter paper backup are both WORD_UNKNOWN; a key pasted into the first field is
     * WORDS_INCOMPLETE, since the other fields are empty, and is worth naming rather than answering
     * with "fill in every word".
     */
    private fun originFor(err: SetupError, st: SetupState): SeedOrigin? = when {
        err == SetupError.WORD_UNKNOWN -> SeedOrigin.detect(st.typed.joinToString(" "))
        err == SetupError.WORDS_INCOMPLETE && st.typed.count { it.isNotEmpty() } == 1 ->
            SeedOrigin.detect(st.typed.first { it.isNotEmpty() })
        else -> null
    }

    private fun checkTyped(st: SetupState): SetupError? {
        if (st.typed.isEmpty() || st.typed.any { it.isEmpty() }) return SetupError.WORDS_INCOMPLETE
        if (st.typed.any { !s.words.contains(it) }) return SetupError.WORD_UNKNOWN
        return null
    }

    /**
     * The 1-based positions of words that are not on the list, for marking the fields themselves.
     * checkTyped knew the index and threw it away, so nothing on a 24-field screen pointed at word 17,
     * and a word holding an invisible character looked perfectly correct (C7).
     */
    private fun unknownWordPositions(st: SetupState): List<Int> =
        st.typed.mapIndexedNotNull { i, w -> if (w.isNotEmpty() && !s.words.contains(w)) i + 1 else null }

    /**
     * The wallet is ready to be saved. The app lock is always set, so a first wallet sets it here. A level 1
     * wallet also needs the typed PIN or password to seal its words. Others are saved at once.
     */
    private fun afterWallet() {
        val typed = queueSecret ?: triedSecret
        if (!s.lock.isSet || typed == null) update { it.copy(step = SetupStep.PASSWORD, error = null) }
        else save(typed)
    }

    private fun save(secret: String?): Unit = work {
        update { it.copy(saving = true, error = null) }
        try {
            saveNow(secret)
        } finally {
            update { it.copy(saving = false) }
        }
    }

    private fun saveNow(secret: String?) {
        // No wallet id here means the setup state was cleared under us: the app went to the background
        // inside save. The Argon2id run in submitPassword is long enough for a display timeout to land
        // in the middle of it, and the lock is created BEFORE this call, so the app could be left
        // holding a lock with nothing to unlock. This used to `?: return` and say nothing at all.
        val id = state.walletId ?: return update {
            it.copy(
                step = SetupStep.CHOOSE,
                stopped = true,
                saving = false,
                error = if (s.lock.isSet) SetupError.WALLET_LOST_LOCK_SET else null,
            )
        }
        val queueWasOpen = queueOpen
        when (val r = s.wallets.commit(id, secret)) {
            is CommitResult.Saved -> {
                saved++
                if (queueWasOpen) restoredTotal++
                if (stale) {
                    // setup was wiped or abandoned while this wallet was being saved: the wallet is sealed and kept, every write of
                    // this call is dropped, and the rest of a file is not restored (the queue may still read open in the gap before the stop)
                    if (queueWasOpen) { s.ledger.deferRestore(r.wallet.id); noteSavedAfterStop() }
                    queueSecret = null
                    stopQueue()
                    // A person who unlocked before the commit finished is on a stopped setup for a wallet that exists: say it is done,
                    // so the finished effect goes Home. A file restore keeps its stopped notice instead. Only when the state is still that stopped first screen, never over a new setup.
                    if (!queueWasOpen && state.step == SetupStep.CHOOSE && state.stopped) reset(SetupState(step = SetupStep.DONE, walletId = r.wallet.id))
                    return
                }
                if (queueWasOpen && !queueOpen) {
                    // setup was stopped while this wallet was being saved: it is kept, the rest of the file is not restored, and the person is told
                    s.ledger.deferRestore(r.wallet.id)
                    noteSavedAfterStop()
                    queueSecret = null
                    return update {
                        it.copy(step = SetupStep.CHOOSE, stopped = true, saving = false, password = "", passwordConfirm = "", currentSecret = "", error = null)
                    }
                }
                queueSecret = if (queueOpen) secret else null
                triedSecret = null
                if (queueOpen) s.ledger.deferRestore(r.wallet.id)
                val noShape = currentRecord?.let { queueOpen && it.kind == BackupKind.WATCH && it.coldLevel == 2 && it.paper == null }
                update {
                    it.copy(
                        password = "", passwordConfirm = "", currentSecret = "", walletId = r.wallet.id, error = null, stopped = false,
                        fileSaved = if (queueWasOpen) it.fileSaved + 1 else it.fileSaved,
                        fileNoWordShape = if (noShape == true) it.fileNoWordShape + r.wallet.title else it.fileNoWordShape,
                    )
                }
                if (queueOpen) nextRecord() else update { it.copy(step = SetupStep.DONE) }
            }
            CommitResult.Duplicate -> if (queueOpen) {
                // a wallet from the file that is already here is skipped; the file's frozen coins still reach it because mergeFileLists fans them into every wallet on the phone
                s.wallets.discardUnpassed()
                skipReason = SetupError.DUPLICATE
                // A watch or level 2 wallet is refused as a duplicate only after the lock was checked, so its secret is verified and kept for the
                // rest of the file. A level 1 wallet is refused before that check, so its secret is kept only to be tried on the next wallet.
                if (queueSecret == null && secret != null) {
                    if (currentRecord?.kind == BackupKind.WATCH) queueSecret = secret else triedSecret = secret
                }
                update { it.copy(password = "", passwordConfirm = "", fileSkipped = it.fileSkipped + 1, error = null) }
                nextRecord()
            } else update { it.copy(step = SetupStep.PASSWORD, error = SetupError.DUPLICATE) }
            CommitResult.LockTooWeak -> update {
                it.copy(step = SetupStep.STRENGTHEN, currentSecret = secret.orEmpty(), password = "", passwordConfirm = "", lockKind = LockKind.PASSWORD, error = null)
            }
            is CommitResult.CannotOpen -> update {
                it.copy(step = SetupStep.PASSWORD, password = "", error = it.storageError(r.problem))
            }
            CommitResult.WrongSecret -> { triedSecret = null; update { it.copy(step = SetupStep.PASSWORD, password = "", error = SetupError.LOCK_WRONG) } }
            is CommitResult.Throttled ->
                update { it.copy(step = SetupStep.PASSWORD, password = "", waitSeconds = r.waitSeconds, error = SetupError.LOCK_THROTTLED) }
            CommitResult.NeedsNewerAndroid -> update { it.copy(step = SetupStep.PASSWORD, error = SetupError.KEYS_NEED_NEWER_ANDROID) }
            CommitResult.WalletLimit -> {
                // at the limit mid-file: what was saved stays, the rest is not restored, and the person is told
                s.wallets.discardUnpassed()
                val inFile = queueOpen
                var listsOk = true
                if (inFile) {
                    // what was saved stays: the file's lists join first, then the queue stops and the file is let go
                    stopQueue()
                    if (saved > 0) listsOk = mergeFileLists()
                    opener.wipe()
                }
                // the limit is said once, by the screen it lands on; no halfway count here
                update { it.copy(step = if (inFile) SetupStep.CHOOSE else SetupStep.PASSWORD, password = "", passwordConfirm = "", error = if (inFile) null else SetupError.WALLET_LIMIT, saving = false, listsNotSaved = !listsOk) }
            }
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
        val floor = LockRules.check(st.lockKind, st.password)
        if (floor != null) return update { it.copy(error = floor.toSetupError()) }
        if (st.password != st.passwordConfirm) return update { it.copy(error = SetupError.PASSWORD_MISMATCH) }
        update { it.copy(saving = true) }
        val err = s.lock.setSecret(st.lockKind, st.password)
        if (err != null) return update { it.copy(saving = false, error = err.toSetupError()) }
        val savedBefore = saved
        save(st.password)
        // the fingerprint is an add-on to the lock just set, and the typed secret is what switches it on; only a wallet saved by THIS call counts
        if (st.useFingerprint && s.lock.hasSecureHardware && (state.step == SetupStep.DONE || saved > savedBefore)) s.lock.setFingerprint(st.password, true)
    }

    /**
     * The lock set so far is too weak to guard the words of a level 1 wallet. The user types a
     * stronger one: a password of 8 or more characters, or a PIN of 10 or more digits. The lock changes, then the wallet is saved.
     */
    fun submitStronger() {
        if (!at(SetupStep.STRENGTHEN)) return
        val st = state
        val floor = LockRules.check(st.lockKind, st.password)
        if (floor != null) return update { it.copy(error = floor.toSetupError()) }
        if (st.password != st.passwordConfirm) return update { it.copy(error = SetupError.PASSWORD_MISMATCH) }
        update { it.copy(saving = true) }
        when (val r = s.lock.change(st.currentSecret, st.lockKind, st.password)) {
            is VaultOutcome.Done -> save(st.password)
            is VaultOutcome.Invalid -> update { it.copy(saving = false, error = r.error.toSetupError()) }
            VaultOutcome.WrongSecret -> update { it.copy(saving = false, step = SetupStep.PASSWORD, currentSecret = "", password = "", passwordConfirm = "", error = SetupError.LOCK_WRONG) }
            is VaultOutcome.Throttled ->
                update { it.copy(saving = false, step = SetupStep.PASSWORD, currentSecret = "", password = "", passwordConfirm = "", waitSeconds = r.waitSeconds, error = SetupError.LOCK_THROTTLED) }
            is VaultOutcome.Refused -> update { it.copy(saving = false, error = SetupError.SAVE_FAILED) }
        }
    }

    /** True on a phone before Android 11: words typed into a level 2 wallet go into a phone with weaker key protection. */
    val oldPhoneWarning: Boolean get() = !s.wallets.mayHoldKeys()

    fun submitRestoreWords() {
        if (!at(SetupStep.RESTORE_WORDS) || copyRefused() || !radiosQuiet()) return
        val st = state
        val err = checkTyped(st)
        if (err != null) {
            return update {
                it.copy(
                    error = err, originHint = originFor(err, st),
                    unknownWords = if (err == SetupError.WORD_UNKNOWN) unknownWordPositions(st) else emptyList(),
                )
            }
        }
        if (st.usePassphrase) {
            if (st.passphrase.isEmpty()) return update { it.copy(error = SetupError.PASSPHRASE_EMPTY) }
            if (!Bip39Word.restoreWordAccepted(st.passphrase, st.passphraseConfirm)) {
                return update { it.copy(error = SetupError.PASSPHRASE_MISMATCH) }
            }
        }
        if (keysRefused()) return update { it.copy(error = SetupError.KEYS_NEED_NEWER_ANDROID) }
        // B7: this needs only the account key, which the preview derives anyway. Inside commit it cost
        // the user the seal, a full network scan and a PIN before saying the phone already has it.
        if (s.wallets.alreadyHolds(st.typed, if (st.usePassphrase) st.passphrase else null)) {
            return update { it.copy(error = SetupError.DUPLICATE) }
        }
        val seal = s.wallets.previewRestore(st.typed, if (st.usePassphrase) st.passphrase else null)
            ?: return update { it.copy(error = SetupError.WORDS_INVALID, originHint = SeedOrigin.detect(st.typed.joinToString(" "))) }
        val first = if (st.usePassphrase) firstAddress(st.typed, st.passphrase) ?: return update { it.copy(error = SetupError.WORDS_INVALID) } else null
        update {
            it.copy(
                step = SetupStep.RESTORE_SEAL, seal = seal, receiveAddress = first?.first,
                addressSeal = first?.second, error = null, originHint = null,
                sealedTyped = st.typed, sealedPassphrase = if (st.usePassphrase) st.passphrase else null,
            )
        }
    }

    fun confirmRestoreSeal() {
        if (!at(SetupStep.RESTORE_SEAL) || copyRefused() || !radiosQuiet()) return
        val st = state
        if (st.sealedTyped.isEmpty()) return update { it.copy(error = SetupError.WORDS_INVALID) }
        // commitRestore throws on a phrase that does not check out. It cannot here, because this is the
        // phrase the seal was already derived from, but the confirm button runs on the main thread with
        // no uncaught-exception handler anywhere in the app, so a throw would close it and lose
        // everything typed. Caught and reported.
        val w = runCatching { s.wallets.commitRestore(st.sealedTyped, st.sealedPassphrase, st.level) }.getOrNull()
            ?: return update { it.copy(step = SetupStep.RESTORE_WORDS, error = SetupError.WORDS_INVALID) }
        update {
            it.copy(
                step = SetupStep.RESTORE_SCAN, walletId = w.id, typed = emptyList(), receiveAddress = null, addressSeal = null,
                passphrase = "", passphraseConfirm = "", scanPercent = 0,
                sealedTyped = emptyList(), sealedPassphrase = null,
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
        // D3: s.ledger.restore blocks, and the restore it belongs to may have been abandoned while it
        // ran. The next restore is a DIFFERENT wallet, and this thread used to write its result into
        // whatever state was current: scanRunning false, 100 per cent and the old wallet's notice,
        // which fires finishScan for a wallet whose own scan is still in flight. The result is applied
        // only if this is still the wallet being set up.
        if (state.walletId != id) return
        update {
            if (it.walletId != id) it else it.copy(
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
        if (state.step == SetupStep.DONE) update { it.copy(fileNoWordShape = emptyList(), fileSkipped = 0, fileSaved = 0, fileFailed = 0, fileFailReason = null, listsNotSaved = false) }
    }

    /**
     * The system Back gesture. True means setup handled it; false means the caller leaves setup, which
     * on a first run closes the app, because the setup route is the whole stack.
     *
     * B5: CHOOSE and DONE return false because leaving is right there. The other three used to as well,
     * and at those steps the top bar shows no arrow, so Back is the ONLY gesture available and a second
     * one after dismissing the PIN keyboard was enough to throw away a seal-confirmed wallet and close
     * the app without a word. They now ask first.
     */
    fun back(): Boolean {
        val st = state
        if (st.pendingDiscard != null) { cancelDiscard(); return true }
        val to = when (st.step) {
            SetupStep.CHOOSE, SetupStep.DONE -> return false
            SetupStep.PASSWORD, SetupStep.STRENGTHEN, SetupStep.RESTORE_SCAN -> {
                update { it.copy(pendingDiscard = Discard.LeaveSetup, error = null) }
                return true
            }
            SetupStep.FILE -> {
                opener.reset()
                SetupStep.CHOOSE
            }
            SetupStep.FILE_PASSPHRASE -> {
                backFromFilePassphrase()
                return true
            }
            SetupStep.RESTORE_WORDS -> {
                // B8: Back from the typed words destroyed every one of them with no question asked.
                if (hasTypedWork()) {
                    update { it.copy(pendingDiscard = Discard.BackFromWords, error = null) }
                    return true
                }
                SetupStep.CHOOSE
            }
            SetupStep.NEW_OPTIONS, SetupStep.WATCH -> SetupStep.CHOOSE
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
        return stepTo(to, st)
    }

    /** Back from the typed words, once the user has agreed to lose them. */
    private fun applyBack() {
        update { it.copy(typed = List(it.wordCount) { "" }, passphrase = "", passphraseConfirm = "", usePassphrase = false) }
        stepTo(SetupStep.CHOOSE, state)
    }

    private fun stepTo(to: SetupStep, st: SetupState): Boolean {
        // Stepping back from the seal check to fix one word keeps what was typed, the 25th word
        // included, because they belong to the same attempt. Every other move resets both: carrying a
        // 25th word into a later, unrelated restore saved a correct phrase as a wallet needing a word
        // its owner never set (A1), and carrying the level could leave a restore at THREE (A4).
        val sameAttempt = to == SetupStep.RESTORE_WORDS && st.step == SetupStep.RESTORE_SEAL
        update {
            it.copy(
                step = to, error = null, receiveAddress = null, addressSeal = null, originHint = null,
                thenImport = it.thenImport && to != SetupStep.CHOOSE,
                typed = if (to == SetupStep.RESTORE_WORDS) (if (sameAttempt) it.typed else List(it.wordCount) { "" }) else emptyList(),
                typedPassphrase = "",
                unknownWords = emptyList(),
                sealedTyped = emptyList(),
                sealedPassphrase = null,
                usePassphrase = if (sameAttempt) it.usePassphrase else false,
                passphrase = if (sameAttempt) it.passphrase else "",
                passphraseConfirm = if (sameAttempt) it.passphraseConfirm else "",
                level = if (sameAttempt || to != SetupStep.CHOOSE) it.level else ColdLevel.ONE,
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
        markWiped()
        // only a stop the person did not choose (the app was left, the lock came) is remembered; a cancel at a screen is not
        if (leftScreen) noteInterrupted()
        saved = 0
        val interrupted = leftScreen && state.step in INTERRUPTED_STEPS
        // D3: abandoning used to leave a running restore scan alone, so it kept reading the network for
        // a wallet nobody was setting up any more and came back to write into the next one.
        state.walletId?.let { runCatching { s.ledger.cancel(it) } }
        signer.reset()
        s.wallets.discardUnpassed()
        stopQueue()
        opener.reset()
        reset(SetupState(stopped = interrupted))
    }

    /** A seam for the test of the gap between the wipe mark and the queue stop. */
    internal var betweenWipeAndStop: () -> Unit = {}

    /** The app goes to the background: whatever was read from a file is zeroed. */
    override fun wipe() {
        markWiped()
        noteInterrupted()
        betweenWipeAndStop()
        stopQueue()
        opener.wipe()
    }}
