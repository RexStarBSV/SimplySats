// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Source checks for the print dialog guard; there is no device here. */
class PrintGuardWiringTest {
    private val main = File("src/main/kotlin/io/github/rexstarbsv/simplysats")

    @Test
    fun printJobsHoldTheirOwnGuardReleasedWhenTheJobEnds() {
        val src = File(main, "ui/PrintScreen.kt").readText()
        assertFalse(src.contains("picker."))
        assertTrue(src.contains("printJob.tryStart(secret = false)"))
        assertTrue(src.contains("printJob.tryStart(secret = true"))
        assertTrue(src.contains("printJob.finish(); vm.finished()"))
    }

    @Test
    fun theReceiveCardPrintHoldsThePrintGuardToo() {
        val src = File(main, "ui/AppRoot.kt").readText()
        val block = src.substringAfter("is Route.Address ->").substringBefore("Route.Xpub")
        assertTrue(block.contains("holder.printJob.tryStart(secret = false)"))
        assertTrue(block.contains("startPrint(context, job, printer.receiveJob(e)) { holder.printJob.finish() }"))
        for (f in File(main, "ui").listFiles()!!.filter { it.extension == "kt" }) {
            val t = f.readText()
            val starts = Regex("\\bstartPrint\\(").findAll(t).count() - Regex("fun startPrint\\(").findAll(t).count()
            assertTrue("${f.name}: every startPrint begins the guard", starts == Regex("printJob\\.tryStart\\(").findAll(t).count())
        }
    }

    @Test
    fun theSessionLocksOnAnExpiredPrintAndCarriesTheReminder() {
        val src = File(main, "AppSession.kt").readText()
        assertTrue(src.contains("picker.holding() || printJob.holding()"))
        assertTrue(src.contains("printJob.expired()"))
        assertTrue(src.contains("if (printJob.takeReminder()) printReminderDue = true"))
        val root = File(main, "ui/AppRoot.kt").readText()
        assertTrue(root.contains("printVm.showReminder()"))
        assertTrue(root.contains("if (holder.printReminderDue) nav.navigate(Route.Print)"))
    }

    @Test
    fun theScreenGoingOffHasItsOwnLockAndTheOpenDialogLosesTheSecretPage() {
        val activity = File(main, "MainActivity.kt").readText()
        assertTrue(activity.contains("Intent.ACTION_SCREEN_OFF) holder.session.onScreenOff()"))
        assertTrue(File(main, "ui/PrintScreen.kt").readText().contains("printJob.onLock(sheet::drop)"))
        val adapter = File(main, "print/SheetPrinting.kt").readText()
        val drop = adapter.substringAfter("fun drop() {").substringBefore("}")
        assertTrue(drop.contains("builder = null") && drop.contains("document = null"))
        assertTrue(adapter.contains("if (doc == null || attrs == null) return callback.onWriteFailed(null)"))
    }
}
