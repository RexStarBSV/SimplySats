// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.model

/** What a text field is for. Every kind that takes a secret, and an address, is typed on a private keyboard. */
enum class FieldKind(val secret: Boolean) {
    TEXT(false),

    /**
     * A server or bridge address, a node's onion included: not a secret, so it can be pasted, but typed on a keyboard that
     * learns nothing and suggests nothing, so no keyboard keeps a copy of where the user's own node is.
     */
    ADDRESS(false),

    /** Text typed into the Inkan Checker: not a secret, so it can be pasted, but typed on a keyboard that learns and suggests nothing. */
    CHECKED(false),

    /** One of the recovery words. */
    WORD(true),

    /** The 25th word. */
    PASSPHRASE(true),
    PIN(true),
    PASSWORD(true),

    /** A private key to sweep (WIF, xprv or BIP 38). */
    SECRET_KEY(true),

    /** Dice rolls: lower risk, because they are mixed with random bytes, but typed privately too. */
    DICE(true),
}

/** Typed on the private text field: a secret kind, an address, or text to check. */
val FieldKind.privateKeyboard: Boolean get() = secret || this == FieldKind.ADDRESS || this == FieldKind.CHECKED

/**
 * How the keyboard must treat a field. The Android side maps these to the input type and IME flags of a platform text
 * field (`IME_FLAG_NO_PERSONALIZED_LEARNING`, no suggestions, no autofill, no clipboard actions); the rules are here so a test
 * can say that every secret field has all of them.
 */
class FieldRules(
    /** The keyboard learns nothing from what is typed (`IME_FLAG_NO_PERSONALIZED_LEARNING`). */
    val noPersonalizedLearning: Boolean,
    /** No suggestions, no auto-correct, no dictionary. */
    val noSuggestions: Boolean,
    /** The password manager and autofill service do not see the field. */
    val noAutofill: Boolean,
    /** No copy, cut, paste or share from the field, so nothing reaches the clipboard or its history. */
    val noClipboardActions: Boolean,
    /** The text shows as dots. Words are shown: the user compares them with the paper. */
    val hidden: Boolean,
    val digitsOnly: Boolean,
)

object FieldPolicy {
    fun rules(kind: FieldKind): FieldRules = when (kind) {
        FieldKind.TEXT -> FieldRules(false, false, false, false, hidden = false, digitsOnly = false)
        FieldKind.ADDRESS, FieldKind.CHECKED -> FieldRules(noPersonalizedLearning = true, noSuggestions = true, noAutofill = true,
            noClipboardActions = false, hidden = false, digitsOnly = false)
        FieldKind.WORD -> private(hidden = false, digits = false)
        FieldKind.PASSPHRASE, FieldKind.PASSWORD, FieldKind.SECRET_KEY -> private(hidden = true, digits = false)
        FieldKind.PIN -> private(hidden = true, digits = true)
        FieldKind.DICE -> private(hidden = false, digits = true)
    }

    private fun private(hidden: Boolean, digits: Boolean) = FieldRules(
        noPersonalizedLearning = true, noSuggestions = true, noAutofill = true, noClipboardActions = true,
        hidden = hidden, digitsOnly = digits,
    )
}
