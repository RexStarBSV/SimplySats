// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.i18n

import java.io.File
import kotlin.system.exitProcess

/**
 * The automated checks of the translations (the `checkTranslations` Gradle task): every key in every language, no extra
 * key, no empty value, every placeholder, entity, tag and escaped quote as in the English, fixed strings not copied, no
 * em dash, the protected terms kept.
 */
object TranslationCheck {
    /** Language folder of every translation. */
    val LANGUAGES = linkedMapOf(
        "de" to "values-de",
        "es" to "values-es",
        "fr" to "values-fr",
        "ja" to "values-ja",
        "pt" to "values-pt",
        "ru" to "values-ru",
        "zh-CN" to "values-zh-rCN",
    )

    val PROTECTED = listOf(
        "BSV", "sats", "PayMail", "BIP 39", "BIP 38", "xpub", "XPUB", "WIF", "Tor", "Sable", "age", "SHA-256", "QR",
        "SimplySats", "SimplyCash", "Inkan Checker", "Print ID",
    )

    /** The plural forms each language needs (what Android lint asks for). */
    val QUANTITIES = mapOf(
        "de" to setOf("one", "other"),
        "es" to setOf("one", "many", "other"),
        "fr" to setOf("one", "many", "other"),
        "ja" to setOf("other"),
        "pt" to setOf("one", "many", "other"),
        "ru" to setOf("one", "few", "many", "other"),
        "zh-CN" to setOf("other"),
    )

    private const val EM_DASH = '\u2014'

    class Res(val plural: Boolean, val translatable: Boolean, val items: Map<String, String>)

    private val COMMENT = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
    private val PLURALS = Regex("<plurals\\s+name=\"([^\"]+)\"([^>]*)>(.*?)</plurals>", RegexOption.DOT_MATCHES_ALL)
    private val ITEM = Regex("<item\\s+quantity=\"([a-z]+)\"\\s*>(.*?)</item>", RegexOption.DOT_MATCHES_ALL)
    private val STRING = Regex("<string\\s+name=\"([^\"]+)\"([^>]*)>(.*?)</string>", RegexOption.DOT_MATCHES_ALL)

    /** Reads a strings file. Anything that is not a string, a plurals or the wrapper is reported through [problems]. */
    fun parse(xml: String, problems: MutableList<String> = ArrayList()): LinkedHashMap<String, Res> {
        val out = LinkedHashMap<String, Res>()
        var rest = COMMENT.replace(xml, "")
        fun add(name: String, res: Res) {
            if (out.put(name, res) != null) problems += "$name: defined twice"
        }
        rest = PLURALS.replace(rest) { m ->
            val items = LinkedHashMap<String, String>()
            val left = ITEM.replace(m.groupValues[3]) { i ->
                if (items.put(i.groupValues[1], i.groupValues[2]) != null) problems += "${m.groupValues[1]}: quantity ${i.groupValues[1]} twice"
                ""
            }
            if (left.isNotBlank()) problems += "${m.groupValues[1]}: unrecognised content in the plurals"
            add(m.groupValues[1], Res(true, !m.groupValues[2].contains("translatable=\"false\""), items))
            ""
        }
        rest = STRING.replace(rest) { m ->
            add(m.groupValues[1], Res(false, !m.groupValues[2].contains("translatable=\"false\""), mapOf("" to m.groupValues[3])))
            ""
        }
        val leftover = rest.replace(Regex("<\\?xml[^>]*\\?>"), "").replace("<resources>", "").replace("</resources>", "").trim()
        if (leftover.isNotEmpty()) problems += "unrecognised content: " + leftover.take(60)
        return out
    }

    private val PLACEHOLDER = Regex("%(?:\\d+\\$)?[-#+ 0,(]*\\d*(?:\\.\\d+)?[a-zA-Z%]")
    private val ENTITY = Regex("&(?:[a-zA-Z]+|#\\d+|#x[0-9a-fA-F]+);")
    private val TAG = Regex("</?[a-zA-Z][^>]*>")
    private val ESCAPE = Regex("\\\\(?:\"|n|t|@|\\?|\\\\|u[0-9a-fA-F]{4})")

    /** The placeholders, entities, tags and escapes of a text, as a sorted list (order in the sentence may change). */
    fun signature(text: String): List<String> =
        (PLACEHOLDER.findAll(text) + ENTITY.findAll(text) + TAG.findAll(text) + ESCAPE.findAll(text)).map { it.value }.sorted().toList()

    private fun termRegex(term: String) = Regex("(?<![A-Za-z0-9])" + Regex.escape(term) + "(?![A-Za-z0-9])")

    /** Problems of one text against its English. Empty when it is fine. */
    fun checkText(key: String, english: String, text: String): List<String> {
        val p = ArrayList<String>()
        if (text.isBlank()) return listOf("$key: empty value")
        if (signature(english) != signature(text)) {
            p += "$key: placeholders, entities, tags or escaped quotes differ from the English: ${signature(english)} against ${signature(text)}"
        }
        if (PLACEHOLDER.replace(text, "").contains('%')) p += "$key: a stray percent sign"
        if (Regex("(?<!\\\\)'").containsMatchIn(text)) p += "$key: an apostrophe without a backslash"
        if (Regex("(?<!\\\\)\"").containsMatchIn(text)) p += "$key: a double quote without a backslash"
        if (text.contains(EM_DASH)) p += "$key: an em dash"
        for (term in PROTECTED) {
            if (termRegex(term).containsMatchIn(english) && !termRegex(term).containsMatchIn(text)) p += "$key: the protected term \"$term\" is missing"
        }
        return p
    }

    /** Every problem of one translation file against the English file. */
    fun check(lang: String, english: String, translation: String): List<String> {
        val p = ArrayList<String>()
        val en = parse(english)
        val tr = parse(translation, p)
        if (english.contains(EM_DASH)) p += "the English file has an em dash"
        if (translation.contains(EM_DASH)) p += "$lang: an em dash in the file"
        val allowed = QUANTITIES[lang]
        for ((name, e) in en) {
            val t = tr[name]
            if (!e.translatable) {
                if (t != null) p += "$lang/$name: a string that is not translatable was copied"
                continue
            }
            if (t == null) { p += "$lang/$name: missing"; continue }
            if (e.plural != t.plural) { p += "$lang/$name: a string and a plurals do not match"; continue }
            if (!e.plural) {
                p += checkText("$lang/$name", e.items.getValue(""), t.items.getValue(""))
            } else {
                val other = e.items.getValue("other")
                if ("other" !in t.items) p += "$lang/$name: no quantity other"
                if (allowed != null && !allowed.containsAll(t.items.keys)) p += "$lang/$name: quantities ${t.items.keys} are more than $allowed"
                if (allowed != null && !t.items.keys.containsAll(allowed)) p += "$lang/$name: quantities ${t.items.keys} are fewer than $allowed"
                for ((q, v) in t.items) p += checkText("$lang/$name/$q", other, v)
            }
        }
        for (name in tr.keys) if (name !in en) p += "$lang/$name: not in the English file"
        return p
    }

    /** All seven languages under a `res` folder. */
    fun checkAll(res: File): List<String> {
        val english = File(res, "values/strings.xml")
        if (!english.isFile) return listOf("${english.path} is missing")
        val en = english.readText()
        val p = ArrayList<String>()
        for ((lang, folder) in LANGUAGES) {
            val f = File(res, "$folder/strings.xml")
            if (!f.isFile) { p += "$lang: ${f.path} is missing"; continue }
            p += check(lang, en, f.readText())
        }
        val known = LANGUAGES.values.toSet()
        res.listFiles { f -> f.isDirectory && f.name.startsWith("values-") && File(f, "strings.xml").isFile }.orEmpty()
            .filter { it.name !in known }.forEach { p += "${it.name} has a strings file but is not one of the seven languages" }
        return p
    }
}

/** `checkTranslations`: the argument is the `res` folder of the app. */
object TranslationCheckTool {
    @JvmStatic
    fun main(args: Array<String>) {
        val problems = TranslationCheck.checkAll(File(args[0]))
        if (problems.isNotEmpty()) {
            System.err.println("checkTranslations found ${problems.size} problem(s):")
            problems.take(200).forEach { System.err.println("  $it") }
            exitProcess(1)
        }
        println("checkTranslations: every language passes")
    }
}
