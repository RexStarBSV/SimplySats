// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.print

import java.io.File
import javax.imageio.ImageIO

/** Writes the sample wallet's pages as SVG and PNG files. Run with `gradle :core:printPreview`. Debug tooling only. */
object PrintPreview {
    private fun write(out: File, name: String, page: PrintPage) {
        File(out, "$name.svg").writeText(SvgRenderer.render(page))
        ImageIO.write(PngRenderer.render(page), "png", File(out, "$name.png"))
    }

    @JvmStatic
    fun main(args: Array<String>) {
        val out = File(args[0]).also { it.mkdirs() }
        val sample = PrintFixtures.wallet("W24-B")
        val passphrase = PrintFixtures.wallet("W24-E")
        for (paper in Paper.values()) {
            val tag = paper.name.lowercase()
            val doc = PrintSheets.standard(sample.input(), paper)
            write(out, "standard-front-$tag", doc.pages[0])
            write(out, "standard-back-$tag", doc.pages[1])
            write(out, "optin-printed-$tag", PrintSheets.printed(sample.input(), sample.secret(), paper))
            val pass = PrintSheets.standard(passphrase.input(), paper)
            write(out, "passphrase-front-$tag", pass.pages[0])
            write(out, "passphrase-spacer-$tag", pass.pages[1])
            write(out, "passphrase-card-$tag", pass.pages[2])
            write(out, "receive-card-$tag", PrintSheets.receiveCard(sample.address, sample.addressSeal, paper))
        }
        println("Wrote ${out.listFiles()!!.size} files to $out")
    }
}
