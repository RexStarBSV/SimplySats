// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.text.Normalizer
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * What a typed recovery phrase actually IS, when the wallet cannot restore it.
 *
 * The bug this closes: a phrase from ElectrumSV carries no BIP39 checksum of its own, so it almost
 * always fails one. Telling its owner "these words are not a valid recovery phrase" is true of BIP39
 * and completely misleading — it sends them hunting a passphrase they remember perfectly well. The
 * same went for a Spanish phrase, for four-letter paper backups, and for one transposed word.
 *
 * "Almost always", not "never": an Electrum seed is drawn from the same English wordlist, so about one
 * in sixteen 12-word Electrum seeds satisfies the BIP39 checksum by chance (4 check bits). Such a
 * phrase restores a perfectly good BIP39 wallet that is NOT the Electrum wallet the words came from.
 * Measured at 231 and 257 of 4000 in two independent runs. This is why a phrase that restores is
 * reported as restorable and the Electrum reading is offered as the ALTERNATIVE it is, never as a
 * verdict that overrides a working restore.
 *
 * Everything here is offline and derives nothing: no key, no seed, no address. It reads the typed
 * text, names the format, and returns. The only secret-shaped thing it ever returns is a word
 * POSITION (never a word), so a verdict is safe to show and safe to put in a bug report.
 *
 * Restoring these formats is separate work, deliberately not in this release.
 */
sealed interface SeedOrigin {

    /** A standard BIP39 English phrase whose checksum passes: this wallet restores it. */
    data class Bip39English(val words: Int) : SeedOrigin

    /** Every word is in one of the other nine BIP39 lists. Derivation would be identical; not yet read. */
    data class Bip39OtherLanguage(val language: String, val words: Int) : SeedOrigin

    /**
     * Real BIP39 English words, a valid count, but the checksum fails: at least one word is wrong.
     *
     * [repairs] are changes that WOULD make the phrase valid. They are not a diagnosis and must never
     * be worded as one. Measured on 250 trials per case: naming "the likely wrong word" is right 100%
     * of the time when the fault really is one mistyped lookalike word, and 0% of the time when two
     * words were swapped or a word was replaced by an unrelated one — and nothing in the phrase says
     * which of those happened. Stated as "this change would also make it valid" every entry is true in
     * every case, and the owner, who has the paper, decides. Empty when there is no short list worth
     * showing.
     */
    data class Bip39BadChecksum(val words: Int, val repairs: List<Repair>) : SeedOrigin

    /** A change that would make a failing phrase satisfy the BIP39 checksum. Positions are 1-based. */
    sealed interface Repair {
        /** Replacing the word at [position] with a similar list word would make the phrase valid. */
        data class OneWord(val position: Int) : Repair

        /** Swapping the words at [first] and [first] + 1 would make the phrase valid. */
        data class SwapAdjacent(val first: Int) : Repair
    }

    /** Words shortened to their first four letters, as paper backups often are. BIP39 words are unique in four. */
    data class Bip39Abbreviated(val words: Int) : SeedOrigin

    /**
     * An Electrum-family seed: ElectrumSV, Electrum, and the wallets that copied them. [kind] is the
     * seed version the phrase carries — "standard", "segwit" or "two-factor". Only returned when the
     * phrase could not also be a mistyped BIP39 phrase; otherwise see [ElectrumOrBip39].
     */
    data class ElectrumSeed(val kind: String) : SeedOrigin

    /**
     * The phrase carries an Electrum seed version AND is a valid-length run of English BIP39 words
     * that fails the BIP39 checksum. Both readings are live and nothing in the phrase decides between
     * them, so both are shown.
     *
     * Electrum seeds use the same English wordlist, so an Electrum seed ALWAYS looks like this. The
     * other way round, about 1 BIP39 phrase in 230 with a single wrong word lands on an Electrum seed
     * version by chance (1/256 for "01", plus 2/4096 for "100" and "101"; measured 16 of 4000, 0.40%,
     * against 0.44% predicted). Calling those an Electrum seed told their owner "checking the words
     * again will not help" — the exact opposite of what they needed, and a same-day regression of the
     * commit that was meant to stop misdescribing refused phrases.
     */
    data class ElectrumOrBip39(val kind: String, val words: Int, val repairs: List<Repair>) : SeedOrigin

    /** An Electrum 1.x master seed written as 32 or 64 hex characters. */
    data object ElectrumOldHex : SeedOrigin

    /** 20 or 33 words that are not BIP39: the shape of a Trezor Shamir (SLIP39) backup share. */
    data class Slip39Share(val words: Int) : SeedOrigin

    /** A BIP32 master private key. SimplySats already imports these — see [ImportKeys]. */
    data object MasterKeyXprv : SeedOrigin

    /** A BIP32 public key: watch-only, no spending. */
    data object WatchKeyXpub : SeedOrigin

    /** A single private key in wallet import format. */
    data object WifKey : SeedOrigin

    /** A passphrase-encrypted private key (BIP38), as Casascius physical coins carry. */
    data object Bip38Key : SeedOrigin

    /** A Casascius mini private key. */
    data object MiniKey : SeedOrigin

    /** 32 or 64 hex characters: raw entropy or a raw seed, origin unknown. */
    data object RawHex : SeedOrigin

    /** Nothing recognised. [words] is how many whitespace-separated tokens were read. */
    data class Unrecognised(val words: Int) : SeedOrigin

    companion object {
        /** Electrum seed-version prefixes of hmac_sha512("Seed version", normalised phrase). */
        private val ELECTRUM_PREFIXES: Map<String, String> = linkedMapOf(
            "100" to "segwit",
            "101" to "two-factor",
            "01" to "standard",
        )

        private val VALID_BIP39_COUNTS = setOf(12, 15, 18, 21, 24)

        /**
         * Name what [text] is. Order matters: the single-token key shapes are settled first, then the
         * BIP39 checks (which are what the user most often means), then Electrum, then the shapes we
         * can only recognise by their size.
         */
        fun detect(text: String): SeedOrigin {
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return Unrecognised(0)
            val tokens = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }

            if (tokens.size == 1) {
                singleToken(tokens[0])?.let { return it }
            }

            val words = Bip39.normalizeWords(trimmed)

            // A valid English phrase: the case that already works.
            if (words.size in VALID_BIP39_COUNTS && Bip39.isValidMnemonic(trimmed)) {
                return Bip39English(words.size)
            }

            val allEnglish = words.isNotEmpty() && words.all { Bip39Wordlist.isWord(it) }
            val bip39Shaped = allEnglish && words.size in VALID_BIP39_COUNTS
            // Electrum names only phrases it could have written, so one word off every list is a typo.
            val electrum = if (allEnglish || languageOf(words) != null) electrumKind(trimmed) else null

            // The seed-version HMAC is NOT decisive on its own, which is what the first version of this
            // got wrong. It only settles the question when the phrase could not be a BIP39 phrase at all.
            if (electrum != null) {
                return if (bip39Shaped) ElectrumOrBip39(electrum, words.size, repairs(words)) else ElectrumSeed(electrum)
            }

            if (bip39Shaped) return Bip39BadChecksum(words.size, repairs(words))

            // Four-letter paper backups. Checked after the full-word paths so a real phrase is never
            // mistaken for an abbreviation of itself.
            if (words.size in VALID_BIP39_COUNTS && words.all { it.length in 3..4 } &&
                words.all { prefixMatches(it).size == 1 }
            ) {
                return Bip39Abbreviated(words.size)
            }

            if (words.isNotEmpty() && !allEnglish) {
                languageOf(words)?.let { return Bip39OtherLanguage(it, words.size) }
            }

            if (words.size == 20 || words.size == 33) return Slip39Share(words.size)

            return Unrecognised(words.size)
        }

        /** The key and hex shapes that arrive as one token. */
        private fun singleToken(token: String): SeedOrigin? = when {
            token.startsWith("xprv") || token.startsWith("tprv") -> MasterKeyXprv
            token.startsWith("xpub") || token.startsWith("tpub") -> WatchKeyXpub
            token.startsWith("6P", ignoreCase = true) && token.length == 58 -> Bip38Key
            token.length == 22 || token.length == 30 -> if (token.startsWith("S", ignoreCase = true)) MiniKey else null
            // WIF: 51 characters from a 5, or 52 from a K or an L (compressed).
            token.length == 51 && token.startsWith("5") -> WifKey
            token.length == 52 && (token.startsWith("K", ignoreCase = true) || token.startsWith("L", ignoreCase = true)) -> WifKey
            isHex(token) && (token.length == 32 || token.length == 64) -> ElectrumOldHex
            isHex(token) && (token.length == 128) -> RawHex
            else -> null
        }

        /** Which Electrum seed version [phrase] carries, or null when it carries none. */
        fun electrumKind(phrase: String): String? {
            val normalised = electrumNormalize(phrase)
            if (normalised.isEmpty()) return null
            val mac = Mac.getInstance("HmacSHA512")
            mac.init(SecretKeySpec("Seed version".toByteArray(Charsets.UTF_8), "HmacSHA512"))
            val digest = mac.doFinal(normalised.toByteArray(Charsets.UTF_8)).joinToString("") {
                (it.toInt() and 0xff).toString(16).padStart(2, '0')
            }
            return ELECTRUM_PREFIXES.entries.firstOrNull { digest.startsWith(it.key) }?.value
        }

        /**
         * Electrum's own normalisation, which its seed-version check is defined over: NFKD, lowercase,
         * combining marks dropped, whitespace collapsed, and whitespace BETWEEN two CJK characters
         * removed entirely. The CJK rule is why a Japanese Electrum seed verifies at all.
         */
        fun electrumNormalize(text: String): String {
            val n = Normalizer.normalize(text, Normalizer.Form.NFKD).lowercase()
            val noMarks = buildString { for (c in n) if (Character.getType(c).toByte() != Character.NON_SPACING_MARK) append(c) }
            val collapsed = noMarks.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
            return buildString {
                for (i in collapsed.indices) {
                    val c = collapsed[i]
                    val between = c == ' ' && i > 0 && i < collapsed.length - 1 &&
                        isCjk(collapsed[i - 1]) && isCjk(collapsed[i + 1])
                    if (!between) append(c)
                }
            }
        }

        private fun isCjk(c: Char): Boolean {
            val b = Character.UnicodeBlock.of(c) ?: return false
            return b == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS ||
                b == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A ||
                b == Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS ||
                b == Character.UnicodeBlock.HIRAGANA ||
                b == Character.UnicodeBlock.KATAKANA ||
                b == Character.UnicodeBlock.HANGUL_SYLLABLES ||
                b == Character.UnicodeBlock.HANGUL_JAMO ||
                b == Character.UnicodeBlock.HANGUL_COMPATIBILITY_JAMO
        }

        /** At most this many repairs are listed; past it the list is noise and none is shown. */
        const val MAX_REPAIRS = 3

        /**
         * Changes that WOULD make [words] satisfy the BIP39 checksum. Never a diagnosis: each entry is
         * a true statement about the phrase, and the owner with the paper decides which applies.
         *
         * Two kinds, both measured over 250 trials per case:
         *  - An adjacent swap. When exactly one adjacent swap validates, it is the right one 100% of the
         *    time for a phrase that really was transposed (137/250 at 12 words, 241/250 at 24). On a
         *    phrase whose fault was a wrong word instead, an adjacent swap still validates 36% of the
         *    time at 12 words and 8% at 24 — those are real alternative repairs, not errors, which is
         *    why the wording must stay "would also make it valid".
         *  - One word replaced by a similar list word. Right 100% of the time when the fault is one
         *    mistyped lookalike, and meaningless when it is not; same wording rule.
         *
         * Non-adjacent swaps are deliberately not tried: at 12 words the 66 pairs against 4 check bits
         * give about four spurious hits each time, which is noise rather than help.
         */
        fun repairs(words: List<String>): List<Repair> {
            val out = mutableListOf<Repair>()
            for (i in 0 until words.size - 1) {
                if (words[i] == words[i + 1]) continue
                val swapped = words.toMutableList().also { it[i] = words[i + 1]; it[i + 1] = words[i] }
                if (Bip39.isValidMnemonic(swapped.joinToString(" "))) out.add(Repair.SwapAdjacent(i + 1))
                if (out.size > MAX_REPAIRS) return emptyList()
            }
            for (i in words.indices) {
                val typed = words[i]
                val fits = Bip39Wordlist.words.any { candidate ->
                    candidate != typed && looksLike(typed, candidate) &&
                        Bip39.isValidMnemonic(words.toMutableList().also { it[i] = candidate }.joinToString(" "))
                }
                if (fits) out.add(Repair.OneWord(i + 1))
                if (out.size > MAX_REPAIRS) return emptyList()
            }
            return out
        }

        /** Whether [candidate] is plausibly what [typed] was meant to be: a shared stem, or one letter out. */
        fun looksLike(typed: String, candidate: String): Boolean {
            if (typed == candidate) return false
            if (typed.length >= 4 && candidate.length >= 4 &&
                (typed.take(4) == candidate.take(4) || typed.takeLast(3) == candidate.takeLast(3))
            ) {
                return true
            }
            return editDistanceAtMostOne(typed, candidate)
        }

        /** True when [a] and [b] differ by at most one insertion, deletion or substitution. */
        private fun editDistanceAtMostOne(a: String, b: String): Boolean {
            if (kotlin.math.abs(a.length - b.length) > 1) return false
            if (a.length == b.length) return a.indices.count { a[it] != b[it] } <= 1
            val (short, long) = if (a.length < b.length) a to b else b to a
            var i = 0
            var j = 0
            var slack = 1
            while (i < short.length && j < long.length) {
                if (short[i] == long[j]) { i++; j++ } else {
                    if (slack == 0) return false
                    slack--
                    j++
                }
            }
            return true
        }

        /**
         * The name to show for each of [Bip39List]'s non-English lists. The enum carries the file id the
         * import needs; a user needs a language.
         */
        private val LANGUAGE_NAMES: Map<Bip39List, String> = mapOf(
            Bip39List.CHINESE_SIMPLIFIED to "Chinese (simplified)",
            Bip39List.CHINESE_TRADITIONAL to "Chinese (traditional)",
            Bip39List.CZECH to "Czech",
            Bip39List.FRENCH to "French",
            Bip39List.ITALIAN to "Italian",
            Bip39List.JAPANESE to "Japanese",
            Bip39List.KOREAN to "Korean",
            Bip39List.PORTUGUESE to "Portuguese",
            Bip39List.SPANISH to "Spanish",
        )

        /**
         * Which non-English BIP39 list holds every one of [words], or null when none does. Reads the lists
         * the SimplyCash import already carries ([Bip39List], sha256-pinned) rather than loading a second
         * copy. Words are matched folded, so the unaccented typing of an accented list still matches: the
         * French and Spanish lists carry accents that plenty of wallets print without.
         */
        fun languageOf(words: List<String>): String? {
            if (words.isEmpty()) return null
            for ((list, display) in LANGUAGE_NAMES) {
                val byFold = list.words.associateBy { fold(it) }
                if (words.all { byFold.containsKey(fold(it)) }) return display
            }
            return null
        }

        /** NFKD, lowercased, combining marks dropped: "préférer" and "preferer" fold alike. */
        fun fold(word: String): String {
            val n = Normalizer.normalize(word.trim(), Normalizer.Form.NFKD).lowercase()
            return buildString { for (c in n) if (Character.getType(c).toByte() != Character.NON_SPACING_MARK) append(c) }
        }

        /**
         * The English words [prefix] could expand to.
         *
         * BIP39 uniqueness is the first four letters OR the whole word when it is shorter, so an exact
         * list word is its own single expansion even though other words begin with it: "ski" begins 4
         * list words and "win" begins 7. Without this an abbreviated backup holding any short word was
         * not recognised — measured at 474 of 2000 random 12-word backups and 870 of 2000 at 24 words.
         */
        fun prefixMatches(prefix: String): List<String> =
            if (Bip39Wordlist.isWord(prefix)) listOf(prefix)
            else Bip39Wordlist.words.filter { it.startsWith(prefix) }

        private fun isHex(s: String): Boolean = s.isNotEmpty() && s.all {
            it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F'
        }
    }
}
