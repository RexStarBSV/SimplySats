// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import io.github.rexstarbsv.simplysats.core.nav.Route
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryListTest {
    private val listed: List<Pair<String, String?>> = File("src/debug/gallery-routes.txt").readLines()
        .filter { it.isNotBlank() }
        .map { line ->
            val (r, s) = line.split(" ")
            r to s.takeIf { it != "-" }
        }

    @Test
    fun listMatchesTheCode() {
        assertEquals(GalleryEntries.all, listed)
        assertEquals(listed.size, listed.toSet().size)
    }

    @Test
    fun everyStartPanelAndEverySealKindHasAnEntry() {
        val boot = listed.filter { it.first == "boot" }.mapNotNull { it.second }.toSet()
        assertTrue(boot.containsAll(setOf("storage", "damaged", "tor", "tor-starting", "still", "mid")))
        assertTrue(listed.contains("boot" to null))
        val seals = listed.filter { it.first == "seal" }.mapNotNull { it.second }.toSet()
        assertEquals(setOf("wallet", "address", "signer", "release"), seals)
        assertTrue("the plain seal route opens the wallet seal sheet", listed.contains("seal" to null))
        val setup = listed.filter { it.first == "setup" }.mapNotNull { it.second }.toSet()
        assertTrue(setup.containsAll(setOf("dice-only", "dice-few", "words-dice", "password-fingerprint")))
    }

    @Test
    fun everySheetHasAnEntry() {
        val sheets = listed.filter { it.first.startsWith("sheet-") }
        assertEquals(setOf("sheet-words", "sheet-card", "sheet-level2", "sheet-passphrase", "sheet-passphrase-card", "sheet-watch", "sheet-receive", "sheet-secret"), sheets.map { it.first }.toSet())
        assertTrue(sheets.all { it.second == null })
    }

    @Test
    fun theGalleryUsesNoRealVault() {
        val dir = File("src/debug/kotlin/io/github/rexstarbsv/simplysats")
        for (f in dir.listFiles { x -> x.extension == "kt" }!!) {
            val text = f.readText()
            for (banned in listOf("AppHolder", "AndroidKeystoreKeys", "FileVaultFiles", "KeyStore", "Vault(", "VaultWallets", "FingerprintGate")) {
                assertTrue("${f.name} mentions $banned", !text.contains(banned))
            }
        }
    }

    @Test
    fun everyRouteHasAnEntry() {
        val names = listed.map { it.first }.toSet()
        for (r in Route.all) {
            val name = when (r) {
                is Route.Address -> "address"
                else -> r::class.simpleName!!.lowercase()
            }
            assertTrue("no gallery entry for $name", name in names)
        }
    }
}
