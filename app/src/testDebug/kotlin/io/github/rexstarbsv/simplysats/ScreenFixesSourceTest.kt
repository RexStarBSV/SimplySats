// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Source checks (there is no device here) for screen behaviour that only a phone can show; see docs/reference/device-checks.md. */
class ScreenFixesSourceTest {
    private val ui = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui")

    private fun text(name: String) = File(ui, name).readText()

    @Test
    fun theScannerLetsTheCameraGoWhenItLeavesTheScreen() {
        val scan = text("QrScanScreen.kt")
        val preview = scan.substringAfter("private fun CameraPreview(")
        assertTrue(preview.contains("DisposableEffect(Unit)"))
        assertTrue(preview.contains("onDispose"))
        assertTrue(preview.contains("clearAnalyzer()"))
        assertTrue(preview.contains("unbind("))
        assertTrue(preview.contains("executor.shutdown()"))
        assertTrue(preview.contains("hold.closed"))
    }

    @Test
    fun theTorStartingPanelTakesTheTouchesItCovers() {
        val panel = text("NetworkUi.kt").substringAfter("fun TorStartingPanel(").substringBefore("Column(")
        assertTrue(panel.contains("pointerInput(Unit) {}"))
    }

    @Test
    fun theScreenStaysOnWhileWordsOrARestoreAreInProgress() {
        val setup = text("SetupScreens.kt")
        val steps = setup.substringAfter("private val KEEP_ON_STEPS = setOf(").substringBefore(")\n")
        for (s in listOf("WORDS", "GATE", "RESTORE_WORDS", "RESTORE_SEAL", "RESTORE_SCAN")) assertTrue(s, steps.contains("SetupStep.$s"))
        assertTrue(setup.contains("if (st.step in KEEP_ON_STEPS) KeepScreenOn()"))
        assertTrue(setup.contains("R.string.setup_stopped"))
    }

    @Test
    fun aMoneyFigureIsNeverClippedToOneLine() {
        assertFalse(text("HistoryScreen.kt").contains("maxLines"))
        val balance = text("HomeScreen.kt").substringAfter("private fun BalanceBlock(").substringBefore("FiatFigureText(fiat")
        assertFalse(balance.contains("maxLines"))
    }

    @Test
    fun theRecipientFieldNeverAutoCorrects() {
        val call = text("SendScreens.kt").substringAfter("R.string.send_address_label").substringBefore("Muted(")
        assertTrue("the private field neither corrects nor suggests", call.contains("kind = FieldKind.ADDRESS"))
        assertTrue(io.github.rexstarbsv.simplysats.core.model.FieldPolicy.rules(io.github.rexstarbsv.simplysats.core.model.FieldKind.ADDRESS).noSuggestions)
        assertTrue(text("Components.kt").contains("KeyboardOptions(keyboardType = keyboard, autoCorrect = autoCorrect)"))
    }

    @Test
    fun theLongDialogsScrollAndTheEraseFieldComesFirst() {
        assertTrue(text("HomeScreen.kt").substringAfter("private fun WalletPicker(").contains("verticalScroll(rememberProbedScroll("))
        assertTrue(text("DamagedWallets.kt").contains("verticalScroll(rememberProbedScroll("))
        assertTrue(text("Components.kt").substringAfter("fun <T> ChoiceDialog(").substringBefore("fun ListRow").contains("verticalScroll(rememberProbedScroll("))
        val erase = text("UnreadableScreens.kt").substringAfter("AlertDialog(")
        assertTrue(erase.contains("verticalScroll(rememberProbedScroll("))
        assertTrue(erase.indexOf("R.string.erase_phrase_label") < erase.indexOf("R.string.cannot_open_erase_lock"))
    }

    @Test
    fun noStringPromisesAChangePinStep() {
        val strings = File("src/main/res/values/strings.xml").readText()
        assertFalse(strings.contains("before this lock is changed"))
        assertFalse(strings.contains("or the lock is changed"))
    }

    private fun res(name: String) = File("src/main/res/$name").readText()

    @Test
    fun theScreenStaysOnWhileASweepAnImportOrTheTorStartWaits() {
        val sweep = text("SweepScreens.kt")
        assertTrue(sweep.contains("if (st.phase in SWEEP_KEEP_ON) KeepScreenOn()"))
        assertTrue(sweep.contains("if (st.phase in IMPORT_KEEP_ON) KeepScreenOn()"))
        val sweepSet = sweep.substringAfter("SWEEP_KEEP_ON = setOf(").substringBefore(")\n")
        for (p in listOf("INPUT", "PASSPHRASE", "DECRYPTING", "LOOKING", "SENDING", "UNSEEN")) assertTrue(p, sweepSet.contains("SweepPhase.$p"))
        val importSet = sweep.substringAfter("IMPORT_KEEP_ON = setOf(").substringBefore(")\n")
        for (p in listOf("INPUT", "CONFIRM", "SCANNING", "SENDING", "UNSEEN")) assertTrue(p, importSet.contains("ImportPhase.$p"))
        assertTrue(text("NetworkUi.kt").substringAfter("fun TorStartingPanel(").substringBefore("Column(").contains("KeepScreenOn()"))
        assertTrue(text("SendScreens.kt").contains("if (busy) KeepScreenOn()"))
    }

    @Test
    fun theScreenStaysOnWhileWordsOrAPhraseAreCopiedByHand() {
        assertTrue(text("ChangeLevelScreens.kt").contains("if (st.step == LevelStep.WORDS || st.working) KeepScreenOn()"))
        val file = text("BackupFileScreens.kt")
        assertTrue(file.contains("if (st.phase in EXPORT_KEEP_ON) KeepScreenOn()"))
        val set = file.substringAfter("EXPORT_KEEP_ON = setOf(").substringBefore(")\n")
        for (p in listOf("PHRASE", "PHRASE_CONFIRM", "WORKING")) assertTrue(p, set.contains("ExportPhase.$p"))
        assertTrue(text("MoreScreens.kt").substringAfter("fun BackupScreen(").contains("if (st.words != null) KeepScreenOn()"))
    }

    @Test
    fun theTorPanelHidesTheScreenUnderItFromAccessibilityAndFocus() {
        val root = text("AppRoot.kt")
        assertTrue(root.contains("clearAndSetSemantics {}"))
        assertTrue(root.contains("canFocus = false"))
        assertTrue(root.indexOf("Screens(holder, onExit, onFingerprint)") > root.indexOf("val torPanel"))
    }

    @Test
    fun ticksAreOneNamedControlAndTheFieldsHaveANameForAScreenReader() {
        val tick = text("Components.kt").substringAfter("fun TickRow(").substringBefore("fun WarningCard(")
        assertTrue(tick.contains("toggleable(") && tick.contains("Role.Checkbox") && tick.contains("onCheckedChange = null"))
        assertTrue(text("SendScreens.kt").contains("TickRow(ticked, onTick, stringResource(R.string.paymail_basic_tick))"))
        assertTrue(text("ServersScreens.kt").contains("TickRow(ticked, onTick, stringResource(R.string.send_one_source_tick))"))
        assertFalse(text("SendScreens.kt").contains("Checkbox("))
        assertTrue(text("PrivateField.kt").contains("et.contentDescription = label"))
    }

    @Test
    fun theAmberTopBarCarriesItsOwnInkNotTheButtonInk() {
        for (f in listOf("AddressScreens.kt", "HomeScreen.kt")) {
            assertFalse(f, text(f).contains("colorScheme.onPrimary,") || text(f).contains("colorScheme.onPrimary)"))
            assertTrue(f, text(f).contains("LocalSatsColors.current.onBrand"))
        }
    }

    @Test
    fun theNavigationBarIsNeverWhiteOnCream() {
        // the base themes are dark from the first frame, so no bar is drawn light over a dark window
        for (f in listOf("values/themes.xml", "values-v27/themes.xml", "values-v31/themes.xml")) {
            val t = res(f)
            assertFalse(f, t.contains("windowLightNavigationBar\">true"))
            assertFalse(f, t.contains("windowLightStatusBar\">true"))
        }
    }

    @Test
    fun theLicenceTextsAreLaidOutALineAtATimeInAScrollingWindow() {
        val more = text("MoreScreens.kt").substringAfter("private fun LegalRow(").substringBefore("fun AboutScreen(")
        assertTrue(more.contains("LazyColumn") && more.contains("AlertDialog("))
        assertFalse(more.contains("InfoCard"))
    }

    @Test
    fun theManifestKeepsTheLayoutLeftToRightAndResizesForTheKeyboard() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android:supportsRtl=\"false\""))
        assertTrue(manifest.contains("android:windowSoftInputMode=\"adjustResize\""))
        assertTrue(File("src/main/kotlin/io/github/rexstarbsv/simplysats/MainActivity.kt").readText().contains("AppLocale.wrap(newBase)"))
        assertTrue(File("src/main/kotlin/io/github/rexstarbsv/simplysats/app/AppLocale.kt").readText().contains("LanguageChoice.textLocale("))
    }

    @Test
    fun theCheckerShowsTheLengthOfTheDataAndNotesAnInvisibleEdge() {
        val checker = text("InkanCheckerScreen.kt")
        assertTrue(checker.contains("R.string.checker_data_count") && checker.contains("CheckerText.hasInvisibleEdge(data)"))
    }

    @Test
    fun aFieldThatWipesItselfWhenHiddenDoesNotReportTheWipeAndShowsTheValueAgain() {
        val body = text("PrivateField.kt").substringAfter("override fun onWindowVisibilityChanged").substringBefore("override fun onTextContextMenuItem")
        assertTrue(body.contains("tag = \"\"\n"))
        assertTrue(body.indexOf("tag = \"\"") < body.indexOf("setText(\"\")"))
        assertTrue(body.contains("setText(valueNow)"))
    }

    @Test
    fun theOwnWalletPickIsClosedWhileTheRefreshRuns() {
        val send = text("SendScreens.kt")
        assertTrue(send.contains("{ pickingOwn = true }, enabled = !st.working)"))
        assertTrue(send.contains("if (!st.working) d?.let { offMain { vm.chooseOwnWallet(it) } }"))
    }

    @Test
    fun theLeftBehindClipLookEndsOnceADescriptionWasRead() {
        val body = text("AddressClipboard.kt").substringAfter("private fun adoptLeftBehind(").substringBefore("private fun manager")
        assertTrue(body.indexOf("looked = true") in 0 until body.indexOf("description.extras"))
        val tried = body.substringAfter("try {").substringBefore("} catch (e: RuntimeException)")
        for (read in listOf("primaryClipDescription", "description.extras", "getString(", "containsKey(", "getLong(")) assertTrue(read, tried.contains(read))
        assertTrue(body.substringAfter("catch (e: RuntimeException)").contains("looked = true"))
    }
}
