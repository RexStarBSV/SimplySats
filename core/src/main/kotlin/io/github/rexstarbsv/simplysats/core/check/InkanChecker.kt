// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.check

import inkan.Inkan
import inkan.SealV3
import io.github.rexstarbsv.simplysats.core.model.Seal
import io.github.rexstarbsv.simplysats.core.print.PageSeals
import io.github.rexstarbsv.simplysats.core.print.PrintIds
import java.text.Normalizer
import java.util.Locale

/** The input a rejection belongs to. */
enum class CheckField { KIND, DATA, PRINT_ID, PAGE, PAGES, WALLET }

enum class CheckProblem { KIND_TOO_LONG, NOT_UTF8, UNASSIGNED, HEX_ODD, HEX_DIGIT, PRINT_ID, PAGE, WALLET }

/** [detail] is the offending code point as U+XXXX for [CheckProblem.UNASSIGNED], empty otherwise. */
data class Rejection(val field: CheckField, val problem: CheckProblem, val detail: String = "")

sealed interface CheckResult {
    /** Nothing to compute yet: a field is still empty. */
    data object Idle : CheckResult

    /** [cells] is the cell count the kind draws with (72, 48 or 24). */
    data class Drawn(val seal: Seal, val cells: Int) : CheckResult

    data class Rejected(val rejection: Rejection) : CheckResult
}

/**
 * Computes the Inkan seal of what a person types, exactly as BRC-145 says and as the engine under `inkan/` does: the kind and
 * a text datum are NFC-normalised, a kind over 255 bytes, text that is not valid UTF-8 and text with a code point this phone's
 * Unicode tables leave unassigned are refused and nothing is drawn. The kind goes to the picture rules as typed (the standard
 * hashes it for the picture without normalising), and to the anchor normalised, as every other implementation does.
 * Everything here is pure: no network, no storage, nothing typed is kept.
 */
object InkanChecker {
    /** The kinds BRC-145 reserves, in the order of its table. The first is the empty kind. */
    val RESERVED: List<String> = listOf(
        "", "identity", "account", "address", "vault", "signer", "contract", "code", "report", "collection", "backup",
        "custom/24", "custom/48", "custom/72",
    )

    const val KIND_MAX_BYTES = 255

    /** The word a person types for a page whose seal carries no wallet seal code. */
    const val NONE = "none"

    private fun firstProblem(text: String, field: CheckField): Rejection? {
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c.isHighSurrogate()) {
                if (i + 1 >= text.length || !text[i + 1].isLowSurrogate()) return Rejection(field, CheckProblem.NOT_UTF8)
                i++
            } else if (c.isLowSurrogate()) {
                return Rejection(field, CheckProblem.NOT_UTF8)
            }
            i++
        }
        i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            if (Character.getType(cp) == Character.UNASSIGNED.toInt() && !isNoncharacter(cp)) {
                return Rejection(field, CheckProblem.UNASSIGNED, "U+" + "%04X".format(Locale.ROOT, cp))
            }
            i += Character.charCount(cp)
        }
        return null
    }

    private fun isNoncharacter(cp: Int) = cp in 0xFDD0..0xFDEF || (cp and 0xFFFE) == 0xFFFE

    private fun kindProblem(kind: String): Rejection? {
        firstProblem(kind, CheckField.KIND)?.let { return it }
        val bytes = Normalizer.normalize(kind, Normalizer.Form.NFC).toByteArray(Charsets.UTF_8).size
        return if (bytes > KIND_MAX_BYTES) Rejection(CheckField.KIND, CheckProblem.KIND_TOO_LONG) else null
    }

    private fun drawn(kind: String, anchor: ByteArray): CheckResult =
        CheckResult.Drawn(Seal(kind, inkan.Hex.encode(anchor)), SealV3.resolveKind(kind).first)

    /** The seal of [data] as text under [kind]. Empty data is not computed (the screen asks for something to be typed). */
    fun text(kind: String, data: String): CheckResult {
        kindProblem(kind)?.let { return CheckResult.Rejected(it) }
        if (data.isEmpty()) return CheckResult.Idle
        firstProblem(data, CheckField.DATA)?.let { return CheckResult.Rejected(it) }
        return drawn(kind, Inkan.digest(data, kind))
    }

    /** The seal of binary data typed as hex (spaces and line breaks between digits are ignored), never normalised. */
    fun hex(kind: String, hex: String): CheckResult {
        kindProblem(kind)?.let { return CheckResult.Rejected(it) }
        val digits = hex.filterNot { it == ' ' || it == '\n' || it == '\r' || it == '\t' }
        if (digits.isEmpty()) return CheckResult.Idle
        if (digits.any { inkan.Hex.nibble(it) < 0 }) return CheckResult.Rejected(Rejection(CheckField.DATA, CheckProblem.HEX_DIGIT))
        if (digits.length % 2 != 0) return CheckResult.Rejected(Rejection(CheckField.DATA, CheckProblem.HEX_ODD))
        return drawn(kind, Inkan.digest(inkan.Hex.decode(digits), kind))
    }

    /** A Print ID as typed: lower case and a missing dash are accepted. Null when it is not one. */
    fun printId(typed: String): String? {
        val t = typed.trim().uppercase(Locale.ROOT)
        val id = when {
            '-' !in t -> if (t.length == 8) t.substring(0, 4) + "-" + t.substring(4) else return null
            else -> t
        }
        return id.takeIf { PrintIds.isValid(it) }
    }

    private fun whole(text: String): Int? = text.trim().takeIf { it.isNotEmpty() && it.length <= 6 && it.all { c -> c in '0'..'9' } }?.toInt()

    /** The wallet reference as typed: a seal short code or none. */
    private class Ref(val code: String?)

    private fun walletRef(typed: String): Ref? {
        val t = typed.trim().lowercase(Locale.ROOT)
        return when {
            t == NONE -> Ref(null)
            runCatching { PrintIds.requireRef(t) }.isSuccess -> Ref(t)
            else -> null
        }
    }

    /** The page seal the printed page shows, from the four fields as typed. */
    fun sheetPage(printId: String, page: String, pages: String, wallet: String): CheckResult {
        if (printId.isBlank() && page.isBlank() && pages.isBlank() && wallet.isBlank()) return CheckResult.Idle
        val id = printId(printId)
        if (printId.isNotBlank() && id == null) return CheckResult.Rejected(Rejection(CheckField.PRINT_ID, CheckProblem.PRINT_ID))
        val n = whole(page)
        if (page.isNotBlank() && (n == null || n < 1)) return CheckResult.Rejected(Rejection(CheckField.PAGE, CheckProblem.PAGE))
        val m = whole(pages)
        if (pages.isNotBlank() && (m == null || m < 1)) return CheckResult.Rejected(Rejection(CheckField.PAGES, CheckProblem.PAGE))
        if (n != null && m != null && n > m) return CheckResult.Rejected(Rejection(CheckField.PAGE, CheckProblem.PAGE))
        val ref = walletRef(wallet)
        if (wallet.isNotBlank() && ref == null) return CheckResult.Rejected(Rejection(CheckField.WALLET, CheckProblem.WALLET))
        if (id == null || n == null || m == null || ref == null) return CheckResult.Idle
        val seal = PageSeals.seal(id, n, m, ref.code)
        return CheckResult.Drawn(seal, SealV3.resolveKind(seal.kind).first)
    }
}
