// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.ledger.CoinState
import io.github.rexstarbsv.simplysats.core.ledger.LedgerState
import io.github.rexstarbsv.simplysats.core.ledger.LedgerStore
import io.github.rexstarbsv.simplysats.core.ledger.StoredCoin
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.lock.ThrottleState
import io.github.rexstarbsv.simplysats.core.net.FileNetworkStore
import io.github.rexstarbsv.simplysats.core.net.SavedNetwork
import io.github.rexstarbsv.simplysats.core.net.SavedServer
import io.github.rexstarbsv.simplysats.core.vault.DeviceSeal
import io.github.rexstarbsv.simplysats.core.lock.MemoryThrottleStore
import io.github.rexstarbsv.simplysats.core.lock.Throttle
import io.github.rexstarbsv.simplysats.core.lock.ThrottlePrefs
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.model.FiatRate
import io.github.rexstarbsv.simplysats.core.signer.SignerEnrolment
import io.github.rexstarbsv.simplysats.core.vault.FiatRecord
import io.github.rexstarbsv.simplysats.core.vault.OnDeviceFormats
import io.github.rexstarbsv.simplysats.core.vault.Refusal
import io.github.rexstarbsv.simplysats.core.vault.Vault
import io.github.rexstarbsv.simplysats.core.vault.VaultAddressBook
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import io.github.rexstarbsv.simplysats.core.vault.VaultTxNotes
import io.github.rexstarbsv.simplysats.core.vault.VaultFrozenCoins
import io.github.rexstarbsv.simplysats.core.model.FrozenCoins
import io.github.rexstarbsv.simplysats.core.backup.BackupPayee
import io.github.rexstarbsv.simplysats.core.backup.BackupTxNote
import io.github.rexstarbsv.simplysats.core.backup.BackupFrozenCoin
import java.io.File
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * G6 storage: a sample vault for each format version, with the PIN or password and the test Keystore keys that
 * open it. Every release must open every one. The ledger (gold/FORMAT-LEDGER.md) names each format and version,
 * and these tests fail if a format or a gold file has no entry, or a version has no sample.
 */
class StorageGoldTest {
    private val ledger by lazy { GoldFiles.text("FORMAT-LEDGER.md") }

    @Suppress("UNCHECKED_CAST")
    private fun snapshots(): List<Map<String, Any?>> =
        JsonReader.parseObject(GoldFiles.text("g6-storage.json"))["snapshots"] as List<Map<String, Any?>>

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.map(k: String) = this[k] as Map<String, Any?>

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.list(k: String) = this[k] as List<Map<String, Any?>>

    private class Opened(val vault: Vault, val files: MemoryFiles, val keys: SoftKeys, val now: Long)

    private fun open(snap: Map<String, Any?>, sdk: Int = 34): Opened {
        val files = MemoryFiles()
        for ((path, text) in snap.map("files")) files.map[path] = (text as String).toByteArray(Charsets.UTF_8)
        val keys = SoftKeys()
        for ((alias, hex) in snap.map("keystore_keys")) keys.put(alias, Hex.decode(hex as String))
        val now = NOW
        return Opened(Vault(files, keys, sdk, Throttle(MemoryThrottleStore(), { now }), { now }), files, keys, now)
    }

    // ── authoring: writes the file once, only when asked; the build never writes gold ───────────

    /**
     * Adds the sample of `signer.json` version 1: a level 3 wallet enrolled with an offline signer, beside a
     * plain watch-only one. Nothing before it changes: the file as read is written back byte for byte first.
     */
    @Test
    fun appendTheSignerSampleWhenAsked() {
        if (System.getenv("SIMPLYSATS_WRITE_GOLD") != "1") return
        val file = File(GoldFiles.dir(), "g6-storage.json")
        val text = file.readText(Charsets.UTF_8)
        val doc = JsonReader.parseObject(text)
        assertEquals(text, pretty(doc) + "\n", "the writer must reproduce the existing file exactly before anything is added")
        @Suppress("UNCHECKED_CAST")
        val old = doc["snapshots"] as List<Map<String, Any?>>
        if (old.any { (it["name"] as String).startsWith("S4 ") }) return
        val xpub = Keygen.account(PHRASE_12).xpub()
        val s4 = snapshotOf(
            "S4 signer.json version 1, level 3 wallet enrolled with an offline signer, password", LockKind.PASSWORD, "correct horse battery",
            listOf(
                Spec(null, "", "Signer wallet", ColdLevel.THREE, xpub, SignerEnrolment("02" + "a6".repeat(32), "std-0123abcd", "03" + "bd".repeat(32), "Signer wallet", "Phone")),
                Spec(null, "", "Watch", ColdLevel.THREE, Keygen.account(PHRASE_12_B).xpub()),
            ),
            currentIndex = 0,
        )
        val out = LinkedHashMap<String, Any?>(doc)
        out["snapshots"] = old + s4
        file.writeText(pretty(out) + "\n")
    }

    /**
     * Adds the sample of the seed under its own Keystore key (`seed_state.json` `wrapKey` v3, 2026-12-02): a level 1 wallet
     * with a 25th word and a level 2 one. Nothing before it changes: the file as read is written back byte for byte first.
     */
    @Test
    fun appendTheOwnSeedKeySampleWhenAsked() {
        if (System.getenv("SIMPLYSATS_WRITE_GOLD") != "1") return
        val file = File(GoldFiles.dir(), "g6-storage.json")
        val text = file.readText(Charsets.UTF_8)
        val doc = JsonReader.parseObject(text)
        assertEquals(text, pretty(doc) + "\n", "the writer must reproduce the existing file exactly before anything is added")
        @Suppress("UNCHECKED_CAST")
        val old = doc["snapshots"] as List<Map<String, Any?>>
        if (old.any { (it["name"] as String).startsWith("S5 ") }) return
        val s5 = snapshotOf(
            "S5 seed_state.json wrapKey v3 (the seed has its own Keystore key), level 1 with a 25th word and level 2, password", LockKind.PASSWORD, "correct horse battery",
            listOf(
                Spec(PHRASE_12, "extra word", "Warm box", ColdLevel.ONE),
                Spec(PHRASE_24, "", "Paper", ColdLevel.TWO),
            ),
            currentIndex = 0,
        )
        @Suppress("UNCHECKED_CAST")
        (s5["formats"] as MutableMap<String, Any?>)["seed_state.json wrapKey"] = Vault.WRAP_OWN_VERSION
        val out = LinkedHashMap<String, Any?>(doc)
        out["snapshots"] = old + s5
        file.writeText(pretty(out) + "\n")
    }

    /**
     * Adds the sample of the fiat rate record (`settings/fiat` version 1, 2026-12-05): a vault whose lock key seals the user's own
     * rate. Nothing before it changes: the file as read is written back byte for byte first.
     */
    @Test
    fun appendTheFiatSampleWhenAsked() {
        if (System.getenv("SIMPLYSATS_WRITE_GOLD") != "1") return
        val file = File(GoldFiles.dir(), "g6-storage.json")
        val text = file.readText(Charsets.UTF_8)
        val doc = JsonReader.parseObject(text)
        assertEquals(text, pretty(doc) + "\n", "the writer must reproduce the existing file exactly before anything is added")
        @Suppress("UNCHECKED_CAST")
        val old = doc["snapshots"] as List<Map<String, Any?>>
        if (old.any { (it["name"] as String).startsWith("S6 ") }) return
        val s6 = snapshotOf(
            "S6 settings/fiat version 1 (the user's own fiat rate, sealed under the lock key), PIN of 10 digits, level 2 and watch-only", LockKind.PIN, "4829150731",
            listOf(
                Spec(PHRASE_24, "", "Paper", ColdLevel.TWO),
                Spec(null, "", "Watch", ColdLevel.THREE, Keygen.account(PHRASE_12_B).xpub()),
            ),
            currentIndex = 0,
            fiat = FiatRate("USD", java.math.BigDecimal("48.12345678"), java.time.LocalDate.of(2026, 12, 5)),
        )
        val out = LinkedHashMap<String, Any?>(doc)
        out["snapshots"] = old + s6
        file.writeText(pretty(out) + "\n")
    }

    /**
     * Adds the sample of the fiat record of several currencies (`settings/fiat` version 2, 2026-12-21): a vault whose lock key seals a
     * rate for the US dollar, the yen and a unit of the user's own, with the yen shown. Nothing before it changes: the file as read is
     * written back byte for byte first.
     */
    @Test
    fun appendTheFiatBookSampleWhenAsked() {
        if (System.getenv("SIMPLYSATS_WRITE_GOLD") != "1") return
        val file = File(GoldFiles.dir(), "g6-storage.json")
        val text = file.readText(Charsets.UTF_8)
        val doc = JsonReader.parseObject(text)
        assertEquals(text, pretty(doc) + "\n", "the writer must reproduce the existing file exactly before anything is added")
        @Suppress("UNCHECKED_CAST")
        val old = doc["snapshots"] as List<Map<String, Any?>>
        if (old.any { (it["name"] as String).startsWith("S7 ") }) return
        val day = java.time.LocalDate.of(2026, 12, 21)
        val book = io.github.rexstarbsv.simplysats.core.model.FiatBook(
            linkedMapOf(
                "USD" to FiatRate("USD", java.math.BigDecimal("48.12345678"), day),
                "JPY" to FiatRate("JPY", java.math.BigDecimal("7250.5"), day),
                "CUSTOM" to FiatRate("gold oz", java.math.BigDecimal("0.004"), day),
            ),
            "JPY",
        )
        val s7 = snapshotOf(
            "S7 settings/fiat version 2 (a rate for each of several currencies, sealed under the lock key), PIN of 10 digits, level 2 and watch-only", LockKind.PIN, "4829150731",
            listOf(
                Spec(PHRASE_24, "", "Paper", ColdLevel.TWO),
                Spec(null, "", "Watch", ColdLevel.THREE, Keygen.account(PHRASE_12_B).xpub()),
            ),
            currentIndex = 0,
            fiatBook = book,
        )
        val out = LinkedHashMap<String, Any?>(doc)
        out["snapshots"] = old + s7
        file.writeText(pretty(out) + "\n")
    }

    private class Spec(
        val words: String?, val passphrase: String, val name: String, val level: ColdLevel, val xpub: String? = null,
        val signer: SignerEnrolment? = null,
    )

    private fun snapshotOf(name: String, kind: LockKind, secret: String, specs: List<Spec>, currentIndex: Int, fiat: FiatRate? = null, fiatBook: io.github.rexstarbsv.simplysats.core.model.FiatBook? = null): Map<String, Any?> {
        val rig = VaultRig(kdf = SeedPassphraseWrap.Params())
        assertIs<VaultOutcome.Done<Unit>>(rig.vault.setLock(kind, secret))
        val wallets = specs.map { s ->
            val id = rig.vault.newId()
            val meta = when (s.level) {
                ColdLevel.ONE -> (rig.vault.addWithSeed(id, s.words!!, s.passphrase, s.name, secret) as VaultOutcome.Done).value
                ColdLevel.TWO -> (rig.vault.addWithoutSeed(id, s.words!!, s.passphrase, s.name) as VaultOutcome.Done).value
                ColdLevel.THREE ->
                    if (s.signer != null) (rig.vault.addSigner(id, s.xpub!!, s.name, s.signer) as VaultOutcome.Done).value
                    else (rig.vault.addWatch(id, s.xpub!!, s.name) as VaultOutcome.Done).value
            }
            val m = linkedMapOf<String, Any?>(
                "id" to meta.id, "name" to meta.name, "level" to meta.level.number, "watch_only" to meta.watchOnly,
                "xpub" to meta.xpub, "words" to s.words.takeIf { s.level == ColdLevel.ONE }, "passphrase" to s.passphrase,
                "uses_25th_word" to meta.uses25thWord,
            )
            s.signer?.let {
                m["signer"] = linkedMapOf("instance" to it.instance, "account_ref" to it.accountRef, "device" to it.device, "label" to it.label, "name" to it.name)
            }
            m
        }
        rig.vault.setCurrentId(wallets[currentIndex]["id"] as String)
        if (fiat != null) assertIs<VaultOutcome.Done<Unit>>(rig.vault.writeFiat(secret, fiat))
        if (fiatBook != null) assertIs<VaultOutcome.Done<Unit>>(rig.vault.writeFiatBook(secret, fiatBook))
        return linkedMapOf(
            "name" to name,
            "formats" to linkedMapOf(
                "lock.json" to Vault.LOCK_VERSION, "seed_state.json" to SeedEnvelope.FORMAT_VERSION,
                "wallet.json envelope" to SealedFile.VERSION, "wallet.json contents" to Vault.META_VERSION,
            ).also { f ->
                if (specs.any { it.signer != null }) f["signer.json"] = Vault.SIGNER_VERSION
                if (fiat != null) f["settings/fiat"] = 1
                if (fiatBook != null) f["settings/fiat"] = FiatRecord.VERSION
            },
            "lock_kind" to kind.id,
            "secret" to secret,
            "keystore_keys" to rig.keys.keys.toSortedMap().mapValues { Hex.encode(it.value.encoded) },
            "files" to rig.files.map.toSortedMap().mapValues { String(it.value, Charsets.UTF_8) },
            "current" to wallets[currentIndex]["id"],
            "wallets" to wallets,
        ).also { m ->
            fiat?.let { m["fiat"] = linkedMapOf("code" to it.code, "rate" to it.ratePerBsv.toPlainString(), "date" to it.enteredOn.toString()) }
            fiatBook?.let { b -> m["fiat_book"] = linkedMapOf("selected" to b.selected, "rates" to b.rates.map { (k, r) -> linkedMapOf("key" to k, "code" to r.code, "rate" to r.ratePerBsv.toPlainString(), "date" to r.enteredOn.toString()) }) }
        }
    }

    private fun pretty(v: Any?, indent: String = ""): String = when (v) {
        is Map<*, *> -> if (v.isEmpty()) "{}" else v.entries.joinToString(",\n", "{\n", "\n$indent}") {
            "$indent  ${JsonWriter.write(it.key)}: ${pretty(it.value, "$indent  ")}"
        }
        is List<*> -> if (v.isEmpty()) "[]" else v.joinToString(",\n", "[\n", "\n$indent]") { "$indent  ${pretty(it, "$indent  ")}" }
        else -> JsonWriter.write(v)
    }

    // ── every sample opens ──────────────────────────────────────────────────────────────────────

    @Test
    fun everySampleVaultOpensWithItsSecretAndGivesBackItsWallets() {
        val snaps = snapshots()
        assertTrue(snaps.size >= 2)
        for (snap in snaps) {
            val label = snap["name"] as String
            val o = open(snap)
            val secret = snap["secret"] as String
            assertEquals(LockKind.fromId(snap["lock_kind"] as String), o.vault.lockKind(), label)
            assertEquals(VaultOutcome.WrongSecret, o.vault.verify(secret + "x"), label)
            assertIs<VaultOutcome.Done<Unit>>(o.vault.verify(secret), label)
            assertEquals(snap["current"], o.vault.currentId(), label)

            val listed = o.vault.list()
            assertTrue(listed.damagedIds.isEmpty(), label)
            val expected = snap.list("wallets")
            assertEquals(expected.map { it["id"] }.toSet(), listed.wallets.map { it.id }.toSet(), label)
            for (w in expected) {
                val id = w["id"] as String
                val meta = listed.wallets.first { it.id == id }
                assertEquals(w["name"], meta.name, label)
                assertEquals((w["level"] as Long).toInt(), meta.level.number, label)
                assertEquals(w["watch_only"], meta.watchOnly, label)
                assertEquals(w["xpub"], meta.xpub, label)
                assertEquals(w["uses_25th_word"], meta.uses25thWord, label)
                @Suppress("UNCHECKED_CAST")
                val sg = w["signer"] as Map<String, Any?>?
                if (sg == null) assertNull(o.vault.signerOf(id), label)
                else {
                    val got = assertNotNull(o.vault.signerOf(id), label)
                    assertEquals(listOf(sg["instance"], sg["account_ref"], sg["device"], sg["label"], sg["name"]),
                        listOf(got.instance, got.accountRef, got.device, got.label, got.name), label)
                    assertTrue(o.files.map.keys.any { it == "wallets/$id/signer.json" }, label)
                }
                val words = w["words"] as String?
                if (words != null) {
                    assertEquals(words.split(" "), (o.vault.reveal(id, secret) as VaultOutcome.Done).value, label)
                    val pass = w["passphrase"] as String
                    val xpub = (o.vault.withAccount(id, secret, pass) { it.xpub() } as VaultOutcome.Done).value
                    assertEquals(w["xpub"], xpub, label)
                    assertEquals(Keygen.account(words, pass).xpub(), xpub, label)
                    if (pass.isNotEmpty()) {
                        assertEquals(VaultOutcome.Refused(Refusal.WRONG_25TH_WORD), o.vault.withAccount(id, secret, "") { 0 }, label)
                        assertTrue(o.vault.wordsMatch(id, words, pass), label)
                        assertFalse(o.vault.wordsMatch(id, words, ""), label)
                    }
                } else {
                    assertTrue(o.files.map.keys.none { it == "wallets/$id/seed_state.json" }, label)
                    assertEquals(VaultOutcome.Refused(Refusal.NOT_LEVEL_ONE), o.vault.reveal(id, secret), label)
                }
            }
        }
    }

    @Test
    fun theFiatSampleOpensWithItsSecretAndEveryOlderSampleGetsItsRecordAtTheNextUnlock() {
        var withRate = 0
        for (snap in snapshots()) {
            val o = open(snap)
            val secret = snap["secret"] as String
            val got = (o.vault.readFiat(secret) as VaultOutcome.Done).value
            val want = snap["fiat"] as Map<*, *>?
            val wantBook = snap["fiat_book"] as Map<*, *>?
            if (wantBook != null) {
                withRate++
                val book = (o.vault.readFiatBook(secret) as VaultOutcome.Done).value
                assertEquals(wantBook["selected"], book.selected)
                @Suppress("UNCHECKED_CAST")
                val rates = wantBook["rates"] as List<Map<String, Any?>>
                assertEquals(rates.map { it["key"] }.toSet(), book.rates.keys)
                for (r in rates) {
                    val kept = book.rates.getValue(r["key"] as String)
                    assertEquals(listOf(r["code"], r["rate"], r["date"]), listOf(kept.code, kept.ratePerBsv.toPlainString(), kept.enteredOn.toString()))
                }
                assertEquals(VaultOutcome.WrongSecret, o.vault.readFiatBook(secret + "x"))
                assertEquals(FiatRecord.FILE_BYTES, o.files.read(FiatRecord.FILE)!!.size, snap["name"] as String)
                continue
            }
            if (want == null) {
                assertNull(got, snap["name"] as String)
            } else {
                withRate++
                // a version 1 record is still read: its one rate becomes the book
                val book = (o.vault.readFiatBook(secret) as VaultOutcome.Done).value
                assertEquals(got, book.current)
                assertEquals(1, book.rates.size)
                // it was written again at the full size by that read, and still holds the rate
                assertEquals(FiatRecord.FILE_BYTES, o.files.read(FiatRecord.FILE)!!.size, snap["name"] as String)
                assertEquals(book, (o.vault.readFiatBook(secret) as VaultOutcome.Done).value)
                continue
                assertEquals(listOf(want["code"], want["rate"], want["date"]), listOf(got!!.code, got.ratePerBsv.toPlainString(), got.enteredOn.toString()))
                assertEquals(VaultOutcome.WrongSecret, o.vault.readFiat(secret + "x"))
            }
            assertEquals(FiatRecord.FILE_BYTES, o.files.read(FiatRecord.FILE)!!.size, snap["name"] as String)
        }
        assertEquals(2, withRate)
    }

    @Test
    fun everyFormatVersionHasASampleAndALedgerRow() {
        val sampled = HashSet<Pair<String, Int>>()
        for (snap in snapshots()) for ((k, v) in snap.map("formats")) sampled += k to (v as Long).toInt()
        for (snap in prefSnapshots()) for ((k, v) in snap.map("formats")) sampled += k to (v as Long).toInt()
        for (snap in sealedRecordSnapshots()) for ((k, v) in snap.map("formats")) sampled += k to (v as Long).toInt()
        val rows = ledgerFormatRows()
        for (f in OnDeviceFormats.CURRENT) {
            assertTrue((f.name to f.version) in sampled, "no gold sample of ${f.name} version ${f.version}")
            assertTrue((f.name to f.version) in rows, "no ledger row for ${f.name} version ${f.version}")
        }
        // a ledger row of any version, old or current, must still have its sample
        for (r in rows) assertTrue(r in sampled, "the ledger names ${r.first} version ${r.second} and the gold file has no sample of it")
    }

    @Test
    fun theSamplesAreOfTheShapeTheCodeStillWrites() {
        val snap = snapshots().first { s -> s.list("wallets").any { it["words"] != null } }
        val rig = VaultRig()
        rig.vault.setLock(LockKind.PIN, "4829150731")
        val id = rig.vault.newId()
        rig.vault.addWithSeed(id, PHRASE_12, "", "Shape", "4829150731")
        fun keysOf(text: String) = JsonReader.parseObject(text).keys.toList()
        val sampleFiles = snap.map("files")
        val walletId = snap.list("wallets").first { it["words"] != null }["id"] as String
        assertEquals(keysOf(sampleFiles["lock.json"] as String), keysOf(String(rig.files.read("lock.json")!!)))
        assertEquals(
            keysOf(sampleFiles["wallets/$walletId/seed_state.json"] as String),
            keysOf(String(rig.files.read("wallets/$id/seed_state.json")!!)),
        )
        assertEquals(
            keysOf(sampleFiles["wallets/$walletId/wallet.json"] as String),
            keysOf(String(rig.files.read("wallets/$id/wallet.json")!!)),
        )
        // and the sealed contents
        val key = rig.keys.get(Vault.WALLET_ALIAS_PREFIX + id)!!
        fun inner(files: Map<String, Any?>?, raw: ByteArray?, sealKey: javax.crypto.SecretKey, name: String): List<String> {
            val env = JsonReader.parseObject(raw?.let { String(it) } ?: (files!!["wallets/$walletId/wallet.json"] as String))
            val plain = SealedFile.open(
                sealKey, name, SealedFile.Sealed(Base64Std.decode(env["iv"] as String), Base64Std.decode(env["ct"] as String)),
            )
            return JsonReader.parseObject(String(plain)).keys.toList()
        }
        val sampleKey = SoftKeys().also { it.put("k", Hex.decode(snap.map("keystore_keys")[Vault.WALLET_ALIAS_PREFIX + walletId] as String)) }.get("k")!!
        assertEquals(
            inner(sampleFiles, null, sampleKey, "wallet-$walletId.json"),
            inner(null, rig.files.read("wallets/$id/wallet.json"), key, "wallet-$id.json"),
        )
    }

    @Test
    fun aSampleOfAnUnknownVersionIsRefusedAndNotChanged() {
        for (snap in snapshots()) {
            val o = open(snap)
            val secret = snap["secret"] as String
            val id = (snap.list("wallets").firstOrNull { it["words"] != null } ?: continue)["id"] as String
            val lock = String(o.files.read("lock.json")!!)
            val v = (snap.map("formats")["lock.json"] as Long).toInt()
            o.files.map["lock.json"] = lock.replace("\"v\":$v", "\"v\":9").toByteArray()
            assertEquals(VaultOutcome.Refused(Refusal.NEWER_FORMAT), o.vault.verify(secret), "lock version $v")
            assertEquals(String(o.files.read("lock.json")!!), lock.replace("\"v\":$v", "\"v\":9"), "a refused file is left alone")
            o.files.map["lock.json"] = lock.toByteArray()
            val seed = String(o.files.read("wallets/$id/seed_state.json")!!)
            o.files.map["wallets/$id/seed_state.json"] = seed.replace("\"v\":2", "\"v\":9").toByteArray()
            assertEquals(VaultOutcome.Refused(Refusal.NEWER_FORMAT), o.vault.reveal(id, secret))
            assertEquals(seed.replace("\"v\":2", "\"v\":9"), String(o.files.read("wallets/$id/seed_state.json")!!))
        }
    }

    @Test
    fun everySeedSampleIsOnItsOwnKeyAndOpens() {
        var seeds = 0
        for (snap in snapshots()) {
            val o = open(snap)
            val secret = snap["secret"] as String
            for (w in snap.list("wallets").filter { it["words"] != null }) {
                val id = w["id"] as String
                val wrap = JsonReader.parseObject(String(o.files.read("wallets/$id/seed_state.json")!!))["wrapKey"]
                assertEquals("v3", wrap)
                assertNotNull(o.keys.keys[Vault.WALLET_ALIAS_PREFIX + id + Vault.SEED_ALIAS_SUFFIX])
                assertEquals((w["words"] as String).split(" "), (o.vault.reveal(id, secret) as VaultOutcome.Done).value)
                seeds++
            }
        }
        assertTrue(seeds >= 1)
    }

    @Test
    fun aVersionOneLockAndAVersionTwoSeedWrapAreNoLongerRead() {
        val snap = snapshots().first { it.list("wallets").any { w -> w["words"] != null } }
        val lockOne = open(snap)
        val lock = String(lockOne.files.read("lock.json")!!).replace("\"v\":2", "\"v\":1")
        lockOne.files.write("lock.json", lock.toByteArray())
        assertEquals(io.github.rexstarbsv.simplysats.core.vault.LockHealth.CANNOT_OPEN, lockOne.vault.lockHealth())
        assertEquals(VaultOutcome.Refused(Refusal.DAMAGED), lockOne.vault.verify(snap["secret"] as String))
        val wrapTwo = open(snap)
        val id = snap.list("wallets").first { it["words"] != null }["id"] as String
        val seed = String(wrapTwo.files.read("wallets/$id/seed_state.json")!!).replace("\"wrapKey\":\"v3\"", "\"wrapKey\":\"v2\"")
        wrapTwo.files.write("wallets/$id/seed_state.json", seed.toByteArray())
        assertFalse(wrapTwo.vault.reveal(id, snap["secret"] as String) is VaultOutcome.Done)
    }

    @Suppress("UNCHECKED_CAST")
    private fun prefSnapshots(): List<Map<String, Any?>> =
        JsonReader.parseObject(GoldFiles.text("g6-storage.json"))["prefs_snapshots"] as List<Map<String, Any?>>

    @Test
    fun theThrottleCounterSampleReadsAndAFirstVersionReadsAsTheLongestWait() {
        val samples = prefSnapshots()
        assertEquals(setOf(2), samples.map { (it.map("formats")["unlock throttle prefs"] as Long).toInt() }.toSet())
        for (p in samples) {
            val at = p.map("read_at")
            val s = ThrottlePrefs.read(p.map("prefs"), at["wall"] as Long, at["mono"] as Long, at["boot"] as String)!!
            val want = p.map("expect")
            assertEquals((want["fails"] as Long).toInt(), s.fails, p["name"] as String)
            assertEquals(want["delay_ms"], s.delayMs, p["name"] as String)
            assertEquals(want["start_mono"], s.startMono, p["name"] as String)
            assertEquals(want["start_wall"], s.startWall, p["name"] as String)
            assertEquals(want["boot"], s.boot, p["name"] as String)
        }
        val v2 = ThrottlePrefs.write(ThrottlePrefs.read(samples[0].map("prefs"), NOW, 1, "17")!!)
        assertEquals(samples[0].map("prefs").keys.toList(), v2.keys.toList(), "the writer still writes the shape of the sample")
        val first = ThrottlePrefs.read(mapOf("unlock_fails" to 3, "unlock_next_at" to NOW + 1_000), NOW, 1, "17")!!
        assertEquals(io.github.rexstarbsv.simplysats.core.lock.ThrottlePolicy.MAX_DELAY_MS, first.delayMs)
    }

    // ── the ledger ──────────────────────────────────────────────────────────────────────────────

    private fun tableRows(section: String): List<List<String>> {
        val body = ledger.substringAfter("## $section", "").substringBefore("\n## ")
        return body.lines().filter { it.startsWith("|") }
            .map { line -> line.trim().trim('|').split("|").map { it.trim().trim('`') } }
            .filter { it.isNotEmpty() && it[0] != "Name" && it[0] != "File" && !it[0].startsWith("---") }
    }

    private fun ledgerFormatRows(): Set<Pair<String, Int>> =
        tableRows("On-device formats").map { it[0] to it[1].toInt() }.toSet()

    private fun sha256(f: java.io.File) = Hex.encode(MessageDigest.getInstance("SHA-256").digest(f.readBytes()))

    /** Every frozen file of gold/ that no other check hashes: the top-level sets, the signer vectors and the upgrade samples. g9-backup has its own SHA256SUMS, held by BackupGoldTest. */
    private fun goldFilesToHash(): List<java.io.File> {
        val dir = GoldFiles.dir()
        return dir.walkTopDown().filter { f ->
            val rel = f.relativeTo(dir).path
            f.isFile && !rel.startsWith("g9-backup") && !rel.startsWith("generators") && rel != "FORMAT-LEDGER.md" && rel != "GOLD.md" && !rel.endsWith("README.md")
        }.sortedBy { it.relativeTo(dir).path }.toList()
    }

    @Test
    fun everyGoldFileHasALedgerLineAndItsHashMatches() {
        val rows = tableRows("Gold files").groupBy { it[0] }
        val files = goldFilesToHash()
        assertTrue(files.size >= 20)
        assertTrue(files.any { it.parentFile.name == "g10-signer" } && files.any { it.parentFile.name == "g12-upgrade" && it.extension == "age" })
        for (f in files) {
            val rel = f.relativeTo(GoldFiles.dir()).path
            val latest = rows[rel]?.last() ?: kotlin.test.fail("gold/$rel has no line in gold/FORMAT-LEDGER.md")
            assertEquals(sha256(f), latest[1], "gold/$rel changed since its latest ledger line; a change needs a dated decision")
        }
    }

    @Test
    fun theVendoredInkanVectorsAndThePastReleaseRecordsAreHashedInTheLedger() {
        val root = GoldFiles.dir().parentFile
        val rows = tableRows("Vendored vectors and past release records").associate { it[0] to it[1] }
        val covered = listOf(java.io.File(root, "inkan/src/test/resources/test-vectors"), java.io.File(root, "releases"))
        val files = covered.flatMap { d ->
            d.walkTopDown().filter { f -> f.isFile && (d.name == "test-vectors" || f.relativeTo(d).path.contains('/')) }.toList()
        }.map { it.relativeTo(root).path }.sorted()
        assertTrue(files.any { it.startsWith("inkan/") } && files.any { it.startsWith("releases/0.1.0-rc1/") })
        assertEquals(files, rows.keys.sorted(), "a vendored vector or a release record has no ledger line, or a line names a file that is gone")
        for ((path, sha) in rows) assertEquals(sha, sha256(java.io.File(root, path)), "$path changed since its ledger line; a change needs a dated decision")
    }

    @Test
    fun theLedgerRowsAreDatedAndNameWhatReadsThem() {
        val rows = tableRows("On-device formats")
        assertTrue(rows.size >= OnDeviceFormats.CURRENT.size)
        for (r in rows) {
            assertEquals(4, r.size, r.toString())
            assertTrue(Regex("\\d{4}-\\d{2}-\\d{2}").matches(r[2]), "date of ${r[0]}")
            assertTrue(r[3].isNotBlank())
        }
    }

    @Test
    fun theSamplesShareNoLockAndNoKey() {
        val s = snapshots()
        assertTrue((s[0].map("files")["lock.json"] as String) != (s[1].map("files")["lock.json"] as String))
        assertTrue(s[0].map("keystore_keys")[Vault.LOCK_MAC_ALIAS] != s[1].map("keystore_keys")[Vault.LOCK_MAC_ALIAS])
    }

    // ── sealed records of use and history (2026-12-05) ──────────────────────────────────────────

    private val sealKey = ByteArray(32) { (it * 7 + 3).toByte() }
    private val sampleWallet = "sample-wallet-1"

    private fun sealedSamples(): List<Map<String, Any?>> {
        val keys = SoftKeys().also { it.put(DeviceSeal.ALIAS, sealKey) }
        val seal = DeviceSeal(keys)
        fun text(b: ByteArray) = String(b, Charsets.US_ASCII)
        val state = LedgerState.fresh(java.security.SecureRandom()).copy(
            knownReceive = 3, cursor = 4, completeMillis = 1_900_000_000_000L, viewedMillis = 1_900_000_100_000L,
            coins = listOf(StoredCoin("ab".repeat(32), 1, 25_000L, 0, 2, 100, CoinState.PROVEN, "-")),
        )
        val files = MemoryFiles()
        LedgerStore(files, seal).save(sampleWallet, state)
        val scanSealed = files.read("scan/$sampleWallet/state")!!
        val scanPlain = (seal.open(DeviceSeal.scan(sampleWallet), scanSealed) as DeviceSeal.Opened.Ok).payload
        val net = SavedNetwork("https://bridge.example.org", 1, listOf(SavedServer("node.example.net:50002", "")), true)
        val nfiles = MemoryFiles()
        FileNetworkStore(nfiles, seal).save(net)
        val netPlain = """{"v":1,"bridge":"https://bridge.example.org","minSources":1,"servers":[{"address":"node.example.net:50002","pin":""}],"onlyMine":true}"""
        val tfiles = MemoryFiles()
        io.github.rexstarbsv.simplysats.core.vault.SealedThrottleStore(tfiles, seal, object : io.github.rexstarbsv.simplysats.core.vault.LegacyThrottle {
            override fun read(): Map<String, Any?>? = null
            override fun remove() {}
        }, { 0 }, { 0 }, { "0" }).save(ThrottleState(6, 8_000, 11, 22, "9"))
        val bfiles = MemoryFiles()
        VaultAddressBook(bfiles, seal).save(listOf(BackupPayee("address", "1BoatSLRHtKNngkdXEeobR76b53LETtpyT", "Sample payee", "a note"), BackupPayee("paymail", "name@example.org", "Second payee", null)))
        val nofiles = MemoryFiles()
        VaultTxNotes(nofiles, seal).save(listOf(BackupTxNote("cd".repeat(32), "rent"), BackupTxNote("ef".repeat(32), "books")))
        val frfiles = MemoryFiles()
        VaultFrozenCoins(frfiles, seal).save(sampleWallet, listOf(BackupFrozenCoin("ab".repeat(32), 0), BackupFrozenCoin("cd".repeat(32), 2)))
        fun sample(name: String, formats: Map<String, Int>, file: String, bytes: ByteArray, expect: Map<String, Any?>, withKey: Boolean = true) = linkedMapOf<String, Any?>(
            "name" to name, "formats" to LinkedHashMap<String, Any?>(formats.mapValues { it.value.toLong() }),
            "keystore_keys" to if (withKey) linkedMapOf<String, Any?>(DeviceSeal.ALIAS to Hex.encode(sealKey)) else linkedMapOf<String, Any?>(),
            "path" to file, "file" to text(bytes), "expect" to expect,
        )
        return listOf(
            sample("R1 settings/throttle version 1 (sealed counters, 6 failures)", mapOf("settings/throttle" to 1), "settings/throttle", tfiles.read("settings/throttle")!!,
                linkedMapOf("fails" to 6L, "delay_ms" to 8_000L, "start_mono" to 11L, "start_wall" to 22L, "boot" to "9")),
            sample("R2 settings/network version 1 (sealed)", mapOf("settings/network" to 1), "settings/network", nfiles.read("settings/network")!!,
                linkedMapOf("bridge" to net.bridge, "min_sources" to 1L, "servers" to listOf("node.example.net:50002"), "only_mine" to true)),
            sample("R3 settings/network plain version 1 (an earlier build's file, sealed at the first read)", mapOf("settings/network plain" to 1), "settings/network", netPlain.toByteArray(),
                linkedMapOf("bridge" to net.bridge, "min_sources" to 1L, "servers" to listOf("node.example.net:50002"), "only_mine" to true), withKey = false),
            sample("R4 scan state version 1 (sealed, wallet id $sampleWallet)", mapOf("scan state" to 1), "scan/$sampleWallet/state", scanSealed,
                linkedMapOf("secret" to state.secret, "sats" to 25_000L, "known_receive" to 3L, "cursor" to 4L)),
            sample("R5 scan state plain version 1 (an earlier build's file, sealed at the first read)", mapOf("scan state plain" to 1), "scan/$sampleWallet/state", scanPlain,
                linkedMapOf("secret" to state.secret, "sats" to 25_000L, "known_receive" to 3L, "cursor" to 4L), withKey = false),
            sample("R6 settings/addressbook version 1 (sealed, two payees)", mapOf("settings/addressbook" to 1), "settings/addressbook", bfiles.read("settings/addressbook")!!,
                linkedMapOf("labels" to listOf("Sample payee", "Second payee"), "values" to listOf("1BoatSLRHtKNngkdXEeobR76b53LETtpyT", "name@example.org"))),
            sample("R7 settings/txnotes version 1 (sealed, two notes)", mapOf("settings/txnotes" to 1), "settings/txnotes", nofiles.read("settings/txnotes")!!,
                linkedMapOf("txids" to listOf("cd".repeat(32), "ef".repeat(32)), "notes" to listOf("rent", "books"))),
            sample("R8 frozen coins version 1 (sealed, two coins, wallet id $sampleWallet)", mapOf("frozen coins" to 1), "frozen/$sampleWallet/coins", frfiles.read("frozen/$sampleWallet/coins")!!,
                linkedMapOf("txids" to listOf("ab".repeat(32), "cd".repeat(32)), "vouts" to listOf(0L, 2L))),
        )
    }

    @Test
    fun appendTheSealedRecordSamplesWhenAsked() {
        if (System.getenv("SIMPLYSATS_WRITE_GOLD") != "1") return
        val file = File(GoldFiles.dir(), "g6-storage.json")
        val text = file.readText(Charsets.UTF_8)
        val doc = JsonReader.parseObject(text)
        assertEquals(text, pretty(doc) + "\n", "the writer must reproduce the existing file exactly before anything is added")
        // Samples already in the file are kept byte for byte (the seal IV is random); only the missing ones are added.
        @Suppress("UNCHECKED_CAST")
        val have = (doc["sealed_records"] as? List<Map<String, Any?>>).orEmpty()
        val all = sealedSamples()
        if (have.size >= all.size) return
        val out = LinkedHashMap<String, Any?>(doc)
        out["sealed_records"] = have + all.drop(have.size)
        file.writeText(pretty(out) + "\n")
    }

    @Suppress("UNCHECKED_CAST")
    private fun sealedRecordSnapshots(): List<Map<String, Any?>> =
        JsonReader.parseObject(GoldFiles.text("g6-storage.json"))["sealed_records"] as List<Map<String, Any?>>

    @Test
    fun theSealedRecordSamplesOpenAndEveryOlderFileIsSealedAtItsFirstRead() {
        val samples = sealedRecordSnapshots()
        assertEquals(8, samples.size)
        for (smp in samples) {
            val name = smp["name"] as String
            val keys = SoftKeys()
            for ((alias, hex) in smp.map("keystore_keys")) keys.put(alias, Hex.decode(hex as String))
            if (smp.map("keystore_keys").isEmpty()) keys.put(DeviceSeal.ALIAS, sealKey)
            val seal = DeviceSeal(keys)
            val files = MemoryFiles()
            val path = smp["path"] as String
            files.map[path] = (smp["file"] as String).toByteArray(Charsets.US_ASCII)
            val want = smp.map("expect")
            when {
                path == "settings/throttle" -> {
                    val s = io.github.rexstarbsv.simplysats.core.vault.SealedThrottleStore(files, seal, object : io.github.rexstarbsv.simplysats.core.vault.LegacyThrottle {
                        override fun read(): Map<String, Any?>? = null
                        override fun remove() {}
                    }, { 0 }, { 0 }, { "0" }).load()!!
                    assertEquals((want["fails"] as Long).toInt(), s.fails, name)
                    assertEquals(want["delay_ms"], s.delayMs, name)
                    assertEquals(want["start_mono"], s.startMono, name)
                    assertEquals(want["start_wall"], s.startWall, name)
                    assertEquals(want["boot"], s.boot, name)
                    assertEquals(208, files.read(path)!!.size, name)
                }
                path == "settings/network" -> {
                    val before = files.read(path)!!
                    val got = FileNetworkStore(files, seal).load()
                    assertEquals(want["bridge"], got.bridge, name)
                    assertEquals((want["min_sources"] as Long).toInt(), got.minSources, name)
                    assertEquals(want["servers"], got.servers.map { it.address }, name)
                    assertEquals(want["only_mine"], got.onlyMine, name)
                    val after = files.read(path)!!
                    assertEquals(DeviceSeal.NETWORK.fileBytes(16384), after.size, name)
                    if (before[0] == '{'.code.toByte()) assertFalse(after.contentEquals(before), "$name is sealed at its first read")
                    assertEquals(got, FileNetworkStore(files, seal).load(), name)
                }
                path == "settings/addressbook" -> {
                    val got = VaultAddressBook(files, seal).load()
                    assertEquals(want["labels"], got.map { it.label }, name)
                    assertEquals(want["values"], got.map { it.value }, name)
                    assertEquals(DeviceSeal.ADDRESS_BOOK.fileBytes(16 * 1024), files.read(path)!!.size, name)
                }
                path == "settings/txnotes" -> {
                    val got = VaultTxNotes(files, seal).load()
                    assertEquals(want["txids"], got.map { it.txid }, name)
                    assertEquals(want["notes"], got.map { it.note }, name)
                    assertEquals(DeviceSeal.TX_NOTES.fileBytes(16 * 1024), files.read(path)!!.size, name)
                }
                path.startsWith("frozen/") -> {
                    val wid = path.removePrefix("frozen/").removeSuffix("/coins")
                    val got = VaultFrozenCoins(files, seal).load(wid) as FrozenCoins.Known
                    assertEquals(want["txids"], got.coins.map { it.txid }, name)
                    assertEquals(want["vouts"], got.coins.map { it.vout.toLong() }, name)
                    assertEquals(DeviceSeal.frozen(wid).fileBytes(16 * 1024), files.read(path)!!.size, name)
                }
                else -> {
                    val id = path.removePrefix("scan/").removeSuffix("/state")
                    val store = LedgerStore(files, seal)
                    val ok = store.load(id) as LedgerStore.Loaded.Ok
                    assertEquals(want["secret"], ok.state.secret, name)
                    assertEquals(want["sats"], ok.state.coins.sumOf { it.sats }, name)
                    assertEquals(want["known_receive"], ok.state.knownReceive, name)
                    assertEquals(want["cursor"], ok.state.cursor, name)
                    assertEquals(DeviceSeal.scan(id).fileBytes(64 * 1024), files.read(path)!!.size, name)
                    assertIs<LedgerStore.Loaded.Ok>(store.load(id), name)
                }
            }
        }
    }
}
