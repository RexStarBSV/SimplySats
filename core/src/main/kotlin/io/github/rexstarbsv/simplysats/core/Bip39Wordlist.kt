// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

/**
 * The canonical BIP39 English wordlist (2048 words, sha256 2f5eed53…), loaded from resources. Index
 * order is the standard: abandon=0 … zoo=2047, the same list every BIP39 wallet uses, so SeedQR
 * word indices and generated mnemonics are interoperable.
 */
object Bip39Wordlist {
    val words: List<String> by lazy { load() }
    private val index: Map<String, Int> by lazy { words.withIndex().associate { it.value to it.index } }

    fun wordAt(i: Int): String {
        require(i in 0..2047) { "word index out of range" }
        return words[i]
    }

    fun indexOf(word: String): Int {
        val i = index[word]
        require(i != null) { "not a BIP39 word" }
        return i
    }

    fun isWord(word: String): Boolean = index.containsKey(word)

    private fun load(): List<String> {
        val stream = Bip39Wordlist::class.java.getResourceAsStream("/bip39-english.txt")
            ?: error("bip39-english.txt missing from resources")
        val list = stream.bufferedReader(Charsets.UTF_8).readLines().map { it.trim() }.filter { it.isNotEmpty() }
        check(list.size == 2048) { "expected 2048 words, got ${list.size}" }
        return list
    }
}
