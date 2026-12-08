// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.check

import inkan.Inkan
import inkan.SealV3
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.JsonReader
import io.github.rexstarbsv.simplysats.core.data.InkanSealProvider
import io.github.rexstarbsv.simplysats.core.model.Seal
import io.github.rexstarbsv.simplysats.core.print.G11Pixels
import io.github.rexstarbsv.simplysats.core.print.PageSeals
import io.github.rexstarbsv.simplysats.core.print.PrintFixtures
import io.github.rexstarbsv.simplysats.core.vm.CheckMode
import io.github.rexstarbsv.simplysats.core.vm.InkanCheckerViewModel
import java.io.File
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.test.fail

class InkanCheckerTest {
    private fun drawn(r: CheckResult): CheckResult.Drawn = assertIs<CheckResult.Drawn>(r)

    private fun rejected(r: CheckResult): Rejection = assertIs<CheckResult.Rejected>(r).rejection

    private fun pixels(s: Seal): String =
        Hex.encode(MessageDigest.getInstance("SHA-256").digest(InkanSealProvider.rgb(s).map { it.toByte() }.toByteArray()))

    private fun vectorFile(name: String): File {
        var d: File? = File(System.getProperty("user.dir")).absoluteFile
        while (d != null) {
            val f = File(d, "inkan/src/test/resources/test-vectors/$name")
            if (f.isFile) return f
            d = d.parentFile
        }
        fail("$name not found")
    }

    @Suppress("UNCHECKED_CAST")
    private fun vectors(name: String): Map<String, Any?> = JsonReader.parseObject(vectorFile(name).readText())

    // ---- BRC-145 test vectors ------------------------------------------------------------------

    @Test
    fun tv1_and_tv2_anchors_codes_and_pictures() {
        val hello = drawn(InkanChecker.text("", "Hello"))
        assertEquals("ae63a28a7b3fbae640f24ab4003d285a453e5493b89741326a7fbcc36a2a6a44", hello.seal.anchor)
        assertEquals("ik1ae63a28a7b3fbae6", hello.seal.code)
        assertEquals("ik1ae63a28a7b3fbae640f24ab4003d285a453e5493b89741326a7fbcc36a2a6a44", hello.seal.fullCode)
        assertEquals(48, hello.cells)
        assertEquals("84d8d92167a91a139b00e804519d8e5ea3d0ad720394fc3aa5559ce3733a8a6b", pixels(hello.seal))
        val address = drawn(InkanChecker.text("address", "1BvBMSEYstWetqTFn5Au4m4GFg7xJaNVN2"))
        assertEquals("12cf1aaca7ef50793d990e94c9ae889af6f9e8fdfc28b2f9a72d4028bde05dcd", address.seal.anchor)
        assertEquals(72, address.cells)
        assertEquals("e41a237845f172634c2a59846557aa45cfcff8c7d142cd5b2ac36d54b7e48596", pixels(address.seal))
    }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun every_vector_of_the_inkan_standard_is_reproduced() {
        val list = (vectors("vectors.json")["inkan"] as Map<String, Any?>)["vectors"] as List<Map<String, Any?>>
        assertTrue(list.size >= 5)
        for (v in list) {
            val kind = v["kind"] as String
            val r = drawn(InkanChecker.text(kind, v["data_utf8"] as String))
            assertEquals(v["rgb888_sha256"], pixels(r.seal), "$kind ${v["data_utf8"]}")
            val seed = Hex.encode(Inkan.seed(v["data_utf8"] as String, kind))
            assertEquals(v["seed_hex"], seed)
        }
    }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun the_open_and_reserved_kinds_resolve_to_the_pinned_cells() {
        val kinds = vectors("seal-v3-vectors.json")["kinds"] as Map<String, Map<String, Any?>>
        assertTrue(kinds.size >= 19)
        for ((kind, geometry) in kinds) {
            val r = drawn(InkanChecker.text(kind, "x"))
            assertEquals((geometry["cells"] as Number).toInt(), r.cells, kind)
        }
        assertEquals(24, drawn(InkanChecker.text("acme:invoice@t3", "x")).cells)
        assertEquals(72, drawn(InkanChecker.text("acme:vault@t1", "x")).cells)
        assertEquals(48, drawn(InkanChecker.text("myapp:thing", "x")).cells)
    }

    @Test
    fun the_reserved_table_of_the_standard_is_the_one_offered() {
        val table = mapOf(
            "" to 48, "identity" to 48, "account" to 48, "address" to 72, "vault" to 72, "signer" to 72, "contract" to 72,
            "code" to 24, "report" to 24, "collection" to 24, "backup" to 24, "custom/24" to 24, "custom/48" to 48, "custom/72" to 72,
        )
        assertEquals(table.keys.toList(), InkanChecker.RESERVED)
        for ((kind, cells) in table) assertEquals(cells, drawn(InkanChecker.text(kind, "x")).cells, kind)
    }

    @Test
    fun the_tier_suffix_selects_72_48_or_24_cells_and_defaults_to_48() {
        assertEquals(72, drawn(InkanChecker.text("shop:order@t1", "7")).cells)
        assertEquals(48, drawn(InkanChecker.text("shop:order@t2", "7")).cells)
        assertEquals(24, drawn(InkanChecker.text("shop:order@t3", "7")).cells)
        assertEquals(48, drawn(InkanChecker.text("shop:order", "7")).cells)
        assertEquals(48, drawn(InkanChecker.text("shop:order@t4", "7")).cells)
        val a = drawn(InkanChecker.text("shop:order@t1", "7")).seal.anchor
        val b = drawn(InkanChecker.text("shop:order@t3", "7")).seal.anchor
        assertNotEquals(a, b, "the tier is part of the kind, so of the anchor")
    }

    @Test
    fun tv4_normalisation_of_kind_and_data() {
        val composed = "caf\u00E9"
        val decomposed = "cafe\u0301"
        assertEquals("ik188858a890fa01bf5a463e0e4ca0181d18fe261f34799fe5c5d0ab76e0647f6af", drawn(InkanChecker.text("caf\u00E9", "x")).seal.fullCode)
        assertEquals(drawn(InkanChecker.text("caf\u00E9", "x")).seal.fullCode, drawn(InkanChecker.text("cafe\u0301", "x")).seal.fullCode)
        assertEquals("ik17288300319e48fa900f4c3f938e938fa4a8c6966f33a8cc8cde58ddd498b3bd1", drawn(InkanChecker.text("", decomposed)).seal.fullCode)
        assertEquals("ik17288300319e48fa900f4c3f938e938fa4a8c6966f33a8cc8cde58ddd498b3bd1", drawn(InkanChecker.text("", composed)).seal.fullCode)
        assertEquals("ik191d9326afef7acdb46684756ccb7db2ec0329cafd74a03a95c567a4aeba3dbe6", drawn(InkanChecker.hex("", "63 61 66 65 cc 81")).seal.fullCode)
    }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun the_picture_rules_take_the_kind_as_typed_as_the_standard_pins() {
        val rows = vectors("normalization-vectors.json")["derivation_layer"] as List<Map<String, Any?>>
        val kinds = mapOf("NFC" to "caf\u00E9@t2", "NFD" to "cafe\u0301@t2")
        for (row in rows) {
            val r = drawn(InkanChecker.text(kinds.getValue(row["kind_form"] as String), "Hello"))
            assertEquals(row["rgb_sha256"], pixels(r.seal), row["kind_form"] as String)
            assertEquals((row["resolve"] as List<Number>)[0].toInt(), r.cells)
        }
        assertEquals(
            drawn(InkanChecker.text(kinds.getValue("NFC"), "Hello")).seal.anchor,
            drawn(InkanChecker.text(kinds.getValue("NFD"), "Hello")).seal.anchor,
            "one anchor for both forms",
        )
    }

    @Test
    fun tv5_the_length_prefix_keeps_kind_and_data_apart() {
        assertEquals("ik1b49a32c4d99c6b80b331223166711da0a91105d1aea989430b8dc22e073c97fd", drawn(InkanChecker.text("address", "X")).seal.fullCode)
        assertEquals("ik13780ad6190697cc754df1159766f9c9781aa610529d0654a197a9a31c691a7f7", drawn(InkanChecker.text("", "addressX")).seal.fullCode)
    }

    @Test
    fun the_hex_option_hashes_the_bytes_and_text_hashes_the_typed_characters() {
        val bytes = drawn(InkanChecker.hex("code", "00FF 10ab\n7f"))
        assertEquals(Hex.encode(Inkan.digest(byteArrayOf(0, -1, 0x10, -85, 0x7f), "code")), bytes.seal.anchor)
        assertEquals(bytes.seal.anchor, drawn(InkanChecker.hex("code", "00ff10ab7f")).seal.anchor)
        val asText = drawn(InkanChecker.text("code", "00ff10ab7f"))
        assertNotEquals(bytes.seal.anchor, asText.seal.anchor)
    }

    // ---- the repo's own gold vectors -----------------------------------------------------------

    @Suppress("UNCHECKED_CAST")
    @Test
    fun g6_wallet_and_address_seals_are_reproduced() {
        val rows = JsonReader.parseObject(File(PrintFixtures.goldDir(), "g6-seals.json").readText())["seals"] as List<Map<String, Any?>>
        assertEquals(10, rows.size)
        for (row in rows) {
            val wallet = drawn(InkanChecker.text("account", row["account_pubkey_hex"] as String))
            assertEquals(row["wallet_anchor"], wallet.seal.anchor, row["wallet"] as String)
            assertEquals(row["wallet_short_code"], wallet.seal.code)
            assertEquals(row["wallet_rgb_sha256"], pixels(wallet.seal))
            val address = drawn(InkanChecker.text("address", row["receive_address_0"] as String))
            assertEquals(row["address_anchor"], address.seal.anchor, row["wallet"] as String)
            assertEquals(row["address_short_code"], address.seal.code)
            assertEquals(row["address_rgb_sha256"], pixels(address.seal))
        }
    }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun g11_every_page_seal_is_reproduced() {
        val root = JsonReader.parseObject(File(PrintFixtures.goldDir(), "g11-sheet-page.json").readText(Charsets.UTF_8))
        var checked = 0
        for (p in root["prints"] as List<Map<String, Any?>>) {
            for (pg in p["pages"] as List<Map<String, Any?>>) {
                val r = drawn(InkanChecker.sheetPage(p["print_id"] as String, "${pg["page"]}", "${pg["of"]}", (p["wallet_ref"] as String?) ?: "none"))
                assertEquals(pg["anchor"], r.seal.anchor, "${p["wallet"]} page ${pg["page"]}")
                assertEquals(pg["short_code"], r.seal.code)
                assertEquals(pg["pixels_sha256"], G11Pixels.hash(r.seal.anchor))
                assertEquals(PageSeals.KIND, r.seal.kind)
                checked++
            }
        }
        for (c in root["receive_cards"] as List<Map<String, Any?>>) {
            val r = drawn(InkanChecker.sheetPage(c["print_id"] as String, "1", "1", "none"))
            assertEquals(c["anchor"], r.seal.anchor)
            assertEquals(c["pixels_sha256"], G11Pixels.hash(r.seal.anchor))
            checked++
        }
        for (x in root["extra_pages"] as List<Map<String, Any?>>) {
            val r = drawn(InkanChecker.sheetPage(x["print_id"] as String, "${x["page"]}", "${x["of"]}", (x["wallet_ref"] as String?) ?: "none"))
            assertEquals(x["anchor"], r.seal.anchor)
            assertEquals(x["pixels_sha256"], G11Pixels.hash(r.seal.anchor))
            checked++
        }
        assertTrue(checked >= 25, "every page of the file was checked, not a sample: $checked")
    }

    /** The first two-page print of the gold file with a wallet seal code: its Print ID, wallet code and the two page seal codes. */
    @Suppress("UNCHECKED_CAST")
    private class GoldPrint(val id: String, val wallet: String, val code1: String, val code2: String)

    @Suppress("UNCHECKED_CAST")
    private fun goldPrint(): GoldPrint {
        val root = JsonReader.parseObject(File(PrintFixtures.goldDir(), "g11-sheet-page.json").readText(Charsets.UTF_8))
        val p = (root["prints"] as List<Map<String, Any?>>).first { it["wallet_ref"] != null && (it["pages"] as List<*>).size >= 2 }
        val pages = p["pages"] as List<Map<String, Any?>>
        return GoldPrint(p["print_id"] as String, p["wallet_ref"] as String, pages[0]["short_code"] as String, pages[1]["short_code"] as String)
    }

    @Test
    fun a_page_seal_is_the_same_whichever_screen_makes_it() {
        val g = goldPrint()
        val viaSheet = drawn(InkanChecker.sheetPage(g.id, "1", "2", g.wallet)).seal
        val viaAny = drawn(InkanChecker.text(PageSeals.KIND, PageSeals.data(g.id, 1, 2, g.wallet))).seal
        assertEquals(viaSheet, viaAny)
        assertEquals(g.code1, viaSheet.code)
    }

    @Test
    fun the_print_id_takes_lower_case_and_a_missing_dash() {
        val id = goldPrint().id
        val want = drawn(InkanChecker.sheetPage(id, "1", "2", "none")).seal
        val bare = id.replace("-", "")
        for (typed in listOf(id.lowercase(), bare, bare.lowercase(), "  $id ", id.substring(0, 5).lowercase() + id.substring(5))) {
            assertEquals(want, drawn(InkanChecker.sheetPage(typed, "1", "2", "none")).seal, typed)
        }
        assertEquals(want, drawn(InkanChecker.sheetPage(id, " 01 ", "2", " NONE ")).seal)
        val wallet = goldPrint().wallet
        assertEquals(drawn(InkanChecker.sheetPage(id, "1", "2", wallet)).seal, drawn(InkanChecker.sheetPage(id, "1", "2", wallet.uppercase())).seal)
    }

    // ---- rejections: a plain reason and nothing drawn ------------------------------------------

    @Test
    fun a_kind_over_255_bytes_is_refused_after_normalisation() {
        assertEquals(Rejection(CheckField.KIND, CheckProblem.KIND_TOO_LONG), rejected(InkanChecker.text("k".repeat(256), "x")))
        assertIs<CheckResult.Drawn>(InkanChecker.text("k".repeat(255), "x"))
        assertEquals(CheckProblem.KIND_TOO_LONG, rejected(InkanChecker.text("\u00E9".repeat(128), "x")).problem)
        assertIs<CheckResult.Drawn>(InkanChecker.text("\u00E9".repeat(127), "x"))
        val decomposed = "e\u0301".repeat(100)
        assertEquals(300, decomposed.toByteArray(Charsets.UTF_8).size)
        assertEquals(200, Normalizer.normalize(decomposed, Normalizer.Form.NFC).toByteArray(Charsets.UTF_8).size)
        assertIs<CheckResult.Drawn>(InkanChecker.text(decomposed, "x"), "the limit is on the normalised kind")
        assertEquals(CheckProblem.KIND_TOO_LONG, rejected(InkanChecker.hex("k".repeat(256), "00")).problem)
    }

    @Test
    fun text_that_is_not_valid_utf8_is_refused_never_substituted() {
        val lone = "ab\uD800cd"
        assertEquals(Rejection(CheckField.KIND, CheckProblem.NOT_UTF8), rejected(InkanChecker.text(lone, "x")))
        assertEquals(Rejection(CheckField.DATA, CheckProblem.NOT_UTF8), rejected(InkanChecker.text("", lone)))
        assertEquals(Rejection(CheckField.DATA, CheckProblem.NOT_UTF8), rejected(InkanChecker.text("", "ab\uDC00")))
        assertEquals(Rejection(CheckField.DATA, CheckProblem.NOT_UTF8), rejected(InkanChecker.text("", "\uD800")))
        assertIs<CheckResult.Drawn>(InkanChecker.text("", "pair \uD83D\uDE00 ok"))
        assertNotEquals(
            drawn(InkanChecker.text("", "pair \uD83D\uDE00")).seal.anchor,
            drawn(InkanChecker.text("", "pair \uD83D\uDE01")).seal.anchor,
        )
    }

    @Test
    fun an_unassigned_code_point_is_refused_and_named() {
        assertEquals(Rejection(CheckField.DATA, CheckProblem.UNASSIGNED, "U+0378"), rejected(InkanChecker.text("", "a\u0378b")))
        assertEquals(Rejection(CheckField.KIND, CheckProblem.UNASSIGNED, "U+0378"), rejected(InkanChecker.text("k\u0378", "x")))
        assertIs<CheckResult.Drawn>(InkanChecker.text("", "a\uFDD0b"), "noncharacters are accepted")
        assertIs<CheckResult.Drawn>(InkanChecker.text("", "\uD83F\uDFFE"))
        assertIs<CheckResult.Drawn>(InkanChecker.hex("", "0378 03"), "binary data is never checked as text")
    }

    @Test
    fun bad_hex_is_refused_with_the_reason() {
        assertEquals(Rejection(CheckField.DATA, CheckProblem.HEX_ODD), rejected(InkanChecker.hex("", "abc")))
        assertEquals(Rejection(CheckField.DATA, CheckProblem.HEX_DIGIT), rejected(InkanChecker.hex("", "abcg")))
        assertEquals(CheckProblem.HEX_DIGIT, rejected(InkanChecker.hex("", "0x12")).problem)
        assertEquals(CheckProblem.HEX_DIGIT, rejected(InkanChecker.hex("", "\u0663\u0664")).problem, "Arabic-Indic digits are not hex")
        assertEquals(CheckProblem.HEX_DIGIT, rejected(InkanChecker.hex("", "ab,cd")).problem)
        assertEquals(CheckResult.Idle, InkanChecker.hex("", " \n "))
    }

    @Test
    fun a_bad_print_id_page_or_wallet_code_is_refused() {
        val bad = listOf("JPKS-G5S0", "JPKS-G5S1", "JPKS-G5SI", "JPKS-G5SO", "JPKS-G5S", "JPKS-G5S88", "JPKSG-5S8", "JP-KSG-5S8", "JPKS--G5S8", "JPKS G5S8", "ABCD-EFG!")
        for (id in bad) assertEquals(Rejection(CheckField.PRINT_ID, CheckProblem.PRINT_ID), rejected(InkanChecker.sheetPage(id, "1", "2", "none")), id)
        for (n in listOf("0", "-1", "+1", "1.5", "one", "3", "1e1", "\u0661")) {
            assertEquals(Rejection(CheckField.PAGE, CheckProblem.PAGE), rejected(InkanChecker.sheetPage("JPKS-G5S8", n, "2", "none")), n)
        }
        for (m in listOf("0", "-2", "x", "9999999999")) {
            assertEquals(Rejection(CheckField.PAGES, CheckProblem.PAGE), rejected(InkanChecker.sheetPage("JPKS-G5S8", "1", m, "none")), m)
        }
        for (w in listOf("ik1", "ik120a2d9aea481c1e", "ik120a2d9aea481c1e1f", "ik220a2d9aea481c1e1", "20a2d9aea481c1e1", "nope", "ik120a2d9aea481c1eg",
            "ik120a2d9aea481c1e17f0021938095b6380eeda9fbc5b56840039e6afb131c9b7b")) {
            assertEquals(Rejection(CheckField.WALLET, CheckProblem.WALLET), rejected(InkanChecker.sheetPage("JPKS-G5S8", "1", "2", w)), w)
        }
    }

    @Test
    fun nothing_is_drawn_until_every_sheet_field_is_filled() {
        assertEquals(CheckResult.Idle, InkanChecker.sheetPage("", "", "", ""))
        assertEquals(CheckResult.Idle, InkanChecker.sheetPage("JPKS-G5S8", "", "", ""))
        assertEquals(CheckResult.Idle, InkanChecker.sheetPage("JPKS-G5S8", "1", "2", ""))
        assertEquals(CheckResult.Idle, InkanChecker.sheetPage("", "1", "2", "none"))
        assertEquals(CheckResult.Idle, InkanChecker.text("", ""))
        assertEquals(CheckResult.Idle, InkanChecker.hex("code", ""))
    }

    @Test
    fun no_input_makes_the_checker_throw() {
        val rnd = Random(145)
        val pieces = listOf("a", "Z", "0", " ", "|", "@t1", "@", ":", "\u00E9", "e\u0301", "\uD83D\uDE00", "\uD800", "\uDC00", "\u0378", "\uFDD0", "\u0000", "-", "ik1", "none", "\n", "99999999999")
        repeat(3000) {
            fun noise() = (0 until rnd.nextInt(12)).joinToString("") { pieces[rnd.nextInt(pieces.size)] }
            InkanChecker.text(noise(), noise())
            InkanChecker.hex(noise(), noise())
            InkanChecker.sheetPage(noise(), noise(), noise(), noise())
        }
    }

    // ---- the screen's state ---------------------------------------------------------------------

    @Test
    fun the_result_follows_every_character_typed() {
        val vm = InkanCheckerViewModel { null }
        assertEquals(CheckResult.Idle, vm.state.result)
        val seen = ArrayList<String>()
        var typed = ""
        for (c in "Hello, seal") {
            typed += c
            vm.setData(typed)
            assertEquals(InkanChecker.text("", typed), vm.state.result, typed)
            seen += drawn(vm.state.result).seal.anchor
        }
        assertEquals(seen.size, seen.toSet().size, "each character changes the seal")
        vm.setData("")
        assertEquals(CheckResult.Idle, vm.state.result)
    }

    @Test
    fun the_kind_choice_and_the_typed_kind_both_drive_the_result() {
        val vm = InkanCheckerViewModel { null }
        vm.setData("1BvBMSEYstWetqTFn5Au4m4GFg7xJaNVN2")
        vm.setKind("address")
        assertEquals("ik112cf1aaca7ef50793d990e94c9ae889af6f9e8fdfc28b2f9a72d4028bde05dcd", drawn(vm.state.result).seal.fullCode)
        vm.setKind(null)
        assertEquals(CheckResult.Idle, vm.state.result, "other kind with nothing typed")
        val cells = ArrayList<Int>()
        for (kind in listOf("acme:invoice@", "acme:invoice@t", "acme:invoice@t1", "acme:invoice@t3", "acme:invoice@t")) {
            vm.setOtherKind(kind)
            assertEquals(InkanChecker.text(kind, "1BvBMSEYstWetqTFn5Au4m4GFg7xJaNVN2"), vm.state.result)
            cells += drawn(vm.state.result).cells
        }
        assertEquals(listOf(48, 48, 72, 24, 48), cells)
        vm.setOtherKind("k".repeat(256))
        assertEquals(CheckProblem.KIND_TOO_LONG, rejected(vm.state.result).problem)
        vm.setHex(true)
        vm.setOtherKind("code")
        assertEquals(CheckProblem.HEX_DIGIT, rejected(vm.state.result).problem)
        vm.setData("00ff")
        assertEquals(InkanChecker.hex("code", "00ff"), vm.state.result)
    }

    @Test
    fun the_sheet_page_updates_as_each_field_is_typed_and_this_wallet_fills_the_code_or_none() {
        val g = goldPrint()
        val mine = InkanCheckerViewModel { g.wallet }
        mine.setMode(CheckMode.SHEET)
        assertEquals(CheckResult.Idle, mine.state.result)
        mine.setPrintId(g.id.lowercase())
        mine.setPage("1")
        mine.setPages("2")
        assertEquals(CheckResult.Idle, mine.state.result)
        mine.useThisWallet()
        assertEquals(g.wallet, mine.state.wallet)
        assertEquals(g.code1, drawn(mine.state.result).seal.code)
        mine.setPage("2")
        mine.setPages("1")
        assertEquals(CheckProblem.PAGE, rejected(mine.state.result).problem)
        mine.setPages("2")
        assertEquals(g.code2, drawn(mine.state.result).seal.code)
        val pass = InkanCheckerViewModel { null }
        pass.setMode(CheckMode.SHEET)
        pass.useThisWallet()
        assertEquals("none", pass.state.wallet)
    }

    @Test
    fun the_screen_keeps_nothing_after_it_is_left() {
        val vm = InkanCheckerViewModel { null }
        vm.setData("private note")
        vm.setMode(CheckMode.SHEET)
        vm.setPrintId("JPKS-G5S8")
        assertFalse(vm.state.toString().contains("private note") || vm.state.toString().contains("JPKS"), "not in a log line")
        vm.wipe()
        assertEquals(io.github.rexstarbsv.simplysats.core.vm.CheckerState(), vm.state)
        assertEquals("", vm.state.data)
    }

    @Test
    fun the_checker_uses_only_the_engine_and_no_io() {
        val src = File("src/main/kotlin/io/github/rexstarbsv/simplysats/core")
        for (name in listOf("check/InkanChecker.kt", "vm/InkanCheckerViewModel.kt")) {
            val text = File(src, name).readText()
            for (banned in listOf("java.net", "java.io", "javax.net", "Services", "Clipboard", "SharedPreferences", "File(")) {
                assertFalse(text.contains(banned), "$name mentions $banned")
            }
        }
        assertEquals(SealV3.CANVAS, InkanSealProvider.canvas)
    }
}
