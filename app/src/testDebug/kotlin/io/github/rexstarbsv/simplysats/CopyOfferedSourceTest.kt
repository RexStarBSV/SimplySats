// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Seal codes, addresses, PayMail names and payment links offer a long-press copy through the one copy helper; secrets never do. */
class CopyOfferedSourceTest {
    private val ui = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui")
    private fun src(name: String) = File(ui, name).readText()

    @Test
    fun theHelperUsesTheOneCopyHelperAndAnAccessibilityAction() {
        val h = src("CopyActions.kt")
        assertTrue(h.contains("AddressClipboard.copy(context, text, kind)"))
        assertTrue(h.contains("customActions"))
        assertFalse(h.contains("SelectionContainer"))
        assertFalse(h.contains("setPrimaryClip"))
    }

    @Test
    fun everySealCodeDisplayOffersCopy() {
        assertTrue(src("Components.kt").contains("Text(seal.code, Modifier.copySealCode(seal)"))
        assertTrue(src("HomeScreen.kt").contains("Text(a.seal.code, Modifier.copySealCode(a.seal)"))
        assertTrue(src("SetupScreens.kt").contains("Modifier.copySealCode(it)"))
        assertTrue(src("SetupScreens.kt").contains("Text(seal.code, Modifier.copySealCode(seal)"))
        val checker = src("InkanCheckerScreen.kt")
        assertTrue(checker.contains("checker_short), result.seal.code, mono = true, copyText = result.seal.fullCode"))
        assertTrue(checker.contains("checker_full), result.seal.fullCode, mono = true, copyText = result.seal.fullCode"))
        assertTrue(src("MoreScreens.kt").contains("w.seal.code, mono = true, copyText = w.seal.fullCode"))
    }

    @Test
    fun everyShownAddressPayMailAndPaymentLinkOffersCopy() {
        assertTrue(src("HomeScreen.kt").contains("Muted(shortAddress(a.address), Modifier.copyFullAddress(a.address))"))
        assertTrue(src("HomeScreen.kt").contains("copyText = payload"))
        val book = src("AddressBookScreen.kt")
        assertTrue(book.contains("copy_paymail_label") && book.contains("copy_address_label"))
        val addresses = src("AddressScreens.kt")
        assertTrue(addresses.contains("Modifier.copyFullAddress(a.address)") && addresses.contains("Modifier.copyFullAddress(entry.address)"))
        assertTrue(src("SendScreens.kt").contains("Modifier.copyFullAddress(o.address)"))
        assertTrue(src("SweepScreens.kt").contains("copyText = l.address"))
    }

    @Test
    fun noSecretFieldOffersCopy() {
        for (f in listOf("PrivateField.kt", "UnlockScreen.kt")) assertFalse(f, src(f).contains("copyOnLongPress"))
    }

    @Test
    fun theEnlargedSealOffersCopyCodeAndShareImage() {
        val s = src("SealSheet.kt")
        assertTrue(s.contains("seal_copy_code") && s.contains("seal_share_image") && s.contains("SealShare.share("))
        val share = src("CopyActions.kt").substringAfter("object SealShare")
        assertTrue(share.contains("FLAG_GRANT_READ_URI_PERMISSION") && share.contains("\"image/png\"") && share.contains("SealPng.fileName(seal.code)"))
        assertTrue(share.contains("KEEP_MS = 10 * 60 * 1000L"))
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("androidx.core.content.FileProvider") && manifest.contains("android:exported=\"false\""))
        assertTrue(File("src/main/res/xml/seal_share_paths.xml").readText().contains("path=\"seal-share/\""))
    }

    @Test
    fun theFullScreenRequestStillClosesOnDoubleTapAndCopiesOnLongPress() {
        assertTrue(src("HomeScreen.kt").contains("QrCode(payload, qr, copyText = payload, onDoubleClick = onClose)"))
        assertTrue(src("CopyActions.kt").contains("onDoubleClick = onDoubleClick"))
        assertTrue(src("Components.kt").contains("CopyKind.ADDRESS, onClick, onDoubleClick)"))
        assertTrue("a plain Home address code says address, not payment link", src("HomeScreen.kt").contains("copyText = payload, copyIsLink = false)"))
    }

    @Test
    fun saveImageUsesTheSystemSaveDialogAndTheSameBytesWithNoNewPermission() {
        val sheet = src("SealSheet.kt")
        assertTrue(sheet.contains("CreateDocument(\"image/png\")") && sheet.contains("seal_save_image") && sheet.contains("picker?.begin()"))
        val save = src("CopyActions.kt").substringAfter("object SealSave")
        assertTrue(save.contains("SealPng.forSeal(seal)") && save.contains("deleteDocument") && save.contains("seal_saved"))
        assertTrue(src("CopyActions.kt").contains("file.writeBytes(SealPng.forSeal(seal))"))
        assertFalse(File("src/main/AndroidManifest.xml").readText().contains("WRITE_EXTERNAL_STORAGE"))
    }

    @Test
    fun theSealDialogStacksThreeBrandPillsAndACancel() {
        val full = src("SealSheet.kt").substringAfter("title = { Text(details.shortCode) }")
        val d = full.substringBefore("R.string.cancel)") + "R.string.cancel)"
        val order = listOf("seal_copy_code", "seal_share_image", "seal_save_image").map { d.indexOf(it) }
        assertTrue(order.all { it > 0 } && order == order.sorted())
        assertTrue(Regex("AppButton\\(stringResource\\(R\\.string\\.seal_").findAll(d).count() == 3)
        assertTrue(d.contains("confirmButton = { QuietButton(stringResource(R.string.cancel)"))
        assertFalse(full.substringBefore("R.string.cancel)").contains("dismissButton"))
    }

    @Test
    fun theQuietButtonIsTheOutlinedBrandPillAndNoBareTextButtonIsLeftForActions() {
        val c = src("Components.kt").substringAfter("fun QuietButton(")
        assertTrue(c.contains("OutlinedButton(") && c.contains("LocalSatsColors.current.brand"))
        for (f in ui.listFiles { x -> x.extension == "kt" }!!) {
            if (f.name == "PrivateField.kt") continue
            assertFalse("${f.name} has a bare TextButton", f.readText().contains(" TextButton("))
        }
    }

    @Test
    fun theFeeChoiceAppliesOnlyWhenApplyIsPressed() {
        val c = src("Components.kt").substringAfter("fun <T> ChoiceDialog(")
        assertTrue(c.contains("if (withApply) marked = value else { onSelect(value); onDismiss() }"))
        assertTrue(c.contains("AppButton(stringResource(R.string.apply), { onSelect(marked); onDismiss() })"))
        assertTrue(src("HomeScreen.kt").substringAfter("Pick.FEE -> ChoiceDialog(").substringBefore("Pick.EXPLORER").contains("withApply = true"))
    }

    @Test
    fun aWalletThatStartsUnlockedStillSeesTheWipeWarning() {
        assertTrue(src("MoreScreens.kt").contains("if (vm.wordsAreElsewhere) WarningCard(stringResource(R.string.data_wipe_notice))"))
    }

    @Test
    fun theSaveDialogSurvivesATurnAndTheSharedPicturesAreClearedByEraseAndOldOnesAtStart() {
        val sheet = src("SealSheet.kt")
        val host = sheet.substringAfter("fun SealHost(").substringBefore("shown?.let")
        assertTrue(host.contains("rememberLauncherForActivityResult") && host.contains("picker?.end()") && host.contains("SealSave.pending"))
        assertFalse(sheet.substringAfter("fun SealSheetContent(").contains("rememberLauncherForActivityResult"))
        assertTrue(src("CopyActions.kt").contains("openOutputStream(uri, \"wt\")"))
        assertTrue(File("src/main/kotlin/io/github/rexstarbsv/simplysats/MainActivity.kt").readText().contains("SealShare.clearOld(this)"))
        assertTrue(src("AppRoot.kt").substringAfter("Route.Erase -> {\n            val phrase").contains("SealShare.clearAll(context)"))
    }

    @Test
    fun theSealSheetIsDrawnInsideTheProviderSoSaveImageHasItsSaverAndStartsThePicker() {
        // there is no Compose rendering in the local tests here, so the structure is asserted: the sheet is inside the provider block
        val host = src("SealSheet.kt").substringAfter("fun SealHost(")
        val block = host.substringAfter("CompositionLocalProvider(LocalSealOpener").substringBefore("\n}\n")
        assertTrue(block.contains("content()") && block.contains("SealSheet(it)"))
        assertTrue(block.indexOf("SealSheet(it)") < block.lastIndexOf("}"))
        assertFalse("the sheet must not be drawn after the provider closed", host.substringAfter("LocalSealSaver provides saver) {").substringBefore("SealSheet(it)").contains("\n    }\n"))
        // Save image starts the picker through the saver; a returned file with no seal waiting is removed and the failure said
        assertTrue(host.contains("SealSave.pending = seal; picker?.begin(); save.launch(SealSave.suggestedName(seal))"))
        assertTrue(host.contains("else if (uri != null) SealSave.discard(context, uri)"))
        assertTrue(src("SealSheet.kt").contains("if (saver != null) AppButton(stringResource(R.string.seal_save_image)"))
    }
}
