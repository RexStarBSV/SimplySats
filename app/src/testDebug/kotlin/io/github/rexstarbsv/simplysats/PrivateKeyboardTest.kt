// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Source checks (there is no device): every field where words, the 25th word, a PIN, a password, a private key or dice rolls are
 * typed goes through the private text field, which carries every rule of core's FieldPolicy.
 */
class PrivateKeyboardTest {
    private val ui = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui")

    /** The text of each AppField( call, from its opening parenthesis to the matching one. */
    private fun calls(text: String): List<String> {
        val out = ArrayList<String>()
        var from = 0
        while (true) {
            val at = text.indexOf("AppField(", from)
            if (at < 0) break
            from = at + 9
            if (text.substring(maxOf(0, at - 4), at) == "fun ") continue
            var depth = 0
            var i = at + 8
            while (i < text.length) {
                if (text[i] == '(') depth++
                if (text[i] == ')') { depth--; if (depth == 0) break }
                i++
            }
            out += text.substring(at, i + 1)
        }
        return out
    }

    @Test
    fun thePrivateFieldAppliesEveryRule() {
        val src = File(ui, "PrivateField.kt").readText()
        for (part in listOf(
            "IME_FLAG_NO_PERSONALIZED_LEARNING", "IME_FLAG_NO_EXTRACT_UI", "TYPE_TEXT_FLAG_NO_SUGGESTIONS",
            "TYPE_TEXT_VARIATION_PASSWORD", "TYPE_TEXT_VARIATION_VISIBLE_PASSWORD", "TYPE_NUMBER_VARIATION_PASSWORD",
            "IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS", "customSelectionActionModeCallback", "customInsertionActionModeCallback",
            "rules.noPersonalizedLearning", "rules.noAutofill", "rules.noClipboardActions", "rules.digitsOnly", "rules.hidden",
        )) {
            assertTrue("the private field lacks $part", src.contains(part))
        }
        // the flag is never made optional by a caller: it is read from the rules of a secret kind
        assertTrue(src.contains("FieldPolicy.rules(kind)"))
    }

    @Test
    fun everyTwentyFifthWordFieldIsAPassphraseFieldAndMayCompose() {
        // The 25th word can be any UTF-8: a BIP39 passphrase may be Korean, Chinese, Japanese or an
        // emoji. Only FieldKind.PASSPHRASE carries mayCompose, and these call sites used to pass
        // "password = true", which resolves to FieldKind.PASSWORD, so the relaxation never reached the
        // field that needed it. Measured on an SM-N986U (sdk 33) before this was found: the field
        // reported inputType=0x80091, the visible-password variation, exactly as before the fix.
        val wanted = listOf("R.string.passphrase)", "R.string.passphrase_again)", "R.string.restore_passphrase_again)")
        val found = calls(File(ui, "SetupScreens.kt").readText()).filter { c -> wanted.any { c.contains(it) } }
        assertTrue("no 25th-word fields found in SetupScreens.kt", found.isNotEmpty())
        for (c in found) assertTrue("a 25th-word field is not a PASSPHRASE field: $c", c.contains("kind = FieldKind.PASSPHRASE"))

        // and that kind is the only private one that composes
        val policy = File("../core/src/main/kotlin/io/github/rexstarbsv/simplysats/core/model/FieldPolicy.kt").readText()
        assertTrue(policy.contains("FieldKind.PASSPHRASE -> private(hidden = true, digits = false, mayCompose = true)"))
        assertTrue(policy.contains("FieldKind.PASSWORD, FieldKind.SECRET_KEY -> private(hidden = true, digits = false)"))
        assertTrue(policy.contains("val mayCompose: Boolean = false"))
    }

    @Test
    fun theAppFieldSendsEverySecretKindToThePrivateField() {
        val components = File(ui, "Components.kt").readText()
        assertTrue(components.contains("if (fieldKind.privateKeyboard)"))
        assertTrue(components.contains("PrivateField(value, onChange, label, modifier, fieldKind, mono, error, readOnly, hideable, focus, keepWhenHidden, wrap, trailing)"))
        assertTrue(components.contains("if (numeric) FieldKind.PIN else if (password) FieldKind.PASSWORD else FieldKind.TEXT"))
    }

    @Test
    fun noScreenBuildsItsOwnTextFieldAroundTheKeyboardRules() {
        for (f in ui.listFiles { x -> x.extension == "kt" }!!) {
            if (f.name == "Components.kt" || f.name == "PrivateField.kt") continue
            val text = f.readText()
            for (banned in listOf("OutlinedTextField(", "TextField(", "BasicTextField(", "EditText(")) {
                assertTrue("${f.name} builds its own $banned", !text.contains(banned))
            }
        }
    }

    @Test
    fun everyAppFieldIsEitherAPublicFieldOrAPrivateKind() {
        val publicLabels = listOf(
            "R.string.search", "R.string.wallet_name", "R.string.erase_phrase_label",
            "R.string.amount_in", "R.string.import_path",
            "R.string.enrol_label", "R.string.fiat_code_label", "R.string.fiat_unit_name_label", "R.string.fiat_rate_label",
            "R.string.address_book_name", "R.string.address_book_note_field", "R.string.history_note_field", "R.string.explorer_template_field",
        )
        var seen = 0
        for (f in ui.listFiles { x -> x.extension == "kt" }!!) {
            for (call in calls(f.readText())) {
                seen++
                val private = call.contains("password =") || call.contains("numeric =") || call.contains("kind = FieldKind.")
                val public = publicLabels.any { call.contains(it) }
                assertTrue("${f.name}: a field that is neither public nor private: $call", private || public)
                if (public) assertTrue("${f.name}: a public label on a secret field: $call", !private)
            }
        }
        assertTrue("found the fields", seen >= 20)
    }

    @Test
    fun theBridgeAndServerFieldsUseTheAddressKeyboardThatLearnsAndSuggestsNothing() {
        val servers = File(ui, "ServersScreens.kt").readText()
        val bridge = File(ui, "BridgeScreens.kt").readText()
        for ((text, label) in listOf(bridge to "R.string.bridge_field", servers to "R.string.servers_address", servers to "R.string.servers_pin",
            File(ui, "SetupScreens.kt").readText() to "R.string.watch_xpub", File(ui, "SendScreens.kt").readText() to "R.string.send_address_label")) {
            val call = calls(text).single { it.contains(label) }
            assertTrue("$label is not on the address keyboard: $call", call.contains("kind = FieldKind.ADDRESS"))
        }
    }

    @Test
    fun theWordFieldsTheDiceFieldAndTheSweepKeyAreOfASecretKind() {
        val setup = File(ui, "SetupScreens.kt").readText()
        assertTrue(setup.contains("kind = FieldKind.WORD"))
        assertTrue(setup.contains("kind = FieldKind.DICE"))
        val sweep = File(ui, "SweepScreens.kt").readText()
        assertTrue(sweep.contains("kind = FieldKind.SECRET_KEY"))
        assertTrue(sweep.contains("kind = FieldKind.WORD"))
        assertTrue(sweep.contains("kind = FieldKind.PASSPHRASE"))
    }

    @Test
    fun noKeyWordOrPassphraseOfASweepIsKeptInSavedState() {
        for (name in listOf("SweepScreens.kt", "QrScanScreen.kt")) {
            val text = File(ui, name).readText()
            for (banned in listOf("rememberSaveable", "SavedStateHandle", "Log.", "println(", "SharedPreferences")) {
                assertTrue("$name uses $banned", !text.contains(banned))
            }
        }
    }
}
