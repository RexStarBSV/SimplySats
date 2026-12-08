// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.data

import io.github.rexstarbsv.simplysats.core.Bip39Wordlist

/** The 2048 BIP 39 English words, for typing and checking words. */
class Bip39WordList : WordList {
    override fun suggest(prefix: String, limit: Int): List<String> {
        val p = prefix.trim().lowercase()
        if (p.isEmpty()) return emptyList()
        return Bip39Wordlist.words.filter { it.startsWith(p) }.take(limit)
    }

    override fun contains(word: String): Boolean = Bip39Wordlist.isWord(word.trim().lowercase())
}
