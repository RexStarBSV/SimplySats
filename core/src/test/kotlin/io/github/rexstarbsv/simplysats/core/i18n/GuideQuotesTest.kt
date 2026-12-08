// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.i18n

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * An app message quoted in the user guide must be a message the app has. A message is quoted in bold on its own in a table
 * cell, in bold between double quotes, or in the first column of a table headed "You see" or "Notice". Italic words inside
 * the quote stand for a value the app fills in.
 */
class GuideQuotesTest {
    private val guide = File("../docs/guide")
    private val values: List<String> = TranslationCheck.parse(File("../app/src/main/res/values/strings.xml").readText())
        .values.flatMap { it.items.values }.map(::plain)

    private fun plain(raw: String): String = raw
        .replace(Regex("\\\\u([0-9a-fA-F]{4})")) { it.groupValues[1].toInt(16).toChar().toString() }
        .replace("\\n", " ").replace("\\'", "'").replace("\\\"", "\"").replace("\\@", "@").replace("\\?", "?").replace("\\\\", "\\")
        .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'")
        .replace(Regex("\\s+"), " ").trim()

    private fun exists(quote: String): Boolean {
        val pieces = quote.replace(Regex("\\*[^*]+\\*"), "\u0000").split('\u0000').map { Regex.escape(it) }
        val rx = Regex(pieces.joinToString(".*?"))
        return values.any { rx.containsMatchIn(it) }
    }

    private fun quotes(file: File): List<Pair<Int, String>> {
        val out = ArrayList<Pair<Int, String>>()
        var firstColumn = false
        file.readLines().forEachIndexed { i, line ->
            val no = i + 1
            if (!line.startsWith("|")) { firstColumn = false; return@forEachIndexed }
            val cells = line.trim().trim('|').split("|").map { it.trim() }
            if (cells.all { it.matches(Regex(":?-+:?")) }) return@forEachIndexed
            val head = cells[0]
            if (head == "You see" || head == "Notice") { firstColumn = true; return@forEachIndexed }
            for (cell in cells) {
                val bold = Regex("^\\*\\*(.+)\\*\\*$").find(cell)?.groupValues?.get(1)
                if (bold != null && bold.matches(Regex(".*[.?…]$"))) out += no to bold
            }
            if (firstColumn && !Regex("^\\*\\*(.+)\\*\\*$").matches(head)) out += no to head
        }
        file.readLines().forEachIndexed { i, line ->
            for (m in Regex("\\*\\*\"([^\"]+)\"\\*\\*").findAll(line)) out += (i + 1) to m.groupValues[1]
        }
        return out
    }

    @Test
    fun everyMessageQuotedInTheGuideIsAnAppMessage() {
        val files = guide.listFiles { f -> f.name.endsWith(".md") }.orEmpty()
        assertTrue(files.size >= 15, "the guide folder was not found")
        val missing = ArrayList<String>()
        var checked = 0
        for (f in files.sortedBy { it.name }) for ((no, q) in quotes(f)) {
            checked++
            if (!exists(q)) missing += "${f.name}:$no: $q"
        }
        assertTrue(checked >= 20, "too few quotes found ($checked): the rule has stopped matching the guide")
        assertTrue(missing.isEmpty(), "not in strings.xml:\n" + missing.joinToString("\n"))
    }
}
