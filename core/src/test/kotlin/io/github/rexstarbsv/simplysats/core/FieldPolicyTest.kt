// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.model.FieldKind
import io.github.rexstarbsv.simplysats.core.model.FieldPolicy
import io.github.rexstarbsv.simplysats.core.model.privateKeyboard
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Every field that takes words, the 25th word, a PIN, a password, a private key or rolls is typed on a private keyboard. */
class FieldPolicyTest {
    @Test
    fun everySecretKindHasEveryPrivacyRule() {
        val secrets = FieldKind.values().filter { it.secret }
        assertTrue(
            secrets.containsAll(
                listOf(FieldKind.WORD, FieldKind.PASSPHRASE, FieldKind.PIN, FieldKind.PASSWORD, FieldKind.SECRET_KEY, FieldKind.DICE),
            ),
        )
        for (k in secrets) {
            val r = FieldPolicy.rules(k)
            assertTrue(r.noPersonalizedLearning, "$k: the keyboard must not learn")
            assertTrue(r.noSuggestions, "$k: no suggestions or auto-correct")
            assertTrue(r.noAutofill, "$k: no autofill")
            assertTrue(r.noClipboardActions, "$k: nothing to the clipboard or its history")
        }
    }

    @Test
    fun aPlainFieldIsLeftAlone() {
        val r = FieldPolicy.rules(FieldKind.TEXT)
        assertFalse(FieldKind.TEXT.secret)
        assertFalse(r.noPersonalizedLearning || r.noSuggestions || r.noAutofill || r.noClipboardActions || r.hidden || r.digitsOnly)
    }

    @Test
    fun anAddressLearnsAndSuggestsNothingButCanBePasted() {
        val r = FieldPolicy.rules(FieldKind.ADDRESS)
        assertFalse(FieldKind.ADDRESS.secret)
        assertTrue(FieldKind.ADDRESS.privateKeyboard)
        assertTrue(r.noPersonalizedLearning && r.noSuggestions && r.noAutofill)
        assertFalse(r.noClipboardActions || r.hidden || r.digitsOnly)
    }

    @Test
    fun aPinIsDigitsAndHiddenWordsAreShownAndOtherSecretsAreHidden() {
        assertTrue(FieldPolicy.rules(FieldKind.PIN).let { it.digitsOnly && it.hidden })
        assertFalse(FieldPolicy.rules(FieldKind.WORD).hidden, "words are compared with the paper")
        for (k in listOf(FieldKind.PASSPHRASE, FieldKind.PASSWORD, FieldKind.SECRET_KEY)) assertTrue(FieldPolicy.rules(k).hidden, "$k")
        assertTrue(FieldPolicy.rules(FieldKind.DICE).digitsOnly)
    }

    @Test
    fun textToCheckLearnsAndSuggestsNothingButCanBePasted() {
        val r = FieldPolicy.rules(FieldKind.CHECKED)
        assertFalse(FieldKind.CHECKED.secret)
        assertTrue(FieldKind.CHECKED.privateKeyboard)
        assertTrue(r.noPersonalizedLearning && r.noSuggestions && r.noAutofill)
        assertFalse(r.noClipboardActions || r.hidden || r.digitsOnly)
    }
}
