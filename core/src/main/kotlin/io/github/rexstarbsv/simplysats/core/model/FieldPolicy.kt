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
    /**
     * No copy, cut, paste or share from the field. Enforced two ways, because the floating toolbar is
     * not the only route: the ActionMode callbacks refuse the menu, and onTextContextMenuItem refuses
     * the same ids, which is what a hardware keyboard's Ctrl+C goes through (sweep finding D7).
     */
    val noClipboardActions: Boolean,
    /** The text shows as dots. Words are shown: the user compares them with the paper. */
    val hidden: Boolean,
    val digitsOnly: Boolean,
    /**
     * The field drops its own text when its window goes away. The view model is emptied when the app
     * goes to the background, but the EditText kept its text until the next recomposition, which does
     * not happen while the app is stopped (sweep finding D5).
     */
    val wipeWhenHidden: Boolean = false,
    /**
     * The field may hold any UTF-8, so its SHOWN state must let an IME compose: a BIP39 passphrase can
     * be Korean, Chinese, Japanese or an emoji, and a password variation makes keyboards drop to a
     * Latin layout with composition off. True for the 25th word alone. Words are English BIP39 read off
     * paper and never needed composition, so they keep the variation at every API level, which is the
     * only do-not-learn signal below API 26 (sweep finding D4, measured on SM-N920G sdk 24 and
     * SM-N986U sdk 33, 2026-12-15).
     */
    val mayCompose: Boolean = false,
)

object FieldPolicy {
    fun rules(kind: FieldKind): FieldRules = when (kind) {
        FieldKind.TEXT -> FieldRules(false, false, false, false, hidden = false, digitsOnly = false, wipeWhenHidden = false)
        FieldKind.ADDRESS, FieldKind.CHECKED -> FieldRules(noPersonalizedLearning = true, noSuggestions = true, noAutofill = true,
            noClipboardActions = false, hidden = false, digitsOnly = false)
        FieldKind.WORD -> private(hidden = false, digits = false)
        FieldKind.PASSPHRASE -> private(hidden = true, digits = false, mayCompose = true)
        FieldKind.PASSWORD, FieldKind.SECRET_KEY -> private(hidden = true, digits = false)
        FieldKind.PIN -> private(hidden = true, digits = true)
        FieldKind.DICE -> private(hidden = false, digits = true)
    }

    private fun private(hidden: Boolean, digits: Boolean, mayCompose: Boolean = false) = FieldRules(
        noPersonalizedLearning = true, noSuggestions = true, noAutofill = true, noClipboardActions = true,
        hidden = hidden, digitsOnly = digits, wipeWhenHidden = true, mayCompose = mayCompose,
    )
}
