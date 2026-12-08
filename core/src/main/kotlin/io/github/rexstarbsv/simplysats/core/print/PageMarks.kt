// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.print

/** Puts the Print ID line, the page seal and the line that says what that seal is on every page of a document, at one fixed place at the foot of the page. */
object PageMarks {
    const val SEAL_SIDE = 24.0
    const val SIZE = 7.5
    private const val GAP = 8.0
    private const val LABEL_TOP = 13.0

    /** The mark sits in the bottom margin, this far from the paper edge, so a sheet in any language keeps its room. */
    const val EDGE = 24.0

    /** The top of the mark: nothing else on a page reaches below it. */
    fun top(paper: Paper): Double = paper.heightPt - EDGE - SEAL_SIDE

    fun line(stamp: PrintStamp, page: Int, count: Int, t: SheetTexts): String =
        "${t.lPrint} ${stamp.id}, ${t.lPage} $page ${t.lOf} $count"

    fun stamped(doc: PrintDocument, stamp: PrintStamp, t: SheetTexts = SheetTexts.ENGLISH): PrintDocument {
        val count = doc.pages.size
        return PrintDocument(
            doc.pages.mapIndexed { i, p ->
                val sealBox = Box(PrintSheets.MARGIN, top(p.paper), SEAL_SIDE, SEAL_SIDE)
                val textX = sealBox.right + GAP
                val width = p.paper.widthPt - PrintSheets.MARGIN - textX
                val textBox = Box(textX, sealBox.y + 2, width, SIZE * 1.4)
                val labelBox = Box(textX, sealBox.y + LABEL_TOP, width, SealLabels.SIZE * 1.4)
                PrintPage(
                    p.paper, p.name,
                    p.items + SealItem(sealBox, PageSeals.seal(stamp, i + 1, count)) +
                        TextItem(textBox, listOf(line(stamp, i + 1, count, t)), SIZE, Tone.MUTED) +
                        TextItem(labelBox, listOf(t.lSealPage), SealLabels.SIZE, Tone.MUTED),
                    p.secret,
                )
            },
        )
    }
}
