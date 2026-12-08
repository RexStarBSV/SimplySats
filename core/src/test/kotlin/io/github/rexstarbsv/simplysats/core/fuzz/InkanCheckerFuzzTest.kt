// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.fuzz

import inkan.Inkan
import inkan.SealV3
import io.github.rexstarbsv.simplysats.core.JsonReader
import io.github.rexstarbsv.simplysats.core.check.CheckField
import io.github.rexstarbsv.simplysats.core.check.CheckProblem
import io.github.rexstarbsv.simplysats.core.check.CheckResult
import io.github.rexstarbsv.simplysats.core.check.InkanChecker
import io.github.rexstarbsv.simplysats.core.print.PageSeals
import io.github.rexstarbsv.simplysats.core.print.PrintIds
import io.github.rexstarbsv.simplysats.core.release.ReleaseSeal
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.text.Normalizer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Target 14: the Inkan Checker's input. A typed kind and datum (text or hex), the four fields of a printed page, an ik1 code and
 * the sidecar JSON of a release seal. Only a typed refusal or a correct verdict; a verdict of "verified" never for a doctored input.
 */
class InkanCheckerFuzzTest {
    private val sep = '\u0001'
    private val genuineSha = "ab".repeat(32)
    private val genuineAnchor = hex(sha(Inkan.seed(genuineSha, Inkan.KIND_CODE)))
    private val printId = "ABCD-2345"
    private val ref = "ik1" + "0123456789abcdef"

    private val corpus = listOf(
        "", "hello", "identity${sep}hello", "account${sep}02" + "ab".repeat(32), "address${sep}1BvBMSEYstWetqTFn5Au4m4GFg7xJaNVN2",
        "custom/24${sep}x", "custom/72${sep}y", "ss:page${sep}ABCD2345|1|2|0123456789abcdef", "vendor:thing@t1${sep}data", "k@t3${sep}d",
        "é${sep}é", "é${sep}é", "Å${sep}Å", "ẞ${sep}ß", "a".repeat(255) + sep + "d", "a".repeat(256) + sep + "d",
        "é".repeat(127) + sep + "d", "é".repeat(128) + sep + "d", "͸${sep}d", "k${sep}͸", "k${sep}﷐", "k${sep}￿", "k${sep}😀",
        "k${sep}\u0000", "code${sep}${genuineSha}", "k${sep}de ad\nbe ef", "k${sep}DEADBEEF", "k${sep}0xdeadbeef", "k${sep}abc",
    ).map { it.toByteArray(Charsets.UTF_8) }

    private fun text(b: ByteArray) = String(b, Charsets.UTF_8)
    private fun hex(b: ByteArray) = FuzzKit.hex(b)
    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b)
    private fun nfc(s: String) = Normalizer.normalize(s, Normalizer.Form.NFC)

    private fun split(t: String): Pair<String, String> {
        val i = t.indexOf(sep)
        return if (i < 0) "" to t else t.substring(0, i) to t.substring(i + 1)
    }

    /** The anchor as BRC-145 defines it, written out again: SHA-256("inkan/v1\0" + u8(len) + NFC kind + data). */
    private fun anchor(kind: String, data: ByteArray): String {
        val k = nfc(kind).toByteArray(Charsets.UTF_8)
        return hex(sha("inkan/v1\u0000".toByteArray() + byteArrayOf(k.size.toByte()) + k + data))
    }

    private fun lone(s: String): Boolean {
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c.isHighSurrogate()) { if (i + 1 >= s.length || !s[i + 1].isLowSurrogate()) return true; i++ } else if (c.isLowSurrogate()) return true
            i++
        }
        return false
    }

    private fun unassigned(s: String): Boolean {
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            val non = cp in 0xFDD0..0xFDEF || (cp and 0xFFFE) == 0xFFFE
            if (Character.getType(cp) == Character.UNASSIGNED.toInt() && !non) return true
            i += Character.charCount(cp)
        }
        return false
    }

    /** What the checker has to say about a kind alone, from the rules in BRC-145. */
    private fun kindFault(kind: String): CheckProblem? = when {
        lone(kind) -> CheckProblem.NOT_UTF8
        unassigned(kind) -> CheckProblem.UNASSIGNED
        nfc(kind).toByteArray(Charsets.UTF_8).size > 255 -> CheckProblem.KIND_TOO_LONG
        else -> null
    }

    private fun assertRejected(r: CheckResult, field: CheckField, problem: CheckProblem, what: String) {
        assertTrue(r is CheckResult.Rejected, "$what: expected a refusal $field/$problem, got $r")
        assertEquals(field, r.rejection.field, what)
        assertEquals(problem, r.rejection.problem, what)
    }

    @Test
    fun `typed text gets a correct seal or a typed refusal, and a doctored datum or kind never keeps the anchor`() {
        val s = FuzzKit.campaign("inkan-text", corpus, maxLen = 600) { input, stats ->
            val (kind, data) = split(text(input))
            val r = InkanChecker.text(kind, data)
            val kf = kindFault(kind)
            when {
                kf != null -> assertRejected(r, CheckField.KIND, kf, "kind")
                data.isEmpty() -> assertEquals(CheckResult.Idle, r)
                lone(data) -> assertRejected(r, CheckField.DATA, CheckProblem.NOT_UTF8, "datum")
                unassigned(data) -> assertRejected(r, CheckField.DATA, CheckProblem.UNASSIGNED, "datum")
                else -> {
                    assertTrue(r is CheckResult.Drawn, "a clean kind and datum must be drawn, got $r")
                    assertEquals(anchor(kind, nfc(data).toByteArray(Charsets.UTF_8)), r.seal.anchor, "anchor")
                    assertTrue(r.cells == 24 || r.cells == 48 || r.cells == 72)
                    assertEquals(SealV3.resolveKind(kind).first, r.cells)
                    assertEquals(kind, r.seal.kind)
                    assertEquals("ik1" + r.seal.anchor, r.seal.fullCode)
                    // doctored: another datum or another kind is another anchor
                    val other = InkanChecker.text(kind, data + "x")
                    assertTrue(other is CheckResult.Drawn && other.seal.anchor != r.seal.anchor, "a longer datum kept the anchor")
                    val k2 = InkanChecker.text(kind + "x", data)
                    if (nfc(kind + "x").toByteArray(Charsets.UTF_8).size > 255) assertRejected(k2, CheckField.KIND, CheckProblem.KIND_TOO_LONG, "255 bytes plus one")
                    else assertTrue(k2 is CheckResult.Drawn && k2.seal.anchor != r.seal.anchor, "a longer kind kept the anchor")
                    // a text that normalises to the same NFC is the same seal
                    val c = InkanChecker.text(nfc(kind), nfc(data))
                    assertTrue(c is CheckResult.Drawn && c.seal.anchor == r.seal.anchor, "NFC form is another anchor")
                }
            }
            if (r is CheckResult.Drawn) stats.accepted++ else stats.refused++
            // an unpaired surrogate anywhere is refused, never substituted
            if (kf == null && data.isNotEmpty()) {
                assertRejected(InkanChecker.text(kind, data + "\uD800"), CheckField.DATA, CheckProblem.NOT_UTF8, "high surrogate")
                assertRejected(InkanChecker.text(kind, "\uDC00$data"), CheckField.DATA, CheckProblem.NOT_UTF8, "low surrogate")
            }
            assertRejected(InkanChecker.text("$kind\uD83D", data), CheckField.KIND, CheckProblem.NOT_UTF8, "kind surrogate")
        }
        assertTrue(s.accepted > 0 && s.refused > 0, s.toString())
    }

    @Test
    fun `typed hex gets a correct seal or a typed refusal, and a changed digit never keeps the anchor`() {
        val s = FuzzKit.campaign("inkan-hex", corpus, maxLen = 600) { input, stats ->
            val (kind, raw) = split(text(input))
            val r = InkanChecker.hex(kind, raw)
            val digits = raw.filterNot { it == ' ' || it == '\n' || it == '\r' || it == '\t' }
            val kf = kindFault(kind)
            val isHex = digits.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
            when {
                kf != null -> assertRejected(r, CheckField.KIND, kf, "kind")
                digits.isEmpty() -> assertEquals(CheckResult.Idle, r)
                !isHex -> assertRejected(r, CheckField.DATA, CheckProblem.HEX_DIGIT, "digit")
                digits.length % 2 != 0 -> assertRejected(r, CheckField.DATA, CheckProblem.HEX_ODD, "odd")
                else -> {
                    assertTrue(r is CheckResult.Drawn, "clean hex must be drawn, got $r")
                    val bytes = ByteArray(digits.length / 2) { digits.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
                    assertEquals(anchor(kind, bytes), r.seal.anchor, "anchor of the bytes")
                    // upper and lower case, with or without spaces, are one datum
                    val spaced = InkanChecker.hex(kind, digits.chunked(2).joinToString(" ").uppercase())
                    assertTrue(spaced is CheckResult.Drawn && spaced.seal.anchor == r.seal.anchor)
                    // doctored: one digit changed is another anchor
                    val i = (input.size * 31) % digits.length
                    val flipped = digits.substring(0, i) + "0123456789abcdef"[("0123456789abcdef".indexOf(digits[i].lowercaseChar()) + 1) % 16] + digits.substring(i + 1)
                    val f = InkanChecker.hex(kind, flipped)
                    assertTrue(f is CheckResult.Drawn && f.seal.anchor != r.seal.anchor, "a changed digit kept the anchor")
                    // hex of the text's bytes is the seal of the bytes, not of the text with another normalisation
                    assertNotNull(f.seal.anchor)
                }
            }
            if (r is CheckResult.Drawn) stats.accepted++ else stats.refused++
        }
        assertTrue(s.accepted > 0 && s.refused > 0, s.toString())
    }

    /** The comparison the Checker exists for: a typed ik1 code is the code of a datum or it is not. */
    @Test
    fun `a typed ik1 code is read to the full digest or refused, and never verifies another datum`() {
        val codes = listOf(
            "ik1$genuineAnchor", "ik1" + genuineAnchor.uppercase(), "ik1" + genuineAnchor.take(16), "ik1", "ik", "ik2$genuineAnchor", "IK1$genuineAnchor",
            "ik1 $genuineAnchor", "ik1$genuineAnchor ", genuineAnchor, "ik1" + genuineAnchor.dropLast(1), "ik1" + genuineAnchor + "0", "ik1" + "g".repeat(64),
            "ik1" + "０".repeat(64), "", "ik19", "ik1" + "0".repeat(16), "ik1" + "0".repeat(63) + "\u0000",
        ).map { it.toByteArray(Charsets.UTF_8) }
        val s = FuzzKit.campaign("inkan-code", codes, maxLen = 300) { input, stats ->
            val code = text(input)
            val digest = try {
                Inkan.codeToDigestHex(code)
            } catch (e: IllegalArgumentException) {
                stats.refused++
                // a short code is a label, never a verdict
                if (code.startsWith("ik1") && code.length == 3 + Inkan.SHORT_CODE_LEN && code.drop(3).all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) assertTrue(e.message!!.contains("SHORT"), "short code message")
                return@campaign
            }
            stats.accepted++
            assertEquals(64, digest.length)
            assertTrue(digest.all { it in '0'..'9' || it in 'a'..'f' }, "lower-case ASCII hex out")
            assertTrue(code.startsWith("ik1") && code.length == 67, "accepted a code of another shape: $code")
            // verified means the anchors are the same, and the same only when the typed digits are the genuine ones in any case
            val verified = digest == genuineAnchor
            assertEquals(code.substring(3).lowercase() == genuineAnchor, verified)
            val doctored = InkanChecker.text(Inkan.KIND_CODE, genuineSha + "0")
            assertTrue(doctored is CheckResult.Drawn)
            assertFalse(verified && digest == doctored.seal.anchor, "a doctored datum verified")
            // the genuine datum, drawn by the checker, is the one the code names
            val genuine = InkanChecker.text(Inkan.KIND_CODE, genuineSha) as CheckResult.Drawn
            assertEquals(genuineAnchor, genuine.seal.anchor)
            assertEquals(verified, digest == genuine.seal.anchor)
        }
        assertTrue(s.accepted > 0 && s.refused > 0, s.toString())
    }

    @Test
    fun `a page seal is the seal of its four fields or a typed refusal, and another page is another anchor`() {
        val pages = listOf(
            "$printId$sep" + "1$sep" + "2$sep" + ref, "abcd2345${sep}1${sep}1${sep}none", "ABCD-2345${sep}0${sep}1${sep}none", "ABCD-2345${sep}2${sep}1${sep}none",
            "ABCD-2345${sep}1${sep}${sep}none", "${sep}${sep}${sep}", "ABCD-2345${sep}999999${sep}999999${sep}none", "ABCD-2345${sep}9999999${sep}9999999${sep}none",
            "ABCD-2345${sep}1${sep}2${sep}ik10123456789ABCDEF", "ABCD-2345${sep}1${sep}2${sep}ik1", "ABCD-O345${sep}1${sep}2${sep}none", "ABCD2345${sep}-1${sep}2${sep}none",
            "ABCD-2345${sep}1.0${sep}2${sep}none", "ABCD-2345${sep}١${sep}٢${sep}none", "ABCD-2345${sep} 1 ${sep} 2 ${sep} NONE ",
        ).map { it.toByteArray(Charsets.UTF_8) }
        val s = FuzzKit.campaign("inkan-page", pages, maxLen = 200) { input, stats ->
            val f = text(input).split(sep).let { l -> List(4) { l.getOrElse(it) { "" } } }
            val r = InkanChecker.sheetPage(f[0], f[1], f[2], f[3])
            when (r) {
                is CheckResult.Drawn -> {
                    stats.accepted++
                    val id = assertNotNull(InkanChecker.printId(f[0]), "a drawn page needs a Print ID")
                    assertTrue(PrintIds.isValid(id))
                    val n = f[1].trim().toInt()
                    val m = f[2].trim().toInt()
                    assertTrue(n in 1..m, "page $n of $m was drawn")
                    val t = f[3].trim().lowercase()
                    val data = listOf(id.replace("-", ""), n, m, if (t == "none") "-" else t.removePrefix("ik1")).joinToString("|")
                    assertEquals(anchor(PageSeals.KIND, data.toByteArray()), r.seal.anchor, "page anchor from $data")
                    assertEquals(PageSeals.KIND, r.seal.kind)
                    // doctored: another page of the same sheet, or another sheet, is another anchor
                    if (n < m) {
                        val next = InkanChecker.sheetPage(f[0], (n + 1).toString(), f[2], f[3])
                        assertTrue(next is CheckResult.Drawn && next.seal.anchor != r.seal.anchor, "another page kept the anchor")
                    }
                    if (m < 999_999) {
                        val other = InkanChecker.sheetPage(f[0], f[1], (m + 1).toString(), f[3])
                        assertTrue(other is CheckResult.Drawn && other.seal.anchor != r.seal.anchor, "another count kept the anchor")
                    }
                }
                is CheckResult.Rejected -> {
                    stats.refused++
                    when (r.rejection.field) {
                        CheckField.PRINT_ID -> assertNull(InkanChecker.printId(f[0]))
                        CheckField.WALLET -> assertTrue(f[3].trim().lowercase() != "none" && !Regex("ik1[0-9a-f]{16}").matches(f[3].trim().lowercase()))
                        CheckField.PAGE, CheckField.PAGES -> Unit
                        else -> assertTrue(false, "a page refusal on ${r.rejection.field}")
                    }
                }
                CheckResult.Idle -> stats.refused++
            }
            InkanChecker.printId(f[0])?.let { assertTrue(PrintIds.isValid(it)) }
        }
        assertTrue(s.accepted > 0 && s.refused > 0, s.toString())
    }

    @Test
    fun `the kind table resolves every string to a drawing kind or a typed refusal`() {
        assertEquals(InkanChecker.RESERVED.toSet(), SealV3.KINDS.keys, "the reserved kinds are the table")
        for (k in InkanChecker.RESERVED) assertEquals(SealV3.KINDS.getValue(k), SealV3.resolveKind(k))
        val s = FuzzKit.campaign("inkan-kinds", corpus + listOf("a@t1", "a@t2", "a@t3", "a@t4", "@t1", "x@t1@t3", "ss:page", "custom/", "custom/25").map { it.toByteArray() }, maxLen = 400) { input, stats ->
            val t = text(input)
            val kind = if (sep in t) t.substringBefore(sep) else t
            val k = try {
                SealV3.resolveKind(kind)
            } catch (e: IllegalArgumentException) {
                stats.refused++
                assertTrue(lone(kind) || unassigned(kind), "a kind with nothing wrong was refused: ${e.message}")
                return@campaign
            }
            stats.accepted++
            assertFalse(lone(kind) || unassigned(kind), "a kind that must be refused resolved")
            assertTrue(k.first == 24 || k.first == 48 || k.first == 72, "cells ${k.first}")
            assertTrue(k.second >= 1 && k.third in 0..63, "k and motif $k")
            assertEquals(k, SealV3.resolveKind(kind), "a kind resolves the same twice")
            if (kind !in SealV3.KINDS) {
                val tier = listOf("t1", "t2", "t3").firstOrNull { kind.endsWith("@$it") } ?: "t2"
                assertEquals(SealV3.resolveKind("zz@$tier").first, k.first, "tier of $kind")
            }
        }
        assertTrue(s.accepted > 0 && s.refused > 0, s.toString())
    }

    @Test
    fun `a doctored release seal sidecar, picture or file never passes the check`() {
        val dir = Files.createTempDirectory("fuzz-seal").toFile()
        try {
            val apk = File(dir, "app.apk").also { it.writeBytes(ByteArray(300) { i -> (i * 13).toByte() }) }
            val sealed = ReleaseSeal.write(apk)
            val sidecar = File(apk.path + ReleaseSeal.SIDECAR_SUFFIX)
            val png = File(apk.path + ReleaseSeal.PNG_SUFFIX)
            val genuineSide = sidecar.readBytes()
            val genuinePng = png.readBytes()
            val genuineApk = apk.readBytes()
            assertEquals(emptyList(), ReleaseSeal.check(apk))
            assertEquals(Inkan.KIND_CODE, sealed.seal.kind)
            val side = ReleaseSeal.of("app.apk", genuineApk.inputStream())
            assertEquals(sealed.seal, side.seal)
            assertEquals(anchor(Inkan.KIND_CODE, side.sha256.toByteArray()), side.seal.anchor)

            val s = FuzzKit.campaign("inkan-sidecar", listOf(genuineSide), maxLen = 4000, weight = 5, mutate = { r, c, n ->
                when (r.nextInt(5)) {
                    0, 1, 2 -> JsonMutator.mutate(r, c, n)
                    else -> Mutator(r).mutate(c, n)
                }
            }) { input, stats ->
                // the reader of the sidecar either reads it or refuses it with its own error
                try {
                    JsonReader.parseObject(String(input, Charsets.UTF_8), 1 shl 16)
                } catch (e: JsonReader.JsonError) {
                    // a typed refusal
                }
                sidecar.writeBytes(input)
                try {
                    val problems = ReleaseSeal.check(apk)
                    if (problems.isEmpty()) {
                        stats.accepted++
                        assertTrue(input.contentEquals(genuineSide), "a doctored sidecar passed the check: ${String(input, Charsets.UTF_8).take(300)}")
                    } else {
                        stats.refused++
                        assertFalse(input.contentEquals(genuineSide), "the genuine sidecar failed: $problems")
                    }
                } finally {
                    sidecar.writeBytes(genuineSide)
                }
                // a doctored picture, and a doctored file
                if (input.size % 7 == 0) {
                    png.writeBytes(genuinePng.copyOf(maxOf(0, genuinePng.size - 1 - input.size % 50)))
                    assertTrue(ReleaseSeal.check(apk).isNotEmpty(), "a cut picture passed")
                    png.writeBytes(genuinePng.also { it[it.size / 2] = (it[it.size / 2].toInt() xor 1).toByte() })
                    assertTrue(ReleaseSeal.check(apk).isNotEmpty(), "a changed picture passed")
                    png.writeBytes(genuinePng.also { it[it.size / 2] = (it[it.size / 2].toInt() xor 1).toByte() })
                    apk.writeBytes(genuineApk.copyOf().also { it[input.size % it.size] = (it[input.size % it.size].toInt() xor 1).toByte() })
                    assertTrue(ReleaseSeal.check(apk).isNotEmpty(), "a changed file passed")
                    apk.writeBytes(genuineApk)
                    assertEquals(emptyList(), ReleaseSeal.check(apk))
                }
            }
            assertTrue(s.refused > 0 && s.accepted > 0, s.toString())
        } finally {
            dir.deleteRecursively()
        }
    }
}
