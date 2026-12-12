// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.model

import io.github.rexstarbsv.simplysats.core.backup.BackupFormat
import io.github.rexstarbsv.simplysats.core.backup.BackupFrozenCoin
import io.github.rexstarbsv.simplysats.core.backup.BackupPayee
import io.github.rexstarbsv.simplysats.core.backup.BackupTxNote
import java.security.MessageDigest

/**
 * The marker written at a successful export, so a later screen can say whether the mutable user data (address book,
 * transaction notes, frozen coins) has changed since. Local only: it is NOT inside a backup file (that would be circular),
 * it records that one happened. The comparison is by content fingerprint, so an edit then an undo back to the backed-up
 * state reads as up to date. The "when" is a block height (clock-free, monotonic); the wall [stamp] is best-effort and is
 * shown as a date only when the device clock is trusted, because it was written with a clock that may be wrong.
 */
data class LastBackup(
    val bookHash: String,
    val notesHash: String,
    /** null when a chosen wallet's frozen set could not be read at export, so the frozen scope of the file is unconfirmed. */
    val frozenHash: String?,
    /** The chain tip height at export, the clock-free "when"; null when no tip was known. */
    val height: Int?,
    /** A best-effort wall-clock millis at export, shown as a date only when the clock is trusted. */
    val stamp: Long,
)

/** Where the last-backup marker is kept: a small local record, like the fee and theme preferences. [load] is null before any export. */
interface BackupFreshnessStore {
    fun load(): LastBackup?
    fun save(marker: LastBackup)
}

/** Memory only, for the gallery and the tests. */
class MemoryBackupFreshnessStore(var value: LastBackup? = null) : BackupFreshnessStore {
    override fun load(): LastBackup? = value
    override fun save(marker: LastBackup) { value = marker }
}

/** The three category fingerprints of the mutable data as it is now; [frozenHash] is null when any wallet's frozen set is unreadable. */
data class MutableFingerprint(val bookHash: String, val notesHash: String, val frozenHash: String?)

enum class BackupFreshnessStatus {
    /** No export marker yet: nothing has been backed up. */
    NEVER,
    /** Every category matches the last backup. */
    UP_TO_DATE,
    /** At least one category differs from the last backup. */
    CHANGED,
    /** The frozen set cannot be read now, or could not be at the last backup, so a match cannot be confirmed. */
    UNCONFIRMED,
}

/**
 * What the passive indicator says. [changedCategories] counts how many of the three lists differ (0..3). [whenHeight] is the
 * block height at the last backup; [whenStamp] is its wall stamp, non-null ONLY when the clock is trusted, so a caller shows a
 * date only then. No field here is a time difference and nothing is derived from "now": a phone off for years still answers.
 */
data class BackupFreshnessState(
    val status: BackupFreshnessStatus,
    val changedCategories: Int,
    val whenHeight: Int?,
    val whenStamp: Long?,
)

object BackupFreshness {
    private fun sha(parts: List<String>): String {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(parts.size.toString().toByteArray(Charsets.UTF_8)); md.update(0)   // bind the count, so [] and [""] differ
        for (p in parts) { md.update(p.toByteArray(Charsets.UTF_8)); md.update(0) }
        return md.digest().joinToString("") { "%02x".format(it) }.take(16)
    }

    /** A field separator that cannot appear in a field, so concatenation is unambiguous (a NUL is escaped out of the data). */
    private fun esc(s: String) = s.replace("\\", "\\b").replace("\u0000", "\\z")

    /** The address book, hashed over EXACTLY what the backup file writes (filtered, capped, canonical order), so the marker
     *  can never claim a file holds entries the encoder in fact dropped or truncated. */
    fun bookHash(book: List<BackupPayee>): String =
        sha(BackupFormat.payeesForFile(book).map { "${esc(it.kind)}\u0000${esc(it.value)}\u0000${esc(it.label)}\u0000${it.note?.let(::esc) ?: "\u0001"}" })

    /** The transaction notes, hashed over exactly what the backup file writes (filtered, capped, canonical txid/note order). */
    fun notesHash(notes: List<BackupTxNote>): String =
        sha(BackupFormat.notesForFile(notes).map { "${esc(it.txid)}\u0000${esc(it.note)}" })

    /** The frozen coins, hashed over exactly what the backup file writes (filtered, deduped, capped, canonical txid/vout order). */
    fun frozenHash(frozen: List<BackupFrozenCoin>): String =
        sha(BackupFormat.frozenForFile(frozen).map { "${esc(it.txid)}\u0000${it.vout}" })

    /**
     * Compare the data as it is now ([current]) with the last-backup [marker]. [clockTrusted] gates whether the marker's wall
     * stamp may be shown as a date. The frozen category is treated as unknown when either side's hash is null (unreadable):
     * the book and notes are still compared, and the result is [BackupFreshnessStatus.CHANGED] if they differ, else
     * [BackupFreshnessStatus.UNCONFIRMED] (never a false "up to date" while a freeze set cannot be read).
     */
    fun state(current: MutableFingerprint, marker: LastBackup?, clockTrusted: Boolean): BackupFreshnessState {
        if (marker == null) return BackupFreshnessState(BackupFreshnessStatus.NEVER, 0, null, null)
        val whenStamp = if (clockTrusted) marker.stamp else null
        val bookDiff = current.bookHash != marker.bookHash
        val notesDiff = current.notesHash != marker.notesHash
        if (current.frozenHash == null || marker.frozenHash == null) {
            val changed = (if (bookDiff) 1 else 0) + (if (notesDiff) 1 else 0)
            val status = if (changed > 0) BackupFreshnessStatus.CHANGED else BackupFreshnessStatus.UNCONFIRMED
            return BackupFreshnessState(status, changed, marker.height, whenStamp)
        }
        val frozenDiff = current.frozenHash != marker.frozenHash
        val changed = (if (bookDiff) 1 else 0) + (if (notesDiff) 1 else 0) + (if (frozenDiff) 1 else 0)
        val status = if (changed == 0) BackupFreshnessStatus.UP_TO_DATE else BackupFreshnessStatus.CHANGED
        return BackupFreshnessState(status, changed, marker.height, whenStamp)
    }
}
