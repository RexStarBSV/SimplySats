// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.print

import io.github.rexstarbsv.simplysats.core.Keygen

/** The characters the PDF writer can print: Latin-1 (what its four standard fonts have). Anything else would print as a question mark. */
object WinAnsi {
    fun has(c: Char): Boolean = c.code in 0x20..0x7E || c.code in 0xA0..0xFF

    fun fits(text: String): Boolean = text.all { has(it) }
}

/**
 * Every text on the printed sheet and in the PDF, in one language. English is [ENGLISH] (the words of [PrintText], which the gold
 * files pin). Another language is made from the app's string resources (`sheet_*`) by [fromResources]. The rule: the app's
 * language is used when every character of these texts is Latin-1, and English otherwise ([forLanguage]).
 */
class SheetTexts(
    val titleFront: String,
    val titleBack: String,
    val titleCardApart: String,
    val tagCard: String,
    val spacer: String,
    val titlePrinted: String,
    val titleReceive: String,
    val subFront: String,
    val subBack: String,
    val subPrinted: String,
    val subReceive: String,
    val tagFront: String,
    val tagBack: String,
    val tagSecret: String,
    val tagReceive: String,
    val lWallet: String,
    val lSeal: String,
    val lPath: String,
    val lWords: String,
    val lPassphrase: String,
    val lCreated: String,
    val lPrinted: String,
    val yes: String,
    val no: String,
    val notPrinted: String,
    val sealOmitted: String,
    val hWords: String,
    val hRestore: String,
    val stepsStandard: List<String>,
    val stepsPrinted: List<String>,
    val scan: String,
    val match: String,
    val cut: String,
    val payOnly: String,
    val xprvTitle: String,
    val xprvNoneTitle: String,
    val xprvNoneBody: String,
    val xprvBody: String,
    /** The page mark ("Print XXXX-XXXX, page 2 of 3") is English in every language, so a page can be checked the same way anywhere. */
    val lPrint: String = PrintText.L_PRINT,
    val lPage: String = PrintText.L_PAGE,
    val lOf: String = PrintText.L_OF,
    /** The lines beside the seal pictures: English in every language, built from the kinds the code uses, see [SealLabels]. */
    val lSealWallet: String = SealLabels.WALLET,
    val lSealAddress: String = SealLabels.ADDRESS,
    val lSealPage: String = SealLabels.PAGE,
) {
    fun scanLine(passphraseWallet: Boolean): String = if (passphraseWallet) scan else "$scan $match"

    /** Every text, for the Latin-1 check. */
    fun all(): List<String> = listOf(
        titleFront, titleBack, titleCardApart, tagCard, spacer, titlePrinted, titleReceive, subFront, subBack, subPrinted, subReceive,
        tagFront, tagBack, tagSecret, tagReceive, lWallet, lSeal, lPath, lWords, lPassphrase, lCreated, lPrinted, yes, no, notPrinted,
        sealOmitted, hWords, hRestore, scan, match, cut, payOnly, xprvTitle, xprvNoneTitle, xprvNoneBody, xprvBody,
        lPrint, lPage, lOf, lSealWallet, lSealAddress, lSealPage,
    ) + stepsStandard + stepsPrinted

    /** True when the PDF writer can print every character of these texts. */
    val fitsPdf: Boolean get() = all().all { WinAnsi.fits(it) }

    companion object {
        val ENGLISH = SheetTexts(
            PrintText.TITLE_FRONT, PrintText.TITLE_BACK, PrintText.TITLE_CARD_APART, PrintText.TAG_CARD, PrintText.SPACER,
            PrintText.TITLE_PRINTED, PrintText.TITLE_RECEIVE, PrintText.SUB_FRONT, PrintText.SUB_BACK, PrintText.SUB_PRINTED,
            PrintText.SUB_RECEIVE, PrintText.TAG_FRONT, PrintText.TAG_BACK, PrintText.TAG_SECRET, PrintText.TAG_RECEIVE,
            PrintText.L_WALLET, PrintText.L_SEAL, PrintText.L_PATH, PrintText.L_WORDS, PrintText.L_PASSPHRASE, PrintText.L_CREATED,
            PrintText.L_PRINTED, PrintText.YES, PrintText.NO, PrintText.NOT_PRINTED, PrintText.SEAL_OMITTED, PrintText.H_WORDS,
            PrintText.H_RESTORE, PrintText.STEPS_STANDARD, PrintText.STEPS_PRINTED, PrintText.SCAN, PrintText.MATCH, PrintText.CUT,
            PrintText.PAY_ONLY, PrintText.XPRV_TITLE, PrintText.XPRV_NONE_TITLE, PrintText.XPRV_NONE_BODY, PrintText.XPRV_BODY,
        )

        /** The resource names, in the order [fromResources] reads them. */
        val RESOURCE_NAMES = listOf(
            "sheet_title_front", "sheet_title_back", "sheet_title_card_apart", "sheet_tag_card", "sheet_spacer", "sheet_title_printed",
            "sheet_title_receive", "sheet_sub_front", "sheet_sub_back", "sheet_sub_printed", "sheet_sub_receive", "sheet_tag_front",
            "sheet_tag_back", "sheet_tag_secret", "sheet_tag_receive", "sheet_l_wallet", "sheet_l_seal", "sheet_l_path", "sheet_l_words",
            "sheet_l_passphrase", "sheet_l_created", "sheet_l_printed", "sheet_yes", "sheet_no", "sheet_not_printed", "sheet_seal_omitted",
            "sheet_h_words", "sheet_h_restore", "sheet_step_std_1", "sheet_step_std_2", "sheet_step_std_3", "sheet_step_prn_1",
            "sheet_step_prn_2", "sheet_step_prn_3", "sheet_scan", "sheet_match", "sheet_cut", "sheet_pay_only", "sheet_xprv_title",
            "sheet_xprv_none_title", "sheet_xprv_none_body", "sheet_xprv_body",
        )

        /** The texts of one language from its `sheet_*` strings. [get] returns the unescaped text of a resource name. */
        fun fromResources(get: (String) -> String): SheetTexts {
            fun g(name: String) = get(name).replace("%1\$s", Keygen.PATH)
            return SheetTexts(
                g("sheet_title_front"), g("sheet_title_back"), g("sheet_title_card_apart"), g("sheet_tag_card"), g("sheet_spacer"),
                g("sheet_title_printed"), g("sheet_title_receive"), g("sheet_sub_front"), g("sheet_sub_back"), g("sheet_sub_printed"),
                g("sheet_sub_receive"), g("sheet_tag_front"), g("sheet_tag_back"), g("sheet_tag_secret"), g("sheet_tag_receive"),
                g("sheet_l_wallet"), g("sheet_l_seal"), g("sheet_l_path"), g("sheet_l_words"), g("sheet_l_passphrase"),
                g("sheet_l_created"), g("sheet_l_printed"), g("sheet_yes"), g("sheet_no"), g("sheet_not_printed"),
                g("sheet_seal_omitted"), g("sheet_h_words"), g("sheet_h_restore"),
                listOf(g("sheet_step_std_1"), g("sheet_step_std_2"), g("sheet_step_std_3")),
                listOf(g("sheet_step_prn_1"), g("sheet_step_prn_2"), g("sheet_step_prn_3")),
                g("sheet_scan"), g("sheet_match"), g("sheet_cut"), g("sheet_pay_only"), g("sheet_xprv_title"),
                g("sheet_xprv_none_title"), g("sheet_xprv_none_body"), g("sheet_xprv_body"),
            )
        }

        /** The paper language rule: the app's language when the PDF can print all of it, English when it cannot. */
        fun forLanguage(get: (String) -> String): SheetTexts {
            val own = fromResources(get)
            return if (own.fitsPdf) own else ENGLISH
        }

        /** True when [forLanguage] gives the app's own language, so no "in English" note is needed. */
        fun followsAppLanguage(get: (String) -> String): Boolean = fromResources(get).fitsPdf
    }
}
