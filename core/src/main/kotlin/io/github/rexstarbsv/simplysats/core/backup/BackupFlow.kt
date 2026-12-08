// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.backup

import io.github.rexstarbsv.simplysats.core.Bip39
import io.github.rexstarbsv.simplysats.core.Keygen
import io.github.rexstarbsv.simplysats.core.data.SealProvider
import io.github.rexstarbsv.simplysats.core.data.StorageProblem
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.model.Seal
import io.github.rexstarbsv.simplysats.core.model.WalletInfo
import io.github.rexstarbsv.simplysats.core.print.SheetInput
import io.github.rexstarbsv.simplysats.core.vault.Vault
import java.security.MessageDigest

/** A wallet that can go into a backup file. Nothing secret. */
class BackupCandidate(
    val id: String,
    val name: String,
    val level: ColdLevel,
    val kind: BackupKind,
    val hasPassphrase: Boolean,
    val seal: Seal,
)

/**
 * One wallet's record and what the vault says its account key is, for the check after writing. [sheet] is what its standard
 * sheet knows (nothing secret): the account xpub, the receive address and the seals.
 */
class Collected(val id: String, val wallet: BackupWallet, val sealAnchor: String, val sheet: SheetInput)

sealed interface CollectOutcome {
    class Done(val wallets: List<Collected>) : CollectOutcome {
        override fun toString(): String = "CollectOutcome.Done(hidden)"
    }
    data object Wrong : CollectOutcome
    data class Throttled(val waitSeconds: Int) : CollectOutcome
    data class CannotOpen(val problem: StorageProblem) : CollectOutcome
    data object Unavailable : CollectOutcome
}

/** What the backup file needs from the vault. Always the typed PIN or password, never the fingerprint. */
interface BackupVault {
    fun candidates(): List<BackupCandidate>

    /** Checks the typed secret and returns the records for the wallets in [ids]. The caller wipes them. */
    fun collect(secret: String, ids: List<String>): CollectOutcome
}

object NoBackupVault : BackupVault {
    override fun candidates(): List<BackupCandidate> = emptyList()
    override fun collect(secret: String, ids: List<String>): CollectOutcome = CollectOutcome.Unavailable
}

/** Whether a document provider is the phone's own storage or Downloads. Anything else may be a cloud service. */
object DocumentAuthority {
    private val LOCAL = setOf("com.android.externalstorage.documents", "com.android.providers.downloads.documents")
    fun isLocal(authority: String?): Boolean = authority != null && authority in LOCAL
}

/**
 * The system file picker is another app, so the screen stops while it shows. While it is open the app is not locked
 * and its state is kept; if the user never comes back within [MAX_MS] the app locks and forgets as usual.
 */
class PickerGuard(private val now: () -> Long) {
    private var since = -1L

    fun begin() { since = now() }
    fun end() { since = -1L }
    fun holding(): Boolean = since >= 0 && now() - since < MAX_MS
    fun expired(): Boolean = since >= 0 && !holding()

    companion object { const val MAX_MS = 120_000L }
}

class AttachmentView(val name: String, val kind: AttachmentKind, val bytes: Int)

enum class SealState { SHOWN, HIDDEN_25TH, MISMATCH, INVALID, BAD_SHAPE }

/** One wallet of an opened file, for the screens. The words are not in it. */
class BackupWalletView(
    val index: Int,
    val name: String,
    val coldLevel: Int,
    val kind: BackupKind,
    val wordCount: Int,
    val hasPassphrase: Boolean,
    val seal: Seal?,
    val sealState: SealState,
    /** The name of the wallet on this phone with the same seal, if any. */
    val onPhone: String?,
    val created: String,
    /** The files the record carries for this wallet (the PDF sheets). Restore ignores them. */
    val attachments: List<AttachmentView> = emptyList(),
    /** A level 2 watch record's word shape, when the file carries a valid one. */
    val paper: PaperShape? = null,
) {
    val restorable: Boolean get() = sealState == SealState.SHOWN || sealState == SealState.HIDDEN_25TH
}

object BackupInspector {
    fun views(payload: BackupPayload, seals: SealProvider, phone: List<WalletInfo>): List<BackupWalletView> =
        payload.wallets.mapIndexed { i, w ->
            val computed = if (w.hasPassphrase) null else sealOf(w, seals)
            val state = when {
                w.paperBad -> SealState.BAD_SHAPE
                w.hasPassphrase -> SealState.HIDDEN_25TH
                computed == null -> SealState.INVALID
                w.seal != null && w.seal != computed.code -> SealState.MISMATCH
                else -> SealState.SHOWN
            }
            val match = if (computed != null && state == SealState.SHOWN) phone.firstOrNull { it.seal.anchor == computed.anchor }?.title else null
            BackupWalletView(i, w.name, w.coldLevel, w.kind, w.wordCount, w.hasPassphrase, computed, state, match, w.created,
                payload.attachments.filter { it.wallet == i }.map { AttachmentView(it.name, it.kind, it.data.size) },
                w.paper,
            )
        }

    /** The wallet seal of a record that has no 25th word, from its words or its xpub. Null when they are not valid. */
    fun sealOf(w: BackupWallet, seals: SealProvider): Seal? {
        try {
            when (w.kind) {
                BackupKind.WORDS -> {
                    val joined = String(w.words ?: return null)
                    return if (!Bip39.isValidMnemonic(joined)) null else seals.wallet(Keygen.account(joined, "").pubKey)
                }
                BackupKind.WATCH -> return Vault.parseAccountXpub(w.xpub ?: return null)?.let { seals.wallet(it.pubKey) }
            }
        } catch (e: Exception) {
            return null
        }
    }
}

/** What the vault says about a wallet that went into the file, to compare with the file read back. */
class Expected(
    val kind: BackupKind, val xpub: String?, val sealAnchor: String, val hasPassphrase: Boolean, val wordsDigest: ByteArray?,
    val paper: PaperShape? = null,
) {
    companion object {
        /** SHA-256 of each file as it went into the payload, to compare with the file read back. */
        fun digests(attachments: List<BackupAttachment>): List<ExpectedAttachment> =
            attachments.map { ExpectedAttachment(it.wallet, it.name, it.kind, MessageDigest.getInstance("SHA-256").digest(it.data)) }

        fun of(c: Collected): Expected {
            val w = c.wallet
            val digest = w.words?.let { chars ->
                val b = String(chars).toByteArray(Charsets.UTF_8)
                try { MessageDigest.getInstance("SHA-256").digest(b) } finally { b.fill(0) }
            }
            return Expected(w.kind, w.xpub, c.sealAnchor, w.hasPassphrase, digest, w.paper)
        }
    }
}

class ExpectedAttachment(val wallet: Int, val name: String, val kind: AttachmentKind, val sha256: ByteArray)

sealed interface VerifyResult {
    data object Ok : VerifyResult
    data object Mismatch : VerifyResult
    data class Unreadable(val error: OpenError) : VerifyResult
}

object BackupVerifier {
    /** Decrypts the file as read back and compares every wallet with what the vault holds. Nothing secret stays in memory. */
    fun check(
        file: ByteArray, password: ByteArray, expected: List<Expected>, seals: SealProvider,
        attachments: List<ExpectedAttachment> = emptyList(),
    ): VerifyResult {
        val plain = try { Age.decrypt(file, password) } catch (e: AgeException) { return VerifyResult.Unreadable(OpenError.of(e.error)) }
        val payload = try {
            BackupFormat.decode(plain)
        } catch (e: FormatException) {
            return VerifyResult.Unreadable(OpenError.of(e.error))
        } finally {
            plain.fill(0)
        }
        try {
            if (payload.wallets.size != expected.size) return VerifyResult.Mismatch
            if (!attachmentsOk(payload, attachments)) return VerifyResult.Mismatch
            for ((i, w) in payload.wallets.withIndex()) {
                val e = expected[i]
                if (w.kind != e.kind || w.hasPassphrase != e.hasPassphrase) return VerifyResult.Mismatch
                if (w.paperBad || w.paper != e.paper) return VerifyResult.Mismatch
                if (w.kind == BackupKind.WORDS) {
                    val b = String(w.words ?: return VerifyResult.Mismatch).toByteArray(Charsets.UTF_8)
                    val same = try { MessageDigest.isEqual(MessageDigest.getInstance("SHA-256").digest(b), e.wordsDigest) } finally { b.fill(0) }
                    if (!same) return VerifyResult.Mismatch
                } else if (w.xpub != e.xpub) return VerifyResult.Mismatch
                if (!w.hasPassphrase) {
                    val s = BackupInspector.sealOf(w, seals) ?: return VerifyResult.Mismatch
                    if (s.anchor != e.sealAnchor) return VerifyResult.Mismatch
                }
            }
            return VerifyResult.Ok
        } finally {
            payload.wipe()
        }
    }
}

private val PDF_MAGIC = "%PDF-".toByteArray()

/** Every attachment came back: none damaged, none missing or extra, each starts with `%PDF-` and is the file that was written. */
private fun attachmentsOk(payload: BackupPayload, expected: List<ExpectedAttachment>): Boolean {
    if (payload.damagedAttachments != 0 || payload.attachments.size != expected.size) return false
    for ((i, a) in payload.attachments.withIndex()) {
        val e = expected[i]
        if (a.wallet != e.wallet || a.name != e.name || a.kind != e.kind || a.type != BackupFormat.PDF_TYPE) return false
        if (a.data.size < PDF_MAGIC.size || !a.data.copyOfRange(0, PDF_MAGIC.size).contentEquals(PDF_MAGIC)) return false
        if (!MessageDigest.isEqual(MessageDigest.getInstance("SHA-256").digest(a.data), e.sha256)) return false
    }
    return true
}

/** Everything that can be wrong with a file the user opens, each with its own plain message. */
enum class OpenError {
    NOT_AGE, MALFORMED_HEADER, BAD_BASE64, UNSUPPORTED_RECIPIENT, TOO_MANY_RECIPIENTS, WORK_FACTOR_TOO_HIGH,
    WRONG_PASSWORD, HEADER_MAC, TRUNCATED, EXTENDED, EMPTY_FINAL_CHUNK, CORRUPT_PAYLOAD, TOO_LARGE, NOT_ENOUGH_MEMORY,
    NOT_A_BACKUP, TOO_NEW, BAD_RECORD, BAD_JSON, FILE_UNREADABLE,

    /** This app is a cloner copy: a backup file is not opened, so its password and words never reach it. */
    COPY_REFUSED;

    companion object {
        fun of(e: AgeError): OpenError = when (e) {
            AgeError.NOT_AGE -> NOT_AGE
            AgeError.MALFORMED_HEADER -> MALFORMED_HEADER
            AgeError.BAD_BASE64 -> BAD_BASE64
            AgeError.UNSUPPORTED_RECIPIENT -> UNSUPPORTED_RECIPIENT
            AgeError.TOO_MANY_RECIPIENTS -> TOO_MANY_RECIPIENTS
            AgeError.WORK_FACTOR_TOO_HIGH -> WORK_FACTOR_TOO_HIGH
            AgeError.WRONG_PASSPHRASE -> WRONG_PASSWORD
            AgeError.HEADER_MAC -> HEADER_MAC
            AgeError.TRUNCATED -> TRUNCATED
            AgeError.EXTENDED -> EXTENDED
            AgeError.EMPTY_FINAL_CHUNK -> EMPTY_FINAL_CHUNK
            AgeError.CORRUPT_PAYLOAD -> CORRUPT_PAYLOAD
            AgeError.TOO_LARGE -> TOO_LARGE
            AgeError.NOT_ENOUGH_MEMORY -> NOT_ENOUGH_MEMORY
        }

        fun of(e: FormatError): OpenError = when (e) {
            FormatError.NOT_BACKUP -> NOT_A_BACKUP
            FormatError.TOO_NEW -> TOO_NEW
            FormatError.BAD_RECORD -> BAD_RECORD
            FormatError.BAD_JSON -> BAD_JSON
        }
    }
}
