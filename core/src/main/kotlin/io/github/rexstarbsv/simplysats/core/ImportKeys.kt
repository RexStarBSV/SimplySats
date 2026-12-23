// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.text.Normalizer
import java.util.Locale
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Reading a SimplyCash wallet for the sweep: its recovery string, and the key derivation under both the standard
 * BIP 32 rule and the old non-compliant one (the hardened step's HMAC message is built from the parent private
 * key WITHOUT its leading zero bytes; the standard rule pads it to 32 bytes). The non-compliant rule exists only
 * here, for the import; the wallet's own keys ([Keygen]) are always standard.
 */
object ImportKeys {
    const val DEFAULT_PATH = "m/44'/145'/0'"

    /** The paths scanned together when none is typed: SimplyCash and many other BSV wallets, the Bitcoin path, and the one some BSV wallets chose. */
    val COMMON_PATHS = listOf(DEFAULT_PATH, "m/44'/0'/0'", "m/44'/236'/0'")
    const val MAX_WORDS = 768
    private const val MAX_STEPS = 32
    private const val TWO_31 = 0x80000000L
    private const val TWO_32 = 0x100000000L

    /** Why an input was refused; the screens choose their sentence by it. */
    enum class Why { EMPTY, UNKNOWN_WORD, ACCENTS, WORD_COUNT, CHECKSUM, BAD_PATH, PATH_RANGE, BAD_XPRV, XPUB, TWICE, ELECTRUM_SEGWIT, ELECTRUM_TWO_FACTOR }

    class Refused(message: String, val why: Why = Why.BAD_PATH) : IllegalArgumentException(message)

    /**
     * One way the words read: the text, the lists it is checksum-valid under, and whether a short word was completed.
     * The seed depends on the text only, so two lists that read the same text are one reading.
     */
    class Reading(val lists: List<Bip39List>, val words: String, val completed: Boolean) {
        override fun toString(): String = "Reading(hidden)"
    }

    /** Which wallet a reading belongs to. A phrase that reads more than one way is scanned every way and the user picks. */
    enum class Group { BIP39, ELECTRUM, ELECTRUM_OLD }

    /**
     * The Electrum readings of a phrase: [standard] is the normalised phrase when it carries the standard seed version of
     * Electrum 2 and later or ElectrumSV; [oldHex] is the hex seed when it is an Electrum 1.x phrase (words or hex).
     */
    class ElectrumRead(val standard: String?, val oldHex: String?, val text: String) {
        override fun toString(): String = "ElectrumRead(hidden)"
    }

    /** A parsed input: words with path and passphrase, or an account private key (no path to apply). */
    sealed class Recovery {
        class Words(
            val words: String,
            val path: String,
            val passphrase: String,
            /** The words had a four-letter prefix completed, so the screen shows what they were read as. */
            val completed: Boolean = false,
            /** The list the words read under first (English first, then the order of [Bip39List]). */
            val list: Bip39List = Bip39List.ENGLISH,
            /** Other texts the same input reads as under other lists (short words completed differently); each is scanned and labelled. */
            val alsoReadAs: List<Reading> = emptyList(),
            /** Every list the first reading passes the checksum under ([list] is the first of them). */
            val lists: List<Bip39List> = listOf(list),
            /** The same words also read as an Electrum phrase: both are scanned and the user picks. */
            val electrum: ElectrumRead? = null,
            /** A path was typed (or given in a recovery string): only it is scanned. Otherwise the common paths are all scanned. */
            val pathTyped: Boolean = false,
        ) : Recovery() {
            /** The passphrase without spaces at either end, when it has any: scanned as well, never instead. */
            val trimmedPassphrase: String?
                get() = passphrase.trim().takeIf { it != passphrase }

            override fun toString(): String = "Recovery.Words(hidden)"
        }

        /** Words that are not a BIP 39 phrase but are an Electrum or ElectrumSV phrase. Electrum has one fixed path; [passphrase] is its seed extension. */
        class Electrum(val read: ElectrumRead, val passphrase: String) : Recovery() {
            override fun toString(): String = "Recovery.Electrum(hidden)"
        }

        class AccountKey(val node: Bip32) : Recovery() {
            override fun toString(): String = "Recovery.AccountKey(hidden)"
        }
    }

    private val PATH_RE = Regex("^m(/\\d+'?)*$")
    private val XPRV_RE = Regex("^xprv[0-9A-Za-z_]+$")
    private val XPUB_RE = Regex("^xpub[0-9A-Za-z_]+$")

    /** A recovery string `words[:path[:passphrase]]`, bare words, or a bare account xprv. */
    fun parseRecoveryString(input: String): Recovery = parse(input)

    /**
     * The one box and its optional [pathField] and [passphraseField]. A recovery string carries its own path and
     * passphrase, so the fields must be empty then. The text is split on its first two colons before any
     * normalisation, and the passphrase is never trimmed; one trailing line break is removed from the end.
     */
    fun parse(box: String, pathField: String = "", passphraseField: String = ""): Recovery {
        val s = dropLineBreak(box)
        if (s.isBlank()) throw Refused("empty input", Why.EMPTY)
        val fieldsUsed = pathField.isNotBlank() || passphraseField.isNotEmpty()
        val bare = s.trim()
        if (XPUB_RE.matches(bare)) throw Refused("no private key in an xpub", Why.XPUB)
        if (XPRV_RE.matches(bare)) {
            if (fieldsUsed) throw Refused("a key needs no path or passphrase", Why.TWICE)
            return Recovery.AccountKey(try { ExtendedFormat.parseXprv(bare) } catch (e: Exception) { throw Refused("not a valid xprv", Why.BAD_XPRV) })
        }
        val wordsText: String
        val rawPath: String
        val passphrase: String
        if (s.contains(':')) {
            if (fieldsUsed) throw Refused("path or passphrase given twice", Why.TWICE)
            val parts = s.split(":", limit = 3)
            wordsText = parts[0]
            rawPath = parts.getOrNull(1) ?: ""
            passphrase = parts.getOrNull(2) ?: ""
        } else {
            wordsText = s
            rawPath = pathField
            passphrase = dropLineBreak(passphraseField)
        }
        val electrum = electrumRead(wordsText)
        val readings = try {
            readWords(wordsText)
        } catch (e: Refused) {
            if (e.why in NOT_BIP39) {
                if (electrum != null) return Recovery.Electrum(electrum, passphrase)
                electrumRefusal(wordsText)?.let { throw it }
            }
            throw e
        }
        val first = readings.first()
        val path = rawPath.trim().replace('’', '\'').replace('‘', '\'').ifEmpty { DEFAULT_PATH }
        pathSteps(path)
        return Recovery.Words(first.words, path, passphrase, first.completed, first.lists.first(), readings.drop(1), first.lists, electrum, rawPath.isNotBlank())
    }

    /** The refusals that mean "these are not BIP 39 words", where an Electrum phrase is still possible. */
    private val NOT_BIP39 = setOf(Why.UNKNOWN_WORD, Why.ACCENTS, Why.WORD_COUNT, Why.CHECKSUM)

    /** Words of one list the app knows, the test Electrum's own phrases pass: a typo never reads as an Electrum phrase by luck. */
    private fun knownWords(text: String): Boolean {
        // split first: Electrum's own normalisation joins East Asian words into one
        val words = Bip39.normalizeWords(text)
        if (words.isEmpty()) return false
        return words.all { Bip39Wordlist.isWord(it) } || SeedOrigin.languageOf(words) != null
    }

    /** What [text] is as an Electrum phrase, or null when it is neither kind we read. A segwit or two-factor phrase is not read. */
    internal fun electrumRead(text: String): ElectrumRead? {
        val standard = if (knownWords(text) && ElectrumWords.kindOf(text) == ElectrumWords.Kind.STANDARD) SeedOrigin.electrumNormalize(text) else null
        val old = ElectrumWords.oldSeedHex(text)
        return if (standard == null && old == null) null else ElectrumRead(standard, old, SeedOrigin.electrumNormalize(text))
    }

    /** The refusal for an Electrum phrase of a kind that is not a plain P2PKH wallet, or null when it is not one. */
    private fun electrumRefusal(text: String): Refused? {
        if (!knownWords(text)) return null
        return when (ElectrumWords.kindOf(text)) {
            ElectrumWords.Kind.SEGWIT -> Refused("an Electrum segwit phrase", Why.ELECTRUM_SEGWIT)
            ElectrumWords.Kind.TWO_FACTOR -> Refused("an Electrum two-factor phrase", Why.ELECTRUM_TWO_FACTOR)
            else -> null
        }
    }

    private fun dropLineBreak(s: String) = when {
        s.endsWith("\r\n") -> s.dropLast(2)
        s.endsWith("\n") -> s.dropLast(1)
        else -> s
    }

    private fun stripMarks(t: String) = Normalizer.normalize(t, Normalizer.Form.NFKD).replace(Regex("\\p{M}+"), "")

    /** French and Spanish words without their accents: a typed word that matches one of these is told to carry its accents. */
    private val unaccented: List<Pair<Bip39List, Set<String>>> by lazy {
        listOf(Bip39List.FRENCH, Bip39List.SPANISH).map { l -> l to l.words.map { stripMarks(it) }.toSet() }
    }

    /**
     * The readings of the words: every distinct text they have under a list that holds all of them (a word may be on
     * several lists, and four-letter prefixes are completed only on lists whose words are unique by them) and that
     * passes the BIP 39 checksum. Lists are tried in the order of [Bip39List]; a text that two lists read alike is one
     * reading (the seed depends on the text only). A text a list reads that fails its checksum is dropped; none left
     * is a checksum failure.
     */
    private fun readWords(text: String): List<Reading> {
        val tokens = Bip39.normalizeWords(text.lowercase(Locale.ROOT))
        class Fit(val list: Bip39List, val words: List<String>, val completed: Boolean)
        val fits = ArrayList<Fit>()
        for (list in Bip39List.entries) {
            var completed = false
            val read = ArrayList<String>(tokens.size)
            var ok = true
            for (t in tokens) {
                val w = when {
                    list.isWord(t) -> t
                    else -> list.complete(t)?.also { completed = true }
                }
                if (w == null) { ok = false; break }
                read += w
            }
            if (ok) fits += Fit(list, read, completed)
        }
        if (fits.isEmpty()) {
            val bare = tokens.any { t -> unaccented.any { (list, set) -> t !in list.words && stripMarks(t) in set } }
            throw Refused("unknown word", if (bare) Why.ACCENTS else Why.UNKNOWN_WORD)
        }
        if (tokens.size < 12 || tokens.size % 3 != 0 || tokens.size > MAX_WORDS) throw Refused("word count ${tokens.size}", Why.WORD_COUNT)
        val valid = fits.filter { it.list.checksumOk(it.words) }
        if (valid.isEmpty()) throw Refused("BIP 39 checksum fails", Why.CHECKSUM)
        return valid.groupBy { it.words.joinToString(" ") }.map { (joined, group) ->
            Reading(group.map { it.list }, joined, group.any { it.completed })
        }
    }

    /**
     * The steps of a path like m/44'/145'/0' as BIP 32 indexes. A hardened mark, or an index of 2^31 or more, sets the
     * high bit (so `m/2147483648` is `m/0'`, as upstream's library took it); 2^32 or more is refused.
     */
    fun pathSteps(path: String): List<Long> {
        if (!PATH_RE.matches(path)) throw Refused("bad path", Why.BAD_PATH)
        if (path == "m") return emptyList()
        val steps = path.substring(2).split("/")
        if (steps.size > MAX_STEPS) throw Refused("bad path", Why.BAD_PATH)
        return steps.map { step ->
            val digits = step.removeSuffix("'").trimStart('0')
            if (digits.length > 10) throw Refused("path index out of range", Why.PATH_RANGE)
            val n = digits.ifEmpty { "0" }.toLong()
            if (n >= TWO_32) throw Refused("path index out of range", Why.PATH_RANGE)
            if (n >= TWO_31 || step.endsWith("'")) n or TWO_31 else n
        }
    }

    /** The account node a recovery names, under the standard or the non-compliant derivation. */
    fun account(recovery: Recovery, compliant: Boolean): Bip32 = when (recovery) {
        is Recovery.AccountKey -> recovery.node
        is Recovery.Words -> accountOf(recovery.words, recovery.passphrase, pathSteps(recovery.path), compliant)
        is Recovery.Electrum -> ElectrumWords.standardRoot(requireNotNull(recovery.read.standard) { "not a standard Electrum phrase" }, recovery.passphrase)
    }

    fun accountOf(words: String, passphrase: String, steps: List<Long>, compliant: Boolean): Bip32 {
        val seed = Bip39.seed(words, passphrase)
        try {
            return derive(Bip32.fromSeed(seed), steps, compliant)
        } finally {
            seed.fill(0)
        }
    }

    fun derive(root: Bip32, steps: List<Long>, compliant: Boolean): Bip32 {
        var node = root
        for (i in steps) node = child(node, i, compliant)
        return node
    }

    /** One child step; only a hardened step differs between the two rules. The byte arrays made here are wiped. */
    fun child(parent: Bip32, index: Long, compliant: Boolean): Bip32 {
        if (compliant || index < Bip32.HARDENED) return parent.child(index)
        val k = requireNotNull(parent.privKey) { "a hardened step needs a private node" }
        val raw = k.toByteArray()
        val first = raw.indexOfFirst { it != 0.toByte() }.let { if (it < 0) raw.size else it }
        val minimal = raw.copyOfRange(first, raw.size)
        val data = byteArrayOf(0) + minimal + ser32(index)
        val i: ByteArray
        try {
            val mac = Mac.getInstance("HmacSHA512")
            mac.init(SecretKeySpec(parent.chainCode, "HmacSHA512"))
            i = mac.doFinal(data)
        } finally {
            raw.fill(0); minimal.fill(0); data.fill(0)
        }
        try {
            val il = java.math.BigInteger(1, i.copyOfRange(0, 32))
            require(il < Secp256k1.N) { "invalid child (IL >= N)" }
            val childKey = il.add(k).mod(Secp256k1.N)
            require(childKey.signum() > 0) { "invalid child key (zero)" }
            return Bip32(childKey, Secp256k1.pubKey(childKey), i.copyOfRange(32, 64), parent.depth + 1,
                parent.fingerprint(), index)
        } finally {
            i.fill(0)
        }
    }

    private fun ser32(v: Long) = ByteArray(4) { ((v ushr (24 - 8 * it)) and 0xff).toByte() }

    /** Address at [chain] (0 or 1) and [index] below an account node, as the import scans them. */
    fun address(account: Bip32, chain: Long, index: Long): String =
        Address.p2pkh(account.child(chain).child(index).pubKey, 0x00)

    // ── what the sweep scans ─────────────────────────────────────────────────────────────────────

    enum class PathKind { DEFAULT, CUSTOM, COMMON, HANDLE, KEY, ELECTRUM, ELECTRUM_OLD }

    /** One set of keys to scan: [node] is an account node (chains 0 and 1), or the single handle key for [PathKind.HANDLE]. */
    class Branch(val trimmedPassphrase: Boolean, val path: PathKind, val standard: Boolean, account: Bip32?, val list: Bip39List? = null,
                 /** The path the account was derived at, for words read under BIP 39; null for the others. */
                 val pathText: String? = null,
                 /** The keys of an old Electrum 1.x wallet ([PathKind.ELECTRUM_OLD]); such a branch has no [node]. */
                 val oldWallet: ElectrumWords.OldWallet? = null) {
        private val held = account
        val node: Bip32 get() = checkNotNull(held) { "this key set has no account node" }

        /** Which wallet reading the keys belong to. */
        val group: Group get() = when (path) {
            PathKind.ELECTRUM -> Group.ELECTRUM
            PathKind.ELECTRUM_OLD -> Group.ELECTRUM_OLD
            else -> Group.BIP39
        }

        /** [list] is set only when the input reads more than one way, on every reading, so a single reading's labels are as they always were. */
        val label: String get() = listOfNotNull(path, pathText?.takeIf { path == PathKind.COMMON }, if (trimmedPassphrase) "trimmed" else "exact", if (standard) "standard" else "old", list?.id).joinToString("/")
        override fun toString(): String = "Branch($label)"
    }

    /**
     * Every key set a recovery names, both derivations always (the old one is left out only where it gives the same
     * key), the three common accounts (`m/44'/145'/0'` with its handle key, `m/44'/0'/0'`, `m/44'/236'/0'`) or only the path typed,
     * and the trimmed passphrase as well when the passphrase has spaces at an end. A bare account key is one account plus its handle key.
     */
    fun branches(recovery: Recovery): List<Branch> {
        if (recovery is Recovery.AccountKey) {
            return listOf(Branch(false, PathKind.KEY, true, recovery.node), Branch(false, PathKind.HANDLE, true, recovery.node.child(2).child(0)))
        }
        if (recovery is Recovery.Electrum) return electrumBranches(recovery.read, recovery.passphrase)
        recovery as Recovery.Words
        // A typed path is the only one scanned; with none typed, every common path is.
        val scanned: List<String> = if (recovery.pathTyped) listOf(recovery.path) else COMMON_PATHS
        val scannedSteps = scanned.map { it to pathSteps(it) }
        val out = ArrayList<Branch>()
        val variants = listOfNotNull(false to recovery.passphrase, recovery.trimmedPassphrase?.let { true to it })
        val several = recovery.alsoReadAs.isNotEmpty()
        val readings = listOf(recovery.words to (if (several) recovery.list else null)) + recovery.alsoReadAs.map { it.words to (it.lists.first() as Bip39List?) }
        for ((wordsText, readList) in readings) for ((trimmed, passphrase) in variants) {
            val seed = Bip39.seed(wordsText, passphrase)
            try {
                val root = Bip32.fromSeed(seed)
                for (standard in listOf(true, false)) {
                    fun add(kind: PathKind, node: Bip32, text: String) {
                        val same = !standard && out.any { it.trimmedPassphrase == trimmed && it.path == kind && it.standard && it.list == readList && it.node.xpub() == node.xpub() }
                        if (!same) out += Branch(trimmed, kind, standard, node, readList, text)
                    }
                    val seenXpubs = HashSet<String>()
                    for ((text, steps) in scannedSteps) {
                        val node = derive(root, steps, standard)
                        if (!seenXpubs.add(node.xpub())) continue
                        val kind = when {
                            text == DEFAULT_PATH -> PathKind.DEFAULT
                            recovery.pathTyped -> PathKind.CUSTOM
                            else -> PathKind.COMMON
                        }
                        add(kind, node, text)
                        // upstream derived the handle identity from the wallet's own account, and only SimplyCash has one
                        if (kind != PathKind.COMMON) add(PathKind.HANDLE, node.child(2).child(0), text)
                    }
                }
            } finally {
                seed.fill(0)
            }
        }
        recovery.electrum?.let { out += electrumBranches(it, recovery.passphrase) }
        return out
    }

    /**
     * The key sets of an Electrum reading. A standard phrase is one account node, the BIP 32 master key, whose chains 0 and
     * 1 are the receive and change addresses. An old phrase has no BIP 32 node: its keys are made one by one from [ElectrumWords.OldWallet].
     */
    private fun electrumBranches(read: ElectrumRead, passphrase: String): List<Branch> {
        val out = ArrayList<Branch>()
        read.standard?.let { out += Branch(false, PathKind.ELECTRUM, true, ElectrumWords.standardRoot(it, passphrase)) }
        read.oldHex?.let { out += Branch(false, PathKind.ELECTRUM_OLD, true, null, oldWallet = ElectrumWords.OldWallet.fromHexSeed(it)) }
        return out
    }
}
