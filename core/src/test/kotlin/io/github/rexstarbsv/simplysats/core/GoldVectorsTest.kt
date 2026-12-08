// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.io.File
import java.math.BigInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The frozen gold vectors (the JSON files in gold, G1 to G5), checked with SimplySats' own code. A failing vector means the
 * code is wrong, never the vector. A new JSON file in gold/ fails [every_gold_file_is_read] until it is wired in.
 */
private typealias Obj = Map<String, Any?>

class GoldVectorsTest {

    private fun goldDir(): File {
        var d: File? = File(System.getProperty("user.dir")).absoluteFile
        while (d != null) {
            val g = File(d, "gold")
            if (g.isDirectory && File(g, "GOLD.md").isFile) return g
            d = d.parentFile
        }
        fail("gold directory not found")
    }

    private fun load(name: String): Obj = JsonReader.parseObject(File(goldDir(), name).readText(Charsets.UTF_8))

    @Suppress("UNCHECKED_CAST")
    private fun Any?.obj(): Obj = this as Obj
    @Suppress("UNCHECKED_CAST")
    private fun Any?.list(): List<Obj> = this as List<Obj>
    private fun Obj.str(k: String): String = this[k] as String
    @Suppress("UNCHECKED_CAST")
    private fun Obj.strs(k: String): List<String> = this[k] as List<String>

    private val counts = sortedMapOf<String, Int>()
    private fun count(set: String, n: Int) { counts[set] = n; println("GOLD $set: $n vectors checked") }

    private fun hex64(k: BigInteger): String = Hex.encode(ByteArray(32).also {
        val b = k.toByteArray()
        System.arraycopy(b, maxOf(0, b.size - 32), it, 32 - minOf(32, b.size), minOf(32, b.size))
    })

    private fun path(p: String): List<Long> = ImportKeys.pathSteps(p)

    @Test
    fun every_gold_file_is_read() {
        val known = setOf(
            "g1-bip39-trezor-english.json", "g1-bip39-jp-nfkd.json", "g1-simplysats-wallets.json",
            "g2-bip32-official.json", "g3-noncompliant-library.json", "g3-simplycash-import.json",
            "g3-recovery-string-parsing.json", "g4-wif.json", "g4-bip38-official.json", "g4-bip38-extra.json",
            "g5-watch-only-qr.json", "g6-seals.json", "g6-dice.json", "g6-dice-only.json", "g6-storage.json",
            "g7-print.json", "g8-scripthash.json", "g11-sheet-page.json",
        )
        val found = goldDir().listFiles { f -> f.name.endsWith(".json") }!!.map { it.name }.toSet()
        assertEquals(known, found)
    }

    // ── G1 ──────────────────────────────────────────────────────────────────────────────────────

    @Test
    fun g1a_bip39_official_english() {
        val vs = load("g1-bip39-trezor-english.json")["vectors"].list()
        for (v in vs) {
            val m = v.str("mnemonic")
            val entropy = Hex.decode(v.str("entropy"))
            assertEquals(m, Bip39.entropyToMnemonic(entropy), "words from entropy")
            assertTrue(Bip39.isValidMnemonic(m), m)
            assertEquals(v.str("entropy"), Hex.encode(Bip39.mnemonicToEntropy(m)))
            val seed = Bip39.seed(m, v.str("passphrase"))
            assertEquals(v.str("seed"), Hex.encode(seed), m)
            assertEquals(v.str("master_xprv"), Bip32.fromSeed(seed).xprv(), m)
        }
        count("G1a", vs.size)
    }

    @Test
    fun g1b_bip39_japanese_nfkd() {
        val vs = load("g1-bip39-jp-nfkd.json")["vectors"].list()
        for (v in vs) {
            val seed = Bip39.seed(v.str("mnemonic"), v.str("passphrase"))
            assertEquals(v.str("seed"), Hex.encode(seed), v.str("mnemonic"))
            assertEquals(v.str("master_xprv"), Bip32.fromSeed(seed).xprv())
        }
        count("G1b", vs.size)
    }

    @Test
    fun g1c_simplysats_wallets_at_the_fixed_path() {
        val ws = load("g1-simplysats-wallets.json")["wallets"].list()
        for (w in ws) {
            val id = w.str("id")
            val words = w.str("words")
            val pass = w.str("passphrase")
            assertEquals(Keygen.PATH, w.str("account_path"), id)
            assertTrue(Bip39.isValidMnemonic(words), id)
            assertEquals(w.str("entropy"), Hex.encode(Bip39.mnemonicToEntropy(words)), id)
            val seed = Bip39.seed(words, pass)
            assertEquals(w.str("seed"), Hex.encode(seed), id)
            assertEquals(w.str("master_fingerprint"), Hex.encode(Bip32.fromSeed(seed).fingerprint()), id)
            val account = Keygen.account(words, pass)
            assertEquals(w.str("account_xpub"), account.xpub(), id)
            assertEquals(w.str("account_xprv"), account.xprv(), id)
            assertEquals(w.str("account_pubkey_hex"), Hex.encode(account.pubKey), id)
            val watch = ExtendedFormat.parseXpub(w.str("account_xpub"))
            for ((chain, key) in listOf(0L to "receive_m_44h_0h_0h_0_i", 1L to "change_m_44h_0h_0h_1_i")) {
                w.strs(key).forEachIndexed { i, want ->
                    assertEquals(want, Keygen.address(account, chain, i.toLong()), "$id $key $i")
                    assertEquals(want, Keygen.address(watch, chain, i.toLong()), "$id $key $i from the xpub")
                }
            }
        }
        count("G1c", ws.size)
    }

    @Test
    fun g1c_messy_typed_words_give_the_same_wallet() {
        val ws = load("g1-simplysats-wallets.json")["wallets"].list()
        for (w in ws) {
            val words = w.str("words")
            val pass = w.str("passphrase")
            val messy = listOf(
                words.uppercase(),
                "  " + words.replace(" ", "  ") + "  \n",
                words.split(" ").joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } },
                "\t" + words.replace(" ", "\u00a0 ") + " ",
            )
            for (m in messy) {
                assertEquals(w.str("account_xpub"), Keygen.account(m, pass).xpub(), "${w.str("id")}: '$m'")
            }
        }
        count("G1c messy", ws.size)
    }

    @Test
    fun the_wordlist_file_is_the_standard_one() {
        val bytes = Bip39Wordlist::class.java.getResourceAsStream("/bip39-english.txt")!!.readBytes()
        val sum = java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
        assertEquals("2f5eed53a4727b4bf8880d8f3f199efc90e58503646d9ff8eff3a2ed3b24dbda", Hex.encode(sum))
    }

    // ── G2 ──────────────────────────────────────────────────────────────────────────────────────

    @Test
    fun g2_bip32_official() {
        val g = load("g2-bip32-official.json")
        var chains = 0
        for (v in g["vectors"].list()) {
            val master = Bip32.fromSeed(Hex.decode(v.str("seed_hex")))
            for (c in v["chains"].list()) {
                val node = master.derivePath(path(c.str("path")))
                assertEquals(c.str("xpub"), node.xpub(), "v${v["vector"]} ${c["path"]}")
                assertEquals(c.str("xprv"), node.xprv(), "v${v["vector"]} ${c["path"]}")
                assertEquals(c.str("xprv"), ExtendedFormat.parseXprv(c.str("xprv")).xprv())
                assertEquals(c.str("xpub"), ExtendedFormat.parseXpub(c.str("xpub")).xpub())
                val pub = ExtendedFormat.parseXpub(c.str("xpub"))
                for (i in 0L..1L) {
                    assertEquals(Hex.encode(node.child(i).pubKey), Hex.encode(pub.child(i).pubKey), "v${v["vector"]} ${c["path"]} child $i")
                }
                chains++
            }
        }
        val bad = g["vector5_invalid_keys"].list()
        for (k in bad) {
            val key = k.str("key")
            assertEquals("reject", k.str("expected"))
            val e = assertFailsWith<ExtendedFormat.Refused>("${k["reason"]}: $key") {
                if (key.startsWith("xpub")) ExtendedFormat.parseXpub(key) else ExtendedFormat.parseXprv(key)
            }
            val reason = k.str("reason")
            val want = when {
                reason == "invalid checksum" -> "Base58Check"
                reason.startsWith("unknown extended key version") -> "version bytes"
                reason.startsWith("private key") -> "out of range"
                reason.startsWith("invalid pubkey 02") -> "not on the curve"
                reason.startsWith("zero depth") -> "depth 0"
                reason.startsWith("invalid pubkey prefix") -> "02 or 03"
                reason.startsWith("invalid prvkey prefix") -> "00"
                reason.contains("mismatch") -> ""
                else -> fail("no expected message for: $reason")
            }
            // a key of the wrong kind is refused by whichever of three checks meets it first
            val ok = if (want.isEmpty()) listOf("version bytes", "02 or 03", "00").any { e.message!!.contains(it) } else e.message!!.contains(want)
            assertTrue(ok, "$reason was refused for: ${e.message}")
        }
        assertEquals(16, bad.size)
        count("G2 chains", chains)
        count("G2 vector 5 refused", bad.size)
    }

    // ── G3 ──────────────────────────────────────────────────────────────────────────────────────

    @Test
    fun g3a_the_noncompliant_derivation_itself() {
        val g = load("g3-noncompliant-library.json")
        val lib = g["library_vector"].obj()
        val k = BigInteger(lib.str("root_private_key"), 16)
        val root = Bip32(k, Secp256k1.pubKey(k), Hex.decode(lib.str("root_chain_code")), 0, ByteArray(4), 0L)
        assertEquals(lib.str("root_as_mainnet_xprv"), root.xprv())
        val steps = path(lib.str("path"))
        assertEquals(lib.str("standard_child_private_key"), hex64(ImportKeys.derive(root, steps, true).privKey!!))
        assertEquals(lib.str("noncompliant_child_private_key"), hex64(ImportKeys.derive(root, steps, false).privKey!!))

        val x = g["bip32_vector3_cross_reference"].obj()
        val master = Bip32.fromSeed(Hex.decode(x.str("seed_hex")))
        assertEquals(x.str("master_private_key"), hex64(master.privKey!!))
        val s3 = path(x.str("path"))
        assertEquals(x.str("standard_xprv"), ImportKeys.derive(master, s3, true).xprv())
        assertEquals(x.str("noncompliant_xprv"), ImportKeys.derive(master, s3, false).xprv())
        assertEquals(x.str("standard_xprv"), master.derivePath(s3).xprv(), "Bip32.child is the standard rule")
        count("G3a", 2)
    }

    @Test
    fun g3b_simplycash_import_under_both_derivations() {
        val imports = load("g3-simplycash-import.json")["imports"].list()
        var differ = 0
        for (m in imports) {
            val id = m.str("id")
            val rec = ImportKeys.parseRecoveryString(m.str("recovery_string")) as ImportKeys.Recovery.Words
            assertEquals(m.str("words"), rec.words, id)
            assertEquals(m.str("path"), rec.path, id)
            assertEquals(m.str("passphrase"), rec.passphrase, id)
            assertEquals(m.str("seed"), Hex.encode(Bip39.seed(rec.words, rec.passphrase)), id)
            for ((compliant, key) in listOf(true to "standard", false to "noncompliant")) {
                val want = m[key].obj()
                val account = ImportKeys.account(rec, compliant)
                assertEquals(want.str("account_xpub"), account.xpub(), "$id $key")
                want.strs("chain0_receive").forEachIndexed { i, a ->
                    assertEquals(a, ImportKeys.address(account, 0, i.toLong()), "$id $key receive $i")
                }
                want.strs("chain1_change").forEachIndexed { i, a ->
                    assertEquals(a, ImportKeys.address(account, 1, i.toLong()), "$id $key change $i")
                }
            }
            val differs = m["standard"].obj().str("account_xpub") != m["noncompliant"].obj().str("account_xpub")
            assertEquals(m["derivations_differ"], differs, id)
            if (differs) differ++
        }
        assertEquals(7, differ)
        count("G3b", imports.size)
    }

    @Test
    fun g3c_recovery_string_parsing() {
        val cases = load("g3-recovery-string-parsing.json")["cases"].list()
        var accepted = 0
        var refused = 0
        for (c in cases) {
            val id = c.str("id")
            val input = c.str("input")
            when (c.str("outcome")) {
                "accept" -> {
                    val e = c["expected"].obj()
                    val rec = ImportKeys.parseRecoveryString(input) as ImportKeys.Recovery.Words
                    assertEquals(e.str("words"), rec.words, id)
                    assertEquals(e.str("path"), rec.path, id)
                    assertEquals(e.str("passphrase"), rec.passphrase, id)
                    assertEquals(e.str("standard_account_xpub"), ImportKeys.account(rec, true).xpub(), id)
                    assertEquals(e.str("noncompliant_account_xpub"), ImportKeys.account(rec, false).xpub(), id)
                    accepted++
                }
                "accept_xprv" -> {
                    val e = c["expected"].obj()
                    val rec = ImportKeys.parseRecoveryString(input) as ImportKeys.Recovery.AccountKey
                    assertEquals(e.str("account_xprv"), rec.node.xprv(), id)
                    assertEquals(e.str("account_xpub"), rec.node.xpub(), id)
                    assertEquals(e.str("chain0_receive_0"), ImportKeys.address(rec.node, 0, 0), id)
                    assertEquals(e["derivations_differ"], false)
                    assertEquals(rec.node.xprv(), ImportKeys.account(rec, false).xprv(), id)
                    accepted++
                }
                "refuse" -> {
                    assertFailsWith<ImportKeys.Refused>("$id ${c["reason"]}") { ImportKeys.parseRecoveryString(input) }
                    refused++
                }
                else -> fail("$id: unknown outcome")
            }
        }
        assertEquals(15, accepted)
        assertEquals(10, refused)
        count("G3c accepted", accepted)
        count("G3c refused", refused)
    }

    // ── G4 ──────────────────────────────────────────────────────────────────────────────────────

    @Test
    fun g4a_wif() {
        val g = load("g4-wif.json")
        val valid = g["valid"].list()
        for (v in valid) {
            val wif = v.str("wif")
            val key = Wif.decode(wif)
            assertEquals(v.str("private_key"), hex64(key.privateKey), wif)
            assertEquals(v["compressed"], key.compressed, wif)
            assertEquals(v.str("address_compressed"), key.compressedAddress, wif)
            assertEquals(v.str("address_uncompressed"), key.uncompressedAddress, wif)
            assertEquals(v.strs("sweep_looks_up"), key.sweepAddresses, wif)
            assertEquals(wif, Wif.encode(key.privateKey, key.compressed))
        }
        val refused = g["refused"].list()
        for (r in refused) {
            assertEquals("refuse", r.str("expected"))
            assertFailsWith<Wif.Refused>("${r["case"]}: ${r["reason"]}") { Wif.decode(r.str("input")) }
        }
        count("G4a valid", valid.size)
        count("G4a refused", refused.size)
    }

    private fun checkBip38(v: Obj) {
        val id = (v["id"] ?: v["test"]).toString()
        val key = Bip38.decrypt(v.str("encrypted"), v.str("passphrase"))
        assertEquals(v.str("private_key"), hex64(key.privateKey), id)
        assertEquals(v["compressed"], key.compressed, id)
        assertEquals(v.str("address"), if (key.compressed) key.compressedAddress else key.uncompressedAddress, id)
        if (v.containsKey("wif")) assertEquals(v.str("wif"), Wif.encode(key.privateKey, key.compressed), id)
    }

    @Test
    fun g4b_bip38_official() {
        val vs = load("g4-bip38-official.json")["vectors"].list()
        vs.forEach(::checkBip38)
        count("G4b", vs.size)
    }

    @Test
    fun g4c_bip38_extra() {
        val g = load("g4-bip38-extra.json")
        val vs = g["vectors"].list()
        vs.forEach(::checkBip38)
        for (r in g["refusals"].list()) {
            when (r.str("expected")) {
                "wrong passphrase" -> assertFailsWith<Bip38.WrongPassphrase>(r.str("id")) {
                    Bip38.decrypt(r.str("encrypted"), r.str("passphrase"))
                }
                "damaged key" -> assertFailsWith<Bip38.Damaged>(r.str("id")) {
                    Bip38.decrypt(r.str("encrypted"), r.str("passphrase"))
                }
                else -> assertFalse(r.containsKey("encrypted"), "${r["id"]} is not a vector")
            }
        }
        count("G4c", vs.size)
    }

    // ── G5 ──────────────────────────────────────────────────────────────────────────────────────

    @Test
    fun g5_watch_only_qr_and_paper_strings() {
        val wallets = load("g1-simplysats-wallets.json")["wallets"].list().associateBy { it.str("id") }
        val sheets = load("g5-watch-only-qr.json")["sheets"].list()
        for (s in sheets) {
            val id = s.str("wallet")
            val w = wallets.getValue(id)
            val pass = w.str("passphrase")
            val account = Keygen.account(w.str("words"), pass)
            val sheet = WatchOnlySheet.standard(account, w["word_count"].toString().toInt(), pass.isNotEmpty())
            assertEquals(s["passphrase_used"], pass.isNotEmpty(), id)
            val qr = s["qr"].obj()
            val xpub = qr["watch_only_xpub"].obj()
            assertEquals(xpub.str("payload"), sheet.xpubPayload, id)
            assertEquals(xpub["payload_bytes_utf8"], sheet.xpubPayload.toByteArray(Charsets.UTF_8).size.toLong(), id)
            val addr = qr["receive_address"].obj()
            assertEquals(0L, addr["receive_index"])
            assertEquals(addr.str("payload"), sheet.addressPayload, id)
            assertEquals(qr["opt_in_account_xprv"].obj().str("payload"), WatchOnlySheet.optInXprv(account), id)
            val printed = s["printed_text"].obj()
            assertEquals(printed.str("path_line"), sheet.pathLine, id)
            assertEquals(printed.str("path"), Keygen.PATH, id)
            assertEquals(printed.str("word_count"), sheet.wordCount, id)
            assertEquals(printed.str("passphrase_used"), sheet.passphraseUsed, id)
            val seals = s["seal_inputs_for_slice_12"].obj()
            assertEquals(seals["wallet_seal"].obj().str("data_utf8"), Hex.encode(account.pubKey), id)
            assertEquals(seals["receive_address_seal"].obj().str("data_utf8"), sheet.addressPayload, id)

            val never = s["must_never_appear_on_the_standard_sheet"].obj()
            val secrets = buildList {
                add(never.str("full_phrase"))
                addAll(never.strs("any_run_of_3_consecutive_words"))
                add(never.str("seed_hex")); add(never.str("master_xprv")); add(never.str("account_xprv"))
                (never["passphrase"] as String?)?.let { add(it) }
            }
            assertEquals(w.str("words"), never.str("full_phrase"), id)
            for (text in sheet.strings()) for (secret in secrets) {
                assertFalse(text.contains(secret), "$id: the standard sheet shows a secret")
            }
            val any = s["must_never_appear_on_any_sheet"].obj()
            (any["passphrase"] as String?)?.let { p ->
                for (text in sheet.strings() + WatchOnlySheet.optInXprv(account)) assertFalse(text.contains(p), id)
            }
        }
        count("G5", sheets.size)
    }

    @Test
    fun g8_scripthash_of_the_g1_addresses() {
        val vs = load("g8-scripthash.json")["vectors"].list()
        val g1 = load("g1-simplysats-wallets.json")["wallets"].list().associateBy { it.str("id") }
        for (v in vs) {
            val addr = v.str("address")
            val id = "${v.str("wallet")} ${v["chain"]} ${v["index"]}"
            val key = if (v["chain"] == 0L) "receive_m_44h_0h_0h_0_i" else "change_m_44h_0h_0h_1_i"
            assertEquals(g1.getValue(v.str("wallet")).strs(key)[(v["index"] as Long).toInt()], addr, id)
            assertEquals(v.str("scripthash"), io.github.rexstarbsv.simplysats.core.electrum.Scripthash.ofAddress(addr), id)
            assertEquals(v.str("scripthash"), io.github.rexstarbsv.simplysats.core.electrum.G8Gold.independentScripthash(addr), id)
            assertEquals(v.str("script_hex"), Hex.encode(Address.scriptForP2pkhAddress(addr, Address.P2PKH_MAINNET)!!), id)
        }
        assertEquals(100, vs.size)
        count("G8", vs.size)
    }
}
