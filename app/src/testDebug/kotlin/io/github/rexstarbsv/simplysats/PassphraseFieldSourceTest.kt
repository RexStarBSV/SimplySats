// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** Source checks: a 25th word or BIP38 passphrase is typed with the passphrase field kind, so a composed word made at setup can be typed again. */
class PassphraseFieldSourceTest {
    private val ui = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui")

    @Test
    fun everyFieldLabelledAsThePassphraseIsAPassphraseField() {
        val lines = ui.listFiles()!!.filter { it.extension == "kt" }.flatMap { f ->
            f.readLines().filter { it.contains("AppField(") && (it.contains("R.string.passphrase)") || it.contains("R.string.import_passphrase)") || it.contains("R.string.restore_passphrase_again)") || it.contains("R.string.passphrase_again)")) }
                .map { f.name to it }
        }
        assertTrue("found only ${lines.size}", lines.size >= 12)
        for ((name, line) in lines) assertTrue("$name: $line", line.contains("FieldKind.PASSPHRASE"))
    }

    @Test
    fun theSetupPasswordStepsKeepTheScreenOn() {
        val src = File(ui, "SetupScreens.kt").readText()
        val set = src.substringAfter("private val KEEP_ON_STEPS = setOf(").substringBefore(")")
        assertTrue(set.contains("SetupStep.PASSWORD") && set.contains("SetupStep.STRENGTHEN"))
    }
}
