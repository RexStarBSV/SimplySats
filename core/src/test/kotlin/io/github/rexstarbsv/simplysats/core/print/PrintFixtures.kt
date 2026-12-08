// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.print

import io.github.rexstarbsv.simplysats.core.JsonReader
import io.github.rexstarbsv.simplysats.core.Keygen
import io.github.rexstarbsv.simplysats.core.WatchOnlySheet
import io.github.rexstarbsv.simplysats.core.data.InkanSealProvider
import java.io.File

/** A G1 sample wallet with everything the sheets and their secret checks need. */
class SampleWallet(val id: String, val words: List<String>, val passphrase: String) {
    val account = Keygen.account(words.joinToString(" "), passphrase)
    val xpub: String = account.xpub()
    val xprv: String = WatchOnlySheet.optInXprv(account)
    val address: String = Keygen.address(account, Keygen.RECEIVE, 0)
    private val seals = InkanSealProvider()
    val walletSeal = seals.wallet(account.pubKey)
    val addressSeal = seals.address(address)

    fun input(created: String? = PrintFixtures.CREATED) = SheetInput(
        walletName = id, wordCount = words.size, passphraseUsed = passphrase.isNotEmpty(), created = created,
        xpub = xpub, receiveAddress = address, walletSeal = walletSeal, addressSeal = addressSeal,
    )

    fun secret() = SecretInput(words, xprv, PrintFixtures.PRINTED)
}

object PrintFixtures {
    const val CREATED = "2026-12-01"
    const val PRINTED = "2026-12-02"

    fun goldDir(): File {
        var d: File? = File(System.getProperty("user.dir")).absoluteFile
        while (d != null) {
            val g = File(d, "gold")
            if (g.isDirectory && File(g, "GOLD.md").isFile) return g
            d = d.parentFile
        }
        error("gold directory not found")
    }

    @Suppress("UNCHECKED_CAST")
    fun wallets(): List<SampleWallet> {
        val root = JsonReader.parseObject(File(goldDir(), "g1-simplysats-wallets.json").readText(Charsets.UTF_8))
        return (root["wallets"] as List<Map<String, Any?>>).map {
            SampleWallet(it["id"] as String, (it["words"] as String).split(' '), it["passphrase"] as String)
        }
    }

    fun wallet(id: String): SampleWallet = wallets().first { it.id == id }
}
