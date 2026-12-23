// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.model

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Paste works in the public fields and stays blocked wherever a secret is typed. */
class PasteRulesTest {
    @Test
    fun publicFieldsAllowPasteAndTheClipboardActions() {
        for (k in listOf(FieldKind.TEXT, FieldKind.ADDRESS, FieldKind.CHECKED)) {
            assertFalse(FieldPolicy.rules(k).noClipboardActions, "$k takes a paste")
        }
    }

    @Test
    fun secretFieldsBlockPasteAndCopy() {
        for (k in FieldKind.values().filter { it.secret }) {
            assertTrue(FieldPolicy.rules(k).noClipboardActions, "$k blocks the clipboard")
        }
    }
}
