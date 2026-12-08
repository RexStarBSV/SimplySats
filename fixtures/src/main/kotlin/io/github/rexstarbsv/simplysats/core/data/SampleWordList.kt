// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.data

import java.security.MessageDigest

internal fun sha256(text: String): ByteArray =
    MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))

internal fun ByteArray.hex(): String = joinToString("") { "%02x".format(it) }

class SampleWordList : WordList {
    private val words = (
        "abandon ability able about above absent absorb abstract absurd abuse access accident account accuse " +
            "achieve acid acoustic acquire across act action actor actress actual adapt add addict address " +
            "adjust admit adult advance advice aerobic affair afford afraid again age agent agree ahead aim " +
            "air airport aisle alarm album alcohol alert alien all alley allow almost alone alpha already " +
            "also alter always amateur amazing among amount amused analyst anchor ancient anger angle angry " +
            "animal ankle announce annual another answer antenna antique anxiety any apart apology appear"
        ).split(' ')

    val size: Int get() = words.size

    fun wordAt(i: Int): String = words[Math.floorMod(i, words.size)]

    override fun suggest(prefix: String, limit: Int): List<String> {
        val p = prefix.trim().lowercase()
        if (p.isEmpty()) return emptyList()
        return words.filter { it.startsWith(p) }.take(limit)
    }

    override fun contains(word: String): Boolean = word.trim().lowercase() in words
}
