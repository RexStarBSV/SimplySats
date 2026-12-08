// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.print

import io.github.rexstarbsv.simplysats.core.Hex
import inkan.Inkan
import io.github.rexstarbsv.simplysats.core.JsonReader
import java.io.File
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class PrintIdTest {
    private val wallets = PrintFixtures.wallets()
    private val rnd = ByteArray(8) { (it * 17 + 3).toByte() }
    private val time = 1_796_463_000_000L

    private fun ref(w: SampleWallet) = PrintStamp.forWallet(w.walletSeal, w.passphrase.isNotEmpty())

    private fun stamp(w: SampleWallet, t: Long = time, r: ByteArray = rnd) = PrintStamp.create(ref(w), t, r)

    @Test
    fun the_print_id_is_deterministic_for_an_injected_clock_and_random_source() {
        val w = wallets.first()
        val id = PrintIds.make(ref(w), time, rnd)
        assertEquals(id, PrintIds.make(ref(w), time, rnd))
        assertTrue(PrintIds.isValid(id), id)
        assertTrue(Regex("[A-HJ-NP-Z2-9]{4}-[A-HJ-NP-Z2-9]{4}").matches(id), id)
    }

    @Test
    fun a_print_id_changes_with_the_time_the_random_bytes_and_the_wallet() {
        val w = wallets.first()
        val base = PrintIds.make(ref(w), time, rnd)
        assertNotEquals(base, PrintIds.make(ref(w), time + 1000, rnd))
        assertNotEquals(base, PrintIds.make(ref(w), time, ByteArray(8) { 9 }))
        assertNotEquals(base, PrintIds.make(ref(wallets.first { it.walletSeal != w.walletSeal && it.passphrase.isEmpty() }), time, rnd))
        assertEquals(base, PrintIds.make(ref(w), time + 999, rnd), "the time counts to the second")
    }

    @Test
    fun the_random_source_must_give_eight_bytes() {
        assertFailsWith<IllegalArgumentException> { PrintIds.make(null, time, ByteArray(7)) }
        assertFailsWith<IllegalArgumentException> { PrintStamp("ABCD-EFG0", null) }
        assertFailsWith<IllegalArgumentException> { PageSeals.seal("ABCD-EFGH", 3, 2, null) }
        assertFailsWith<IllegalArgumentException> { PageSeals.seal("ABCD-EFGH", 0, 2, null) }
        assertFailsWith<IllegalArgumentException> { PageSeals.seal("ABCD-EFGH", 1, 2, "none") }
        assertFailsWith<IllegalArgumentException> { PageSeals.seal("ABCD-EFGH", 1, 2, "ik1" + "0".repeat(15) + "|page=9") }
        assertFailsWith<IllegalArgumentException> { PrintIds.make("ik1abc\nwallet=x", time, ByteArray(8)) }
    }

    @Test
    fun the_page_data_is_the_short_text_and_a_bad_wallet_part_is_refused() {
        val ref = "ik1" + "0123456789abcdef"
        assertEquals("ABCDEFGH|1|2|0123456789abcdef", PageSeals.data("ABCD-EFGH", 1, 2, ref))
        assertEquals("ABCDEFGH|12|24|-", PageSeals.data("ABCD-EFGH", 12, 24, null))
        assertEquals("ss:page", PageSeals.KIND)
        for (bad in listOf("ik1" + "0123456789ABCDEF", "ik10123456789abcde", "ik1" + "0123456789abcdef0", "0123456789abcdef", "-", "ik1 123456789abcdef",
            "ik1" + "0123456789abcdef\n", "ik1" + "01234567|9abcdef", "ik1\t123456789abcdef")) {
            assertFailsWith<IllegalArgumentException>(bad) { PageSeals.data("ABCD-EFGH", 1, 2, bad) }
        }
        for (bad in listOf("ABCDEFGH", "abcd-efgh", "ABCD-EFG0", "ABCD EFGH", "ABCD-EFGH|", "ABCD-EFGH\n")) {
            assertFailsWith<IllegalArgumentException>(bad) { PageSeals.data(bad, 1, 2, null) }
        }
    }

    @Test
    fun the_page_seal_is_a_function_of_its_text_only() {
        val w = wallets.first { it.passphrase.isEmpty() }
        val s = stamp(w)
        val seal = PageSeals.seal(s, 2, 3)
        assertEquals(seal, PageSeals.seal(s, 2, 3))
        assertEquals(Hex.encode(Inkan.digest(PageSeals.data(s.id, 2, 3, s.walletRef), "ss:page")), seal.anchor)
    }

    @Test
    fun two_prints_of_the_same_wallet_get_different_ids_on_purpose() {
        val w = wallets.first()
        val a = stamp(w, time, rnd)
        val b = stamp(w, time, ByteArray(8) { 1 })
        assertNotEquals(a.id, b.id)
        assertNotEquals(PageSeals.seal(a, 1, 2).anchor, PageSeals.seal(b, 1, 2).anchor)
    }

    @Test
    fun the_page_seal_changes_with_the_page_the_count_the_id_and_the_wallet() {
        val w = wallets.first { it.passphrase.isEmpty() }
        val s = stamp(w)
        val seals = listOf(
            PageSeals.seal(s, 1, 2), PageSeals.seal(s, 2, 2), PageSeals.seal(s, 1, 3),
            PageSeals.seal(stamp(w, time + 1000), 1, 2),
            PageSeals.seal(s.id, 1, 2, wallets.first { it.passphrase.isEmpty() && it.walletSeal != w.walletSeal }.walletSeal.code),
            PageSeals.seal(s.id, 1, 2, null),
        )
        assertEquals(seals.size, seals.map { it.anchor }.toSet().size)
        assertEquals(seals.size, seals.map { InkanPixels.hash(it) }.toSet().size, "the pictures differ too")
        assertTrue(seals.all { it.kind == "ss:page" })
    }

    @Test
    fun no_word_key_or_secret_is_in_the_derivation() {
        for (w in wallets) {
            val s = stamp(w)
            val inputs = listOf(
                PrintIds.material(s.walletRef, time, rnd),
                PageSeals.data(s.id, 1, 2, s.walletRef), PageSeals.data(s.id, 3, 3, s.walletRef),
            ).joinToString("\n")
            val secrets = w.words + w.words.windowed(3).map { it.joinToString(" ") } +
                listOf(w.xprv, w.xpub, w.account.xpub(), Hex.encode(w.account.pubKey), w.address, w.addressSeal.code) +
                (if (w.passphrase.isNotEmpty()) listOf(w.passphrase) else emptyList())
            for (x in secrets) assertFalse(inputs.contains(x), "${w.id}: '$x' is in the derivation")
            assertTrue(Regex("[A-Z2-9]{8}\\|\\d+\\|\\d+\\|([0-9a-f]{16}|-)").matches(PageSeals.data(s.id, 1, 2, s.walletRef)))
        }
    }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun g11_sheet_page_gold() {
        val root = JsonReader.parseObject(File(PrintFixtures.goldDir(), "g11-sheet-page.json").readText(Charsets.UTF_8))
        val prints = root["prints"] as List<Map<String, Any?>>
        assertEquals(10, prints.size)
        for (p in prints) {
            val ref = p["wallet_ref"] as String?
            val w = PrintFixtures.wallet(p["wallet"] as String)
            assertEquals(ref, PrintStamp.forWallet(w.walletSeal, w.passphrase.isNotEmpty()), w.id)
            val millis = (p["time_millis"] as Number).toLong()
            val random = Hex.decode(p["random_hex"] as String)
            assertEquals(p["print_id_input"], PrintIds.material(ref, millis, random))
            val id = PrintIds.make(ref, millis, random)
            assertEquals(p["print_id"], id, w.id)
            for (pg in p["pages"] as List<Map<String, Any?>>) {
                val page = (pg["page"] as Number).toInt()
                val count = (pg["of"] as Number).toInt()
                assertEquals(pg["data"], PageSeals.data(id, page, count, ref))
                val seal = PageSeals.seal(id, page, count, ref)
                assertEquals(pg["anchor"], seal.anchor, "${w.id} page $page")
                assertEquals(pg["short_code"], seal.code)
                assertEquals(PageSeals.KIND, seal.kind)
                assertEquals(pg["pixels_sha256"], G11Pixels.hash(seal.anchor), "${w.id} page $page picture")
            }
        }
        val cards = root["receive_cards"] as List<Map<String, Any?>>
        assertEquals(10, cards.size)
        for (c in cards) {
            assertEquals(null, c["wallet_ref"])
            val millis = (c["time_millis"] as Number).toLong()
            val random = Hex.decode(c["random_hex"] as String)
            assertEquals(c["print_id_input"], PrintIds.material(null, millis, random))
            val id = PrintIds.make(null, millis, random)
            assertEquals(c["print_id"], id)
            val seal = PageSeals.seal(id, 1, 1, null)
            assertEquals(c["anchor"], seal.anchor)
            assertEquals(c["pixels_sha256"], G11Pixels.hash(seal.anchor))
        }
        for (x in root["extra_pages"] as List<Map<String, Any?>>) {
            val seal = PageSeals.seal(x["print_id"] as String, (x["page"] as Number).toInt(), (x["of"] as Number).toInt(), x["wallet_ref"] as String?)
            assertEquals(x["anchor"], seal.anchor)
            assertEquals(x["pixels_sha256"], G11Pixels.hash(seal.anchor))
        }
    }
}

private object InkanPixels {
    fun hash(s: io.github.rexstarbsv.simplysats.core.model.Seal): String =
        Hex.encode(MessageDigest.getInstance("SHA-256").digest(io.github.rexstarbsv.simplysats.core.data.InkanSealProvider.rgb(s).map { it.toByte() }.toByteArray()))
}
