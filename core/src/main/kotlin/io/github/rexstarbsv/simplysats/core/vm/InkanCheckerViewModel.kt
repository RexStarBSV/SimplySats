// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vm

import io.github.rexstarbsv.simplysats.core.check.CheckResult
import io.github.rexstarbsv.simplysats.core.check.CheckerPrefill
import io.github.rexstarbsv.simplysats.core.check.InkanChecker
import io.github.rexstarbsv.simplysats.core.print.PageSeals
import io.github.rexstarbsv.simplysats.core.print.PrintIds

enum class CheckMode { ANY, SHEET }

/** [kind] is a reserved kind, or null for the typed [otherKind]. Nothing here is a secret, and none of it is kept past the screen. */
data class CheckerState(
    val mode: CheckMode = CheckMode.ANY,
    val kind: String? = "",
    val otherKind: String = "",
    val data: String = "",
    val hex: Boolean = false,
    val printId: String = "",
    val page: String = "",
    val pages: String = "",
    val wallet: String = "",
    val result: CheckResult = CheckResult.Idle,
) {
    override fun toString(): String = "CheckerState(mode=$mode)"
}

/**
 * The Inkan Checker: what is typed is turned into a seal on every change, and nothing is stored or sent. [thisWallet] is the
 * wallet seal code the open wallet's printed pages carry, or null when its pages carry none (a 25th word wallet).
 */
class InkanCheckerViewModel(private val thisWallet: () -> String?) : Store<CheckerState>(CheckerState()), Wipeable {
    private fun change(f: (CheckerState) -> CheckerState) = update { s -> f(s).let { it.copy(result = compute(it)) } }

    private fun compute(s: CheckerState): CheckResult = when (s.mode) {
        CheckMode.ANY -> {
            val kind = s.kind ?: s.otherKind
            if (s.kind == null && s.otherKind.isEmpty()) CheckResult.Idle
            else if (s.hex) InkanChecker.hex(kind, s.data) else InkanChecker.text(kind, s.data)
        }
        CheckMode.SHEET -> InkanChecker.sheetPage(s.printId, s.page, s.pages, s.wallet)
    }

    fun setMode(m: CheckMode) = change { it.copy(mode = m) }
    fun setKind(kind: String?) = change { it.copy(kind = kind) }
    fun setOtherKind(t: String) = change { it.copy(otherKind = t) }
    fun setData(t: String) = change { it.copy(data = t) }
    fun setHex(on: Boolean) = change { it.copy(hex = on) }
    fun setPrintId(t: String) = change { it.copy(printId = t) }
    fun setPage(t: String) = change { it.copy(page = t) }
    fun setPages(t: String) = change { it.copy(pages = t) }
    fun setWallet(t: String) = change { it.copy(wallet = t) }

    /**
     * Fills the screen from a seal the app holds the data of. A page seal goes to Sheet page with its four values; any other kind
     * goes to Any Inkan seal with the kind (a reserved one, else typed in Other kind) and the data as text.
     */
    fun prefill(p: CheckerPrefill) = change {
        val page = if (p.kind == PageSeals.KIND) pageFields(p.data) else null
        if (page != null) {
            CheckerState(mode = CheckMode.SHEET, printId = page[0], page = page[1], pages = page[2], wallet = page[3])
        } else {
            val reserved = p.kind in InkanChecker.RESERVED
            CheckerState(mode = CheckMode.ANY, kind = if (reserved) p.kind else null, otherKind = if (reserved) "" else p.kind, data = p.data, hex = false)
        }
    }

    /** The four typed values of a page seal's data `ID|n|m|ref`: the Print ID with its hyphen, the page, the page count and the wallet code or none. */
    private fun pageFields(data: String): List<String>? {
        val parts = data.split(PageSeals.SEPARATOR)
        if (parts.size != 4 || parts[0].length != 8) return null
        val ref = if (parts[3] == PageSeals.NO_REF) InkanChecker.NONE else "ik1" + parts[3]
        val id = parts[0].substring(0, 4) + "-" + parts[0].substring(4)
        return if (PrintIds.isValid(id)) listOf(id, parts[1], parts[2], ref) else null
    }

    /** Fills the wallet field with the seal code the open wallet's pages carry, or none. */
    fun useThisWallet() = setWallet(thisWallet() ?: InkanChecker.NONE)

    override fun wipe() = update { CheckerState() }
}
