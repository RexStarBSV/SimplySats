// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Source checks (there is no device): the scan's state and the saved headers are kept in the same private folder as the vault, in
 * the files domain that the backup and transfer rules (see core's ManifestTest) exclude whole; nothing of it goes to the cache, to
 * shared preferences or to storage another app can read.
 */
class ScanStorageTest {
    private val main = File("src/main/kotlin/io/github/rexstarbsv/simplysats")

    @Test
    fun theScanStateAndTheHeadersShareTheVaultsFilesAndNothingElse() {
        val holder = File(main, "AppHolder.kt").readText()
        assertTrue(holder.contains("FileVaultFiles(File(app.filesDir, \"vault\"))"))
        assertTrue(holder.contains("LedgerStore(vaultFiles, deviceSeal)"))
        assertTrue(holder.contains("HeaderService(chain, vaultFiles"))
        // the seal share keeps its one picture in its own cache folder (CopyActions.kt); nothing else may use the cache
        assertTrue(File(main, "ui/CopyActions.kt").readText().contains("File(context.cacheDir, FOLDER)"))
        val all = main.walkTopDown().filter { it.extension == "kt" && it.name != "CopyActions.kt" }.joinToString("\n") { it.readText() }
        for (banned in listOf("cacheDir", "externalFilesDir", "getExternalStorage", "MODE_WORLD")) {
            assertFalse("$banned is used", all.contains(banned))
        }
        val ledger = File("../core/src/main/kotlin/io/github/rexstarbsv/simplysats/core/ledger").walkTopDown().filter { it.extension == "kt" }
            .joinToString("\n") { it.readText() }
        assertFalse(ledger.contains("java.io.File"))
        assertFalse(ledger.contains("SharedPreferences"))
        assertEquals(1, Regex("\"scan\"").findAll(ledger).count())
    }
}
