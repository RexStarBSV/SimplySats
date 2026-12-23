// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.help

import java.io.File
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The in-app manual: every language has every section, every internal link resolves, and the English text still states what the GitHub README states. */
class HelpManualTest {
    private val dir = File("../app/src/main/assets/help")
    private fun manual(tag: String) = File(dir, "README.$tag.md").readText()
    private fun parsed(tag: String) = HelpParser.parse(manual(tag))
    private val english = parsed("en")

    private fun plain(t: String) = t.replace("**", "").replace("`", "")
        .replace(Regex("""\[([^\]]+)]\([^)]*\)"""), "$1").replace(Regex("""\{#[a-z0-9-]+}"""), "").replace(Regex("""\s+"""), " ")

    @Test
    fun theEightLanguagesAreAllThere() {
        assertEquals(setOf("en", "de", "es", "fr", "ja", "pt", "ru", "zh-CN"), HelpFiles.tags.toSet())
        for (t in HelpFiles.tags) assertTrue(File(dir, "README.$t.md").isFile, "README.$t.md is missing")
    }

    @Test
    fun everyLanguageHasEveryEnglishSectionIdInTheSameOrder() {
        assertTrue(english.ids.size >= 40, "the English manual has its sections")
        assertEquals(english.ids.size, english.ids.toSet().size, "an id is used twice in English")
        for (t in HelpFiles.tags) {
            val doc = parsed(t)
            assertEquals(english.ids, doc.ids, "$t: section ids differ from English")
            assertEquals(english.blocks.map { it::class }, doc.blocks.map { it::class }, "$t: block structure differs from English")
        }
    }

    @Test
    fun everyInternalLinkResolvesInEveryLanguage() {
        for (t in HelpFiles.tags) {
            val doc = parsed(t)
            val missing = doc.linkTargets().filter { it !in doc.ids }
            assertTrue(missing.isEmpty(), "$t: links with no section: $missing")
            assertEquals(english.linkTargets(), doc.linkTargets(), "$t: links differ from English")
        }
    }

    @Test
    fun theContentsLinkEveryTopLevelSection() {
        val h2 = english.blocks.filterIsInstance<HelpBlock.Heading>().filter { it.level == 2 && it.id != "contents" }.map { it.id }
        val contents = english.blocks.drop(english.indexOf("contents") + 1).takeWhile { it !is HelpBlock.Heading }
            .filterIsInstance<HelpBlock.Numbered>().flatMap { it.spans }.mapNotNull { it.target }
        assertEquals(h2, contents)
    }

    @Test
    fun everyTopLevelSectionIsLinkedFromSomewhere() {
        val linked = english.linkTargets().toSet()
        val loose = english.blocks.filterIsInstance<HelpBlock.Heading>().filter { it.level == 2 && it.id !in linked }.map { it.id }
        assertTrue(loose.isEmpty(), "no link leads to: $loose")
    }

    /** The private list the publish script uses (one expression per line); empty when the file is not present here. */
    private fun privateNames(): List<Regex> {
        val path = System.getenv("SIMPLYSATS_FORBIDDEN_NAMES") ?: return emptyList()
        val f = File(path)
        assertTrue(f.isFile, "SIMPLYSATS_FORBIDDEN_NAMES is set but is not a file")
        val names = f.readLines().filter { it.isNotBlank() }.map { Regex(it.trim(), RegexOption.IGNORE_CASE) }
        assertTrue(names.isNotEmpty(), "SIMPLYSATS_FORBIDDEN_NAMES names an empty file")
        return names
    }

    @Test
    fun noEmDashNoHtmlNoProductNames() {
        for (t in HelpFiles.tags) {
            val text = manual(t)
            assertTrue('—' !in text, "$t has an em dash")
            for (w in listOf("<img", "<a ", "<table")) assertTrue(w !in text, "$t mentions $w")
            for (re in privateNames()) assertTrue(!re.containsMatchIn(text), "$t holds a match of the private list")
        }
    }

    @Test
    fun theLanguageOfTheAppPicksTheFile() {
        assertEquals("help/README.de.md", HelpFiles.assetFor(Locale.GERMAN))
        assertEquals("help/README.zh-CN.md", HelpFiles.assetFor(Locale.forLanguageTag("zh-CN")))
        assertEquals("help/README.pt.md", HelpFiles.assetFor(Locale.forLanguageTag("pt-BR")))
        assertEquals("help/README.en.md", HelpFiles.assetFor(Locale.forLanguageTag("it")))
        assertEquals("help/README.en.md", HelpFiles.assetFor(Locale.forLanguageTag("zh-TW")))
    }

    @Test
    fun theParserMakesLinksAndRefusesHtml() {
        val d = HelpParser.parse("# T {#t}\n\nSee [x](#t) and [site](https://example.org) **b** `c`.\n")
        val sp = (d.blocks[1] as HelpBlock.Para).spans
        assertEquals("t", sp.first { it.target != null }.target)
        assertTrue(sp.any { it.text == "site (https://example.org)" && it.target == null })
        assertTrue(sp.any { it.bold } && sp.any { it.code })
        kotlin.runCatching { HelpParser.parse("# T {#t}\n\n<b>x</b>\n") }.let { assertTrue(it.isFailure) }
        kotlin.runCatching { HelpParser.parse("# T\n") }.let { assertTrue(it.isFailure) }
    }

    @Test
    fun theEnglishManualStatesEveryFactOfTheReadme() {
        val readme = plain(File("../README.md").readText())
        val en = plain(File(dir, "README.en.md").readText())
        val lines = File("../docs/inapp/facts.txt").readLines()
        val facts = lines.filter { it.startsWith("fact: ") }.map { it.removePrefix("fact: ") }
        assertTrue(facts.size >= 300, "the checklist is the whole README")
        val notInReadme = facts.filter { it !in readme }
        val notInManual = facts.filter { it !in en }
        assertTrue(notInReadme.isEmpty(), "the README no longer says (update docs/inapp/facts.txt and the manual): $notInReadme")
        assertTrue(notInManual.isEmpty(), "the in-app manual no longer says: $notInManual")
    }

    @Test
    fun everyReadmeSectionIsMappedToASectionOfTheManual() {
        val map = File("../docs/inapp/facts.txt").readLines().filter { it.startsWith("section: ") }
            .associate { l -> l.removePrefix("section: ").split(" => ").let { it[0] to it[1] } }
        val headings = File("../README.md").readLines().filter { it.startsWith("## ") }.map { it.removePrefix("## ") }
        val unmapped = headings.filter { it !in map }
        assertTrue(unmapped.isEmpty(), "README sections with no place in the manual (add them to docs/inapp/facts.txt): $unmapped")
        for ((h, id) in map) assertTrue(id in english.ids, "$h maps to $id, which the manual does not have")
    }
}
