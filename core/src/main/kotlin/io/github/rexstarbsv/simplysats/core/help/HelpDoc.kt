// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.help

import io.github.rexstarbsv.simplysats.core.model.LanguageChoice
import java.util.Locale

/** One styled run of text. [target] is a section id for an internal link, or null. [url] is shown as text, never opened. */
data class HelpSpan(val text: String, val bold: Boolean = false, val code: Boolean = false, val target: String? = null)

sealed interface HelpBlock {
    /** The anchor of a heading, or null for the other blocks. */
    val anchor: String? get() = null
    data class Heading(val level: Int, val id: String, val spans: List<HelpSpan>) : HelpBlock { override val anchor get() = id }
    data class Para(val spans: List<HelpSpan>) : HelpBlock
    data class Bullet(val spans: List<HelpSpan>) : HelpBlock
    data class Numbered(val number: Int, val spans: List<HelpSpan>) : HelpBlock
    data class Code(val text: String) : HelpBlock
}

/** The in-app manual as blocks. Only plain text comes out: no HTML, no images, no remote content, and no external link is ever opened. */
class HelpDoc(val blocks: List<HelpBlock>) {
    val ids: List<String> = blocks.mapNotNull { (it as? HelpBlock.Heading)?.id }

    fun indexOf(id: String): Int = blocks.indexOfFirst { it is HelpBlock.Heading && it.id == id }

    /** Every internal link target used in the text. */
    fun linkTargets(): List<String> = blocks.flatMap { b ->
        when (b) {
            is HelpBlock.Heading -> b.spans
            is HelpBlock.Para -> b.spans
            is HelpBlock.Bullet -> b.spans
            is HelpBlock.Numbered -> b.spans
            is HelpBlock.Code -> emptyList()
        }
    }.mapNotNull { it.target }
}

object HelpParser {
    private val headingRe = Regex("""^(#{1,3}) (.*?)\s*\{#([a-z0-9-]+)\}\s*$""")
    private val numberedRe = Regex("""^(\d+)\. (.*)$""")
    private val inlineRe = Regex("""\*\*(.+?)\*\*|`([^`\n]+)`|\[([^\]\n]+)]\(([^)\s]+)\)""")

    fun parse(text: String): HelpDoc {
        val blocks = ArrayList<HelpBlock>()
        val lines = text.replace("\r\n", "\n").split("\n")
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            when {
                line.isBlank() -> i++
                line.startsWith("```") -> {
                    val sb = StringBuilder()
                    i++
                    while (i < lines.size && !lines[i].startsWith("```")) { sb.append(lines[i]).append('\n'); i++ }
                    require(i < lines.size) { "unclosed code block" }
                    i++
                    blocks += HelpBlock.Code(sb.toString().trimEnd('\n'))
                }
                line.startsWith("#") -> {
                    val m = requireNotNull(headingRe.matchEntire(line)) { "heading without an id: $line" }
                    blocks += HelpBlock.Heading(m.groupValues[1].length, m.groupValues[3], spans(m.groupValues[2]))
                    i++
                }
                line.startsWith("|") || line.trimStart().startsWith("<") && !line.trimStart().startsWith("<http") ->
                    throw IllegalArgumentException("tables and HTML are not supported: $line")
                else -> {
                    val bullet = line.startsWith("- ")
                    val num = numberedRe.matchEntire(line)
                    val sb = StringBuilder(if (bullet) line.drop(2) else num?.groupValues?.get(2) ?: line)
                    i++
                    while (i < lines.size && lines[i].isNotBlank() && !lines[i].startsWith("#") && !lines[i].startsWith("```") &&
                        !lines[i].trimStart().startsWith("- ") && !numberedRe.matches(lines[i].trimStart())
                    ) {
                        sb.append(' ').append(lines[i].trim()); i++
                    }
                    // a nested bullet line ("   - x") is read as a bullet of its own
                    val sp = spans(sb.toString())
                    blocks += when {
                        bullet -> HelpBlock.Bullet(sp)
                        num != null -> HelpBlock.Numbered(num.groupValues[1].toInt(), sp)
                        else -> HelpBlock.Para(sp)
                    }
                    while (i < lines.size && (lines[i].trimStart().startsWith("- ") && lines[i].startsWith(" "))) {
                        val nested = StringBuilder(lines[i].trimStart().drop(2)); i++
                        while (i < lines.size && lines[i].isNotBlank() && lines[i].startsWith(" ") && !lines[i].trimStart().startsWith("- ")) { nested.append(' ').append(lines[i].trim()); i++ }
                        blocks += HelpBlock.Bullet(spans(nested.toString()))
                    }
                }
            }
        }
        return HelpDoc(blocks)
    }

    fun spans(s: String): List<HelpSpan> {
        val out = ArrayList<HelpSpan>()
        var last = 0
        for (m in inlineRe.findAll(s)) {
            if (m.range.first > last) out += HelpSpan(s.substring(last, m.range.first))
            val g = m.groupValues
            when {
                g[1].isNotEmpty() -> out += spans(g[1]).map { it.copy(bold = true) }
                g[2].isNotEmpty() -> out += HelpSpan(g[2], code = true)
                g[4].startsWith("#") -> out += HelpSpan(g[3], target = g[4].drop(1))
                else -> out += HelpSpan("${g[3]} (${g[4]})")
            }
            last = m.range.last + 1
        }
        if (last < s.length) out += HelpSpan(s.substring(last))
        return out
    }
}

object HelpFiles {
    /** The eight languages of the manual, as the file name part: README.<tag>.md. */
    val tags: List<String> = LanguageChoice.values().mapNotNull { it.tag }

    /** The asset path of the manual in the language the app runs in; English for any other language. */
    fun assetFor(locale: Locale): String = "help/README.${LanguageChoice.resourceLanguage(locale).tag ?: "en"}.md"

    const val FALLBACK = "help/README.en.md"
}
