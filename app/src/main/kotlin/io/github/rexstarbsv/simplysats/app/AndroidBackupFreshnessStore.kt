// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.app

import android.content.Context
import io.github.rexstarbsv.simplysats.core.model.BackupFreshnessStore
import io.github.rexstarbsv.simplysats.core.model.LastBackup

/**
 * The last-backup marker kept in the app's preferences (a file of its own): the three content fingerprints, the block height
 * and a best-effort wall stamp written when a backup file was checked. Not a secret (a hash of non-secret labels and outpoints,
 * a height, a timestamp), and never inside a backup file. Absent until the first export.
 */
class AndroidBackupFreshnessStore(context: Context) : BackupFreshnessStore {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override fun load(): LastBackup? {
        val book = prefs.getString(BOOK, null) ?: return null
        val notes = prefs.getString(NOTES, null) ?: return null
        val frozen = prefs.getString(FROZEN, null)                         // null means the frozen scope was unconfirmed
        val height = if (prefs.contains(HEIGHT)) prefs.getInt(HEIGHT, 0) else null
        val stamp = prefs.getLong(STAMP, 0)
        return LastBackup(book, notes, frozen, height, stamp)
    }

    override fun save(marker: LastBackup) {
        prefs.edit().apply {
            putString(BOOK, marker.bookHash)
            putString(NOTES, marker.notesHash)
            val frozen = marker.frozenHash
            if (frozen != null) putString(FROZEN, frozen) else remove(FROZEN)
            val height = marker.height
            if (height != null) putInt(HEIGHT, height) else remove(HEIGHT)
            putLong(STAMP, marker.stamp)
        }.apply()
    }

    private companion object {
        const val FILE = "simplysats_backup_marker"
        const val BOOK = "book"
        const val NOTES = "notes"
        const val FROZEN = "frozen"
        const val HEIGHT = "height"
        const val STAMP = "stamp"
    }
}
