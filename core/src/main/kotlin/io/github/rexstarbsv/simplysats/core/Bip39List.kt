// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.security.MessageDigest
import java.text.Normalizer

/**
 * The ten official BIP 39 word lists, read by the SimplyCash import only. The wallet's own words stay English
 * ([Bip39Wordlist]); nothing here changes how a wallet is made or restored.
 *
 * Each list is the file of the same name in bitcoin/bips, bip-0039 (MIT), 2048 distinct words, held as the official
 * files hold them (already NFKD). A word typed composed or in full width is NFKD-normalised before it is looked up.
 * The seed depends on the text of the words only, so the list matters for the checksum and for completing short words.
 */
enum class Bip39List(val id: String, val sha256: String, val completesPrefixes: Boolean) {
    ENGLISH("english", "2f5eed53a4727b4bf8880d8f3f199efc90e58503646d9ff8eff3a2ed3b24dbda", true),
    CHINESE_SIMPLIFIED("chinese_simplified", "5c5942792bd8340cb8b27cd592f1015edf56a8c5b26276ee18a482428e7c5726", false),
    CHINESE_TRADITIONAL("chinese_traditional", "417b26b3d8500a4ae3d59717d7011952db6fc2fb84b807f3f94ac734e89c1b5f", false),
    CZECH("czech", "7e80e161c3e93d9554c2efb78d4e3cebf8fc727e9c52e03b83b94406bdcc95fc", true),
    FRENCH("french", "ebc3959ab7801a1df6bac4fa7d970652f1df76b683cd2f4003c941c63d517e59", false),
    ITALIAN("italian", "d392c49fdb700a24cd1fceb237c1f65dcc128f6b34a8aacb58b59384b5c648c2", true),
    JAPANESE("japanese", "2eed0aef492291e061633d7ad8117f1a2b03eb80a29d0e4e3117ac2528d05ffd", false),
    KOREAN("korean", "9e95f86c167de88f450f0aaf89e87f6624a57f973c67b516e338e8e8b8897f60", false),
    PORTUGUESE("portuguese", "2685e9c194c82ae67e10ba59d9ea5345a23dc093e92276fc5361f6667d79cd3f", true),
    SPANISH("spanish", "46846a5a0139d1e3cb77293e521c2865f7bcdb82c44e8d0a06a2cd0ecba48c0b", false);

    /** The words in index order, NFKD, as in the official file. */
    val words: List<String> by lazy { load() }
    private val index: Map<String, Int> by lazy { words.withIndex().associate { it.value to it.index } }

    fun indexOf(word: String): Int? = index[word]
    fun isWord(word: String): Boolean = index.containsKey(word)

    /**
     * The one word that starts with [prefix] (four code points), or null when none or more than one does. Only
     * lists whose official words are unique by their first four code points complete ([completesPrefixes]);
     * a test checks that by code.
     */
    fun complete(prefix: String): String? {
        if (!completesPrefixes || prefix.codePointCount(0, prefix.length) != 4) return null
        return words.filter { it.startsWith(prefix) }.singleOrNull()
    }

    /** The generalised BIP 39 check for the words of this list (12 or more, a multiple of 3). False when a word is not on the list. */
    fun checksumOk(wordsIn: List<String>): Boolean {
        if (wordsIn.size < 12 || wordsIn.size % 3 != 0 || wordsIn.size > ImportKeys.MAX_WORDS) return false
        val indexes = wordsIn.map { indexOf(it) ?: return false }
        val bits = indexes.joinToString("") { it.toString(2).padStart(11, '0') }
        val cs = bits.length / 33
        val entropy = ByteArray((bits.length - cs) / 8) { bits.substring(it * 8, it * 8 + 8).toInt(2).toByte() }
        val sum = MessageDigest.getInstance("SHA-256").digest(entropy)
        val expected = sum.joinToString("") { (it.toInt() and 0xff).toString(2).padStart(8, '0') }.substring(0, cs)
        return bits.substring(bits.length - cs) == expected
    }

    /** Entropy (16 to 32 bytes) to words of this list, joined by a plain space. */
    fun entropyToWords(entropy: ByteArray): List<String> {
        require(entropy.size in 16..32 && entropy.size % 4 == 0) { "invalid entropy length" }
        val cs = entropy.size * 8 / 32
        val sum = MessageDigest.getInstance("SHA-256").digest(entropy)
        val bits = (entropy.joinToString("") { (it.toInt() and 0xff).toString(2).padStart(8, '0') } +
            sum.joinToString("") { (it.toInt() and 0xff).toString(2).padStart(8, '0') }.substring(0, cs))
        return bits.chunked(11).map { words[it.toInt(2)] }
    }

    private fun load(): List<String> {
        val stream = Bip39List::class.java.getResourceAsStream("/bip39-$id.txt") ?: error("bip39-$id.txt missing from resources")
        val list = stream.bufferedReader(Charsets.UTF_8).readLines().map { Normalizer.normalize(it.trim(), Normalizer.Form.NFKD) }.filter { it.isNotEmpty() }
        check(list.size == 2048 && list.toSet().size == 2048) { "$id: expected 2048 distinct words" }
        return list
    }
}
