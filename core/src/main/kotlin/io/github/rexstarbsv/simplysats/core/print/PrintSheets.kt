// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.print

import io.github.rexstarbsv.simplysats.core.Keygen
import io.github.rexstarbsv.simplysats.core.model.Seal

/** The words of the sheets, in one place so the tests and the gold file read the same strings. */
object PrintText {
    const val TITLE_FRONT = "SimplySats backup"
    const val TITLE_BACK = "Watch-only card"
    /** The heading of the card of a passphrase wallet, which prints on its own page and never on the back of the words. */
    const val TITLE_CARD_APART = "Keep this card apart from your recovery words"
    const val TAG_CARD = "CARD"
    const val SPACER = "This page is blank on purpose. It keeps the next page, the watch-only card, from being printed on the back of your recovery words."
    const val TITLE_PRINTED = "SimplySats backup, printed"
    const val TITLE_RECEIVE = "SimplySats receive card"

    const val SUB_FRONT = "Keep this sheet offline, private and dry."
    const val SUB_BACK = "Anyone who sees this card can see every payment of this wallet. Keep it private."
    const val SUB_PRINTED = "Opt-in. Anyone who sees this sheet can take everything."
    const val SUB_RECEIVE = "Pay only to this address."

    const val TAG_FRONT = "FRONT"
    const val TAG_BACK = "BACK"
    const val TAG_SECRET = "SECRET"
    const val TAG_RECEIVE = "RECEIVE"

    const val L_WALLET = "Wallet"
    const val L_SEAL = "Seal code"
    const val L_PATH = "Path"
    const val L_WORDS = "Words"
    const val L_PASSPHRASE = "Passphrase"
    const val L_CREATED = "Created"
    const val L_PRINTED = "Printed"
    const val L_PRINT = "Print"
    const val L_PAGE = "page"
    const val L_OF = "of"
    const val YES = "yes"
    const val NO = "no"
    const val NOT_PRINTED = "not printed"
    const val SEAL_OMITTED = "Seal not printed: this wallet uses a passphrase."

    const val H_WORDS = "Recovery words"
    const val H_RESTORE = "How to use this sheet"
    val STEPS_STANDARD = listOf(
        "Write each word in pencil, then in ink, and check each one twice.",
        "To restore, type the words into SimplySats or any standard wallet that lets you choose the path ${Keygen.PATH}.",
        "If you use a passphrase, store it apart from this sheet. Without it the words open a different, empty wallet.",
    )
    val STEPS_PRINTED = listOf(
        "Store this sheet like the words: offline, private and dry. Destroy any test print.",
        "To restore, type the words into SimplySats or any standard wallet that lets you choose the path ${Keygen.PATH}.",
        "A passphrase, if you use one, is never printed. Store it apart from this sheet.",
    )

    const val SCAN = "Scan with SimplySats on any phone to watch this wallet: receive and see the balance."
    const val MATCH = "Match the seal with the one on the front."
    const val CUT = "cut here for a receive card"
    const val PAY_ONLY = "Pay only to this address. Check its seal in the app before sending a large amount."

    const val XPRV_TITLE = "Private key (xprv)"
    const val XPRV_NONE_TITLE = "Private key not printed"
    const val XPRV_NONE_BODY = "This wallet uses a passphrase, which is not stored, so its private key cannot be made here. Restore from the words and your passphrase."
    const val XPRV_BODY = "Restores and spends this whole wallet, like the words. Store it as you store the words. Never photograph it."

    fun scanLine(passphraseWallet: Boolean): String = if (passphraseWallet) SCAN else "$SCAN $MATCH"

    fun shortAddress(address: String): String =
        if (address.length <= 11) address else address.take(4) + "..." + address.takeLast(4)
}

/** What the standard sheet knows. There is no field for a word, a seed, a passphrase or a private key. */
class SheetInput(
    val walletName: String,
    val wordCount: Int,
    val passphraseUsed: Boolean,
    /** The creation date as printed, or null to leave a line to fill in. */
    val created: String?,
    val xpub: String,
    /** The address of the receive card, or null to leave the card off (no address may be given out now: a sweep is still on its way). */
    val receiveAddress: String?,
    val walletSeal: Seal,
    val addressSeal: Seal?,
) {
    init {
        require(wordCount == 0 || wordCount in setOf(12, 15, 18, 21, 24)) { "12, 15, 18, 21 or 24 words, or 0 for a watch-only wallet" }
    }
}

/** The secrets of the opt-in sheet. Never the passphrase. [xprv] is null when the wallet has a passphrase and it is not at hand. */
class SecretInput(val words: List<String>, val xprv: String?, val printedDate: String)

object PrintSheets {
    const val MARGIN = 40.0
    private const val SEAL_BOX = 96.0
    private const val ICON = 34.0
    private const val COLS = 3

    /**
     * A standard wallet: the words sheet and, on its back, the watch-only card. A passphrase wallet: the words sheet, a
     * blank page, then the card on its own page, so that two-sided printing can never put the card on the back of the
     * words. A watch-only wallet has no words: the card alone (the no-seal card when it also uses a passphrase).
     */
    fun standard(i: SheetInput, paper: Paper, watchOnly: Boolean = false, t: SheetTexts = SheetTexts.ENGLISH): PrintDocument = PrintDocument(
        when {
            watchOnly && i.passphraseUsed -> listOf(card(i, paper, t))
            watchOnly -> listOf(back(i, paper, t))
            i.passphraseUsed -> listOf(front(i, paper, t), spacer(paper, t), card(i, paper, t))
            else -> listOf(front(i, paper, t), back(i, paper, t))
        },
    )

    /** Blank but for one line, between the words sheet and the card of a passphrase wallet. */
    fun spacer(paper: Paper, t: SheetTexts = SheetTexts.ENGLISH): PrintPage {
        val b = Builder(paper, t)
        b.para(MARGIN, MARGIN, b.cw, t.spacer, 9.0, Tone.MUTED)
        return PrintPage(paper, "spacer", b.items, secret = false)
    }

    /** The card of a passphrase wallet: its own page, headed to be kept apart from the words. */
    fun card(i: SheetInput, paper: Paper, t: SheetTexts = SheetTexts.ENGLISH): PrintPage {
        require(i.passphraseUsed) { "the separate card is for a passphrase wallet" }
        return cardPage(i, paper, t, "card", t.titleCardApart, 14.0, t.tagCard)
    }

    fun front(i: SheetInput, paper: Paper, t: SheetTexts = SheetTexts.ENGLISH): PrintPage {
        require(i.wordCount > 0) { "a watch-only wallet has no front" }
        val b = Builder(paper, t)
        b.header(t.titleFront, t.subFront, t.tagFront, Tone.AMBER)
        var y = b.identity(i, t.lCreated, i.created, printed = false, top = 104.0)
        y = b.wordGrid(i.wordCount, null, y + 22.0)
        b.steps(t.stepsStandard, y + 16.0)
        return PrintPage(paper, "front", b.items, secret = false)
    }

    /** The back of the words sheet of a standard wallet, or the only page of a watch-only one. */
    fun back(i: SheetInput, paper: Paper, t: SheetTexts = SheetTexts.ENGLISH): PrintPage {
        require(!i.passphraseUsed) { "a passphrase wallet's card is its own page, see card()" }
        return cardPage(i, paper, t, "back", t.titleBack, 17.0, t.tagBack)
    }

    private fun cardPage(i: SheetInput, paper: Paper, t: SheetTexts, name: String, title: String, titleSize: Double, tag: String): PrintPage {
        val b = Builder(paper, t)
        b.header(title, t.subBack, tag, Tone.AMBER, titleSize)
        val top = 104.0
        val h = 186.0
        b.items += RectItem(Box(MARGIN, top, b.cw, h), Tone.MUTED, radius = 8.0)
        b.items += QrItem(Box(MARGIN + 16, top + 16, 154.0, 154.0), i.xpub)
        val x = MARGIN + 16 + 154 + 22
        val rw = MARGIN + b.cw - 16 - x
        if (i.passphraseUsed) {
            b.items += TextItem(Box(x, top + 18, rw, 14.0), listOf(TextMeasure.fit(i.walletName, rw, 13.0, bold = true)), 13.0, Tone.INK, bold = true)
            b.para(x, top + 40, rw, t.sealOmitted, 9.0, Tone.MUTED)
        } else {
            b.items += SealItem(Box(x, top + 16, 72.0, 72.0), i.walletSeal)
            val nx = x + 72 + 14
            b.items += TextItem(Box(nx, top + 20, rw - 86, 16.0), listOf(TextMeasure.fit(i.walletName, rw - 86, 13.0, bold = true)), 13.0, Tone.INK, bold = true)
            b.items += TextItem(Box(nx, top + 42, rw - 86, 14.0), listOf(i.walletSeal.code), 10.0, Tone.MUTED, mono = true)
            b.para(nx, top + 60, rw - 86, t.lSealWallet, SealLabels.SIZE, Tone.MUTED)
        }
        b.para(x, top + 104, rw, t.scanLine(i.passphraseUsed), 9.5, Tone.INK)
        val cutY = top + h + 28
        b.items += LineItem(MARGIN, cutY, MARGIN + b.cw, cutY, Tone.MUTED, 0.8, dashed = true)
        b.items += TextItem(Box(MARGIN, cutY - 14, b.cw, 11.0), listOf(t.cut), 8.0, Tone.MUTED, align = Align.CENTER)
        if (i.receiveAddress != null && i.addressSeal != null) b.receiveCard(i.receiveAddress, i.addressSeal, cutY + 22)
        return PrintPage(paper, name, b.items, secret = false)
    }

    /** The opt-in printed variant. Words in the boxes, the account xprv as a QR. */
    fun printed(i: SheetInput, secret: SecretInput, paper: Paper, t: SheetTexts = SheetTexts.ENGLISH): PrintPage {
        require(secret.words.size == i.wordCount) { "the printed words must match the word count" }
        val b = Builder(paper, t)
        b.header(t.titlePrinted, t.subPrinted, t.tagSecret, Tone.RED)
        var y = b.identity(i, t.lPrinted, secret.printedDate, printed = true, top = 104.0)
        y = b.wordGrid(i.wordCount, secret.words, y + 14.0)
        val top = y + 10.0
        val h = 150.0
        b.items += RectItem(Box(MARGIN, top, b.cw, h), Tone.RED, strokeWidth = 1.6, radius = 6.0)
        if (secret.xprv != null) b.items += QrItem(Box(MARGIN + 14, top + 10, 130.0, 130.0), secret.xprv)
        val x = MARGIN + 14 + 130 + 18
        val rw = MARGIN + b.cw - 14 - x
        val title = if (secret.xprv != null) t.xprvTitle else t.xprvNoneTitle
        val body = if (secret.xprv != null) t.xprvBody else t.xprvNoneBody
        b.items += TextItem(Box(x, top + 16, rw, 15.0), listOf(title), 11.5, Tone.RED, bold = true)
        val bottom = b.para(x, top + 38, rw, body, 9.5, Tone.INK)
        b.items += TextItem(Box(x, bottom + 6, rw, 12.0), listOf(Keygen.PATH), 9.0, Tone.MUTED, mono = true)
        b.steps(t.stepsPrinted, top + h + 12)
        return PrintPage(paper, "printed", b.items, secret = true)
    }

    /** A page with only the receive card, for printing one address. */
    fun receiveCard(address: String, seal: Seal, paper: Paper, t: SheetTexts = SheetTexts.ENGLISH): PrintPage {
        val b = Builder(paper, t)
        b.header(t.titleReceive, t.subReceive, t.tagReceive, Tone.AMBER)
        b.receiveCard(address, seal, 112.0)
        return PrintPage(paper, "receive", b.items, secret = false)
    }

    private class Builder(val paper: Paper, val t: SheetTexts) {
        val items = ArrayList<Item>()
        val cw: Double = paper.widthPt - 2 * MARGIN

        /** Wide paper gives wider boxes but not different line breaks, so the text is the same on A4 and Letter. */
        private val slack: Double = cw - (Paper.A4.widthPt - 2 * MARGIN)

        fun para(x: Double, y: Double, w: Double, text: String, size: Double, tone: Tone, bold: Boolean = false): Double {
            val lines = TextMeasure.wrap(text, w - slack, size, bold)
            val leading = size * 1.35
            items += TextItem(Box(x, y, w, lines.size * leading), lines, size, tone, bold = bold, leading = leading)
            return y + lines.size * leading
        }

        fun header(title: String, sub: String, tag: String, tagTone: Tone, titleSize: Double = 17.0) {
            items += IconItem(Box(MARGIN, MARGIN, ICON, ICON))
            val tx = MARGIN + ICON + 12
            items += TextItem(Box(tx, MARGIN, cw - ICON - 12 - 80, 22.0), listOf(title), titleSize, Tone.INK, bold = true)
            items += TextItem(Box(tx, MARGIN + 22, cw - ICON - 12 - 80, 12.0), listOf(sub), 9.0, Tone.MUTED)
            val tagBox = Box(MARGIN + cw - 70, MARGIN + 8, 70.0, 19.0)
            items += RectItem(tagBox, tagTone, strokeWidth = 1.0, radius = 3.0)
            items += TextItem(Box(tagBox.x, tagBox.y + 4, tagBox.w, 12.0), listOf(tag), 9.0, tagTone, bold = true, align = Align.CENTER)
            items += LineItem(MARGIN, MARGIN + 46, MARGIN + cw, MARGIN + 46, Tone.AMBER, 2.0)
        }

        /** The seal at left and the field grid at right. Returns the bottom of the row. */
        fun identity(i: SheetInput, dateLabel: String, date: String?, printed: Boolean, top: Double): Double {
            if (i.passphraseUsed) {
                items += RectItem(Box(MARGIN, top, SEAL_BOX, SEAL_BOX), Tone.HAIRLINE, radius = 4.0, dashed = true)
                val lines = TextMeasure.wrap(t.sealOmitted, SEAL_BOX - 12, 8.0)
                items += TextItem(Box(MARGIN + 6, top + 30, SEAL_BOX - 12, lines.size * 10.4), lines, 8.0, Tone.MUTED, align = Align.CENTER)
            } else {
                items += SealItem(Box(MARGIN, top, SEAL_BOX, SEAL_BOX), i.walletSeal)
                para(MARGIN, top + SEAL_BOX + 3, cw, t.lSealWallet, SealLabels.SIZE, Tone.MUTED)
            }
            val gx = MARGIN + SEAL_BOX + 20
            val colW = (MARGIN + cw - gx - 16) / 2
            val cells = ArrayList<(Double, Double) -> Unit>()
            cells += { x, y -> field(x, y, colW, t.lWallet, TextMeasure.fit(i.walletName, colW, 11.0)) }
            if (!i.passphraseUsed) cells += { x, y -> field(x, y, colW, t.lSeal, i.walletSeal.code, mono = true) }
            cells += { x, y -> field(x, y, colW, t.lPath, Keygen.PATH, mono = true) }
            cells += { x, y -> field(x, y, colW, t.lWords, i.wordCount.toString()) }
            cells += { x, y -> if (printed) field(x, y, colW, t.lPassphrase, t.notPrinted) else passphraseField(x, y, colW) }
            cells += { x, y -> if (date != null) field(x, y, colW, dateLabel, date) else blankField(x, y, colW, dateLabel) }
            cells.forEachIndexed { n, draw -> draw(gx + (n % 2) * (colW + 16), top + (n / 2) * 34.0) }
            return top + SEAL_BOX
        }

        private fun label(x: Double, y: Double, w: Double, text: String) {
            items += TextItem(Box(x, y, w, 10.0), listOf(text), 7.5, Tone.MUTED)
        }

        private fun field(x: Double, y: Double, w: Double, label: String, value: String, mono: Boolean = false) {
            label(x, y, w, label)
            items += TextItem(Box(x, y + 11, w, 15.0), listOf(value), if (mono) 10.5 else 11.0, Tone.INK, mono = mono)
        }

        private fun blankField(x: Double, y: Double, w: Double, label: String) {
            label(x, y, w, label)
            items += LineItem(x, y + 24, x + w - 20, y + 24, Tone.INK, 0.8)
        }

        private fun passphraseField(x: Double, y: Double, w: Double) {
            label(x, y, w, t.lPassphrase)
            items += RectItem(Box(x, y + 13, 10.0, 10.0), Tone.INK, strokeWidth = 0.9)
            items += TextItem(Box(x + 15, y + 12, 26.0, 13.0), listOf(t.yes), 10.0, Tone.INK)
            items += RectItem(Box(x + 52, y + 13, 10.0, 10.0), Tone.INK, strokeWidth = 0.9)
            items += TextItem(Box(x + 67, y + 12, 26.0, 13.0), listOf(t.no), 10.0, Tone.INK)
        }

        /** Numbered boxes with an ink baseline, row by row, three columns. Returns the bottom. */
        fun wordGrid(count: Int, words: List<String>?, top: Double): Double {
            items += TextItem(Box(MARGIN, top, cw, 12.0), listOf(t.hWords), 9.0, Tone.AMBER, bold = true)
            val gap = 14.0
            val cellW = (cw - gap * (COLS - 1)) / COLS
            val cellH = 24.0
            val pitch = 30.0
            val gy = top + 18
            for (n in 0 until count) {
                val x = MARGIN + (n % COLS) * (cellW + gap)
                val y = gy + (n / COLS) * pitch
                items += RectItem(Box(x, y, cellW, cellH), Tone.HAIRLINE, strokeWidth = 1.0, radius = 3.0)
                val base = y + cellH - 6
                items += LineItem(x + 24, base, x + cellW - 6, base, Tone.INK, 0.8)
                items += TextItem(Box(x + 5, base - 8.0 * TextItem.BASELINE, 18.0, 10.0), listOf("${n + 1}"), 8.0, Tone.MUTED)
                if (words != null) {
                    items += TextItem(Box(x + 26, base - 10.5 * TextItem.BASELINE - 3, cellW - 32, 14.0), listOf(words[n]), 10.5, Tone.INK, mono = true)
                }
            }
            return gy + ((count - 1) / COLS) * pitch + cellH
        }

        fun steps(steps: List<String>, top: Double): Double {
            items += TextItem(Box(MARGIN, top, cw, 12.0), listOf(t.hRestore), 9.0, Tone.AMBER, bold = true)
            var y = top + 18
            steps.forEachIndexed { n, s ->
                items += TextItem(Box(MARGIN, y, 14.0, 12.0), listOf("${n + 1}."), 9.0, Tone.MUTED)
                y = para(MARGIN + 16, y, cw - 16, s, 9.0, Tone.INK) + 4
            }
            return y
        }

        fun receiveCard(address: String, seal: Seal, top: Double) {
            val h = 172.0
            items += RectItem(Box(MARGIN, top, cw, h), Tone.MUTED, radius = 8.0)
            items += QrItem(Box(MARGIN + 16, top + 16, 140.0, 140.0), address)
            val x = MARGIN + 16 + 140 + 22
            val rw = MARGIN + cw - 16 - x
            items += SealItem(Box(x, top + 16, 64.0, 64.0), seal)
            items += TextItem(Box(x + 78, top + 38, rw - 78, 18.0), listOf(PrintText.shortAddress(address)), 14.0, Tone.INK, bold = true, mono = true)
            items += TextItem(Box(x + 78, top + 58, rw - 78, 10.0), listOf(address), 8.0, Tone.INK, mono = true)
            para(x + 78, top + 71, rw - 78, t.lSealAddress, SealLabels.SIZE, Tone.MUTED)
            para(x, top + 104, rw, t.payOnly, 9.5, Tone.INK)
        }
    }
}
