// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.print

import java.io.File

/**
 * Builds gold/g7-print.json: the text and QR payloads of the standard sheets of the G1 sample wallets. Standard sheets
 * only, so it holds nothing secret. `gradle :core:writeG7Gold` rewrites the file; the test compares against it.
 */
object G7Gold {
    private fun q(s: String): String = buildString {
        append('"')
        for (c in s) when {
            c == '"' -> append("\\\"")
            c == '\\' -> append("\\\\")
            c.code < 0x20 -> append("\\u%04x".format(c.code))
            else -> append(c)
        }
        append('"')
    }

    private fun list(items: List<String>, indent: String): String =
        if (items.isEmpty()) "[]" else items.joinToString(",\n", "[\n", "\n$indent]") { "$indent  ${q(it)}" }

    fun build(): String {
        val sheets = PrintFixtures.wallets().map { w ->
            val doc = PrintSheets.standard(w.input(), Paper.A4)
            val front = doc.pages[0]
            val card = doc.pages.last()
            val printed = !w.input().passphraseUsed
            buildString {
                append("  {\n")
                append("   \"wallet\": ${q(w.id)},\n")
                append("   \"word_count\": ${w.words.size},\n")
                append("   \"passphrase_used\": ${w.passphrase.isNotEmpty()},\n")
                append("   \"created\": ${q(PrintFixtures.CREATED)},\n")
                append("   \"wallet_seal_printed\": $printed,\n")
                append("   \"wallet_seal_code\": ${if (printed) q(w.walletSeal.code) else "null"},\n")
                append("   \"address_seal_code\": ${q(w.addressSeal.code)},\n")
                append("   \"qr\": {\"xpub\": ${q(card.qrs[0].payload)}, \"receive_address\": ${q(card.qrs[1].payload)}},\n")
                append("   \"pages\": ${doc.pages.joinToString(", ", "[", "]") { q(it.name) }},\n")
                append("   \"front_text\": ${list(front.lines(), "   ")},\n")
                if (printed) {
                    append("   \"back_text\": ${list(card.lines(), "   ")}\n")
                } else {
                    append("   \"spacer_text\": ${list(doc.pages[1].lines(), "   ")},\n")
                    append("   \"card_text\": ${list(card.lines(), "   ")}\n")
                }
                append("  }")
            }
        }
        return """{
 "header": {
  "set": "G7 print: text and QR payloads of the standard paper sheets of the G1 wallets (front and back; for a passphrase wallet front, blank page and card)",
  "source": [
   {
    "title": "SimplySats spec section 8.2 and 8.3 and the decisions of 2026-12-01 (paper print layout)",
    "licence": "own document"
   }
  ],
  "licence_of_source": "Own work, MIT. Wallets and payloads come from g1-simplysats-wallets.json and g5-watch-only-qr.json.",
  "how_produced": "gradle :core:writeG7Gold (PrintSheets over each G1 wallet with the created date ${PrintFixtures.CREATED}, wallet name = the G1 id, A4; the text is the same on US Letter).",
  "rule": "Standard sheets only. Nothing here is a word, a seed, a passphrase or a private key. For a wallet that uses a passphrase neither the wallet seal picture nor its code is printed and the line 'Seal not printed: this wallet uses a passphrase.' replaces them. A passphrase wallet prints its watch-only card as its own page (card_text), headed 'Keep this card apart from your recovery words', with a blank page (spacer_text) between the words sheet and the card so that two-sided printing cannot put the card on the back of the words; a standard wallet keeps the two-sided sheet (front_text, back_text). Every seal picture has its muted label line (kind, cells, what the seal is computed from, where to recreate it) and the receive card prints the full address in small type beside its seal.",
  "date": "2026-12-01"
 },
 "sheets": [
${sheets.joinToString(",\n")}
 ]
}
"""
    }

    @JvmStatic
    fun main(args: Array<String>) {
        File(args[0]).writeText(build(), Charsets.UTF_8)
    }
}
