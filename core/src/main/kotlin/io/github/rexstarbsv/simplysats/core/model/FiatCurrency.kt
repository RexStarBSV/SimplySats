// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.model

import java.text.Normalizer

/**
 * A currency the user can pick for the fiat figure: its ISO 4217 [code], the [symbol] and the number of [decimals] it
 * uses (JPY 0, USD 2, KWD 3). The list is typed-rate only: nothing here looks anything up. The ORDER of [ALL] is part of
 * the stored record (`settings/fiat` version 2 names a currency by its place in it), so it is frozen: a new currency is
 * only ever added at the end of [EXTRA], never inserted.
 */
data class FiatCurrency(val code: String, val symbol: String, val decimals: Int) {
    /** What goes with the figure: the symbol when it belongs to this currency alone, else the ISO code (SEK, NOK and DKK all use "kr"); "$" is the US dollar's alone. */
    val label: String get() = when {
        symbol == code -> code
        symbol == "$" -> if (code == "USD") "$" else code
        ALL.count { it.symbol == symbol } > 1 -> code
        else -> symbol
    }

    companion object {
        const val CUSTOM_KEY = "CUSTOM"
        const val CUSTOM_DECIMALS = 2
        const val MAX_NAME = 12
        const val MAX_MARKS = 2

        private val TABLE: List<FiatCurrency> = (
            "USD:$:2 EUR:€:2 GBP:£:2 JPY:¥:0 CNY:CN¥:2 CHF:CHF:2 CAD:CA$:2 AUD:A$:2 NZD:NZ$:2 HKD:HK$:2 SGD:S$:2 " +
            "SEK:kr:2 NOK:kr:2 DKK:kr:2 PLN:zł:2 CZK:Kč:2 HUF:Ft:2 RON:lei:2 ISK:kr:0 TRY:₺:2 RUB:₽:2 UAH:₴:2 " +
            "INR:₹:2 KRW:₩:0 THB:฿:2 VND:₫:0 IDR:Rp:2 MYR:RM:2 PHP:₱:2 TWD:NT$:2 PKR:Rs:2 BDT:৳:2 LKR:Rs:2 NPR:Rs:2 " +
            "ILS:₪:2 AED:AED:2 SAR:SAR:2 QAR:QAR:2 KWD:KWD:3 BHD:BHD:3 OMR:OMR:3 JOD:JOD:3 EGP:E£:2 MAD:MAD:2 TND:TND:3 " +
            "DZD:DZD:2 LYD:LYD:3 IQD:IQD:3 NGN:₦:2 GHS:GH₵:2 KES:KSh:2 UGX:USh:0 TZS:TSh:2 ZAR:R:2 ZMW:ZK:2 ETB:Br:2 " +
            "RWF:RWF:0 XOF:CFA:0 XAF:FCFA:0 XPF:CFPF:0 MXN:MX$:2 BRL:R$:2 ARS:AR$:2 CLP:CL$:0 COP:CO$:2 PEN:S/:2 " +
            "UYU:\$U:2 PYG:₲:0 BOB:Bs:2 VES:Bs.S:2 CRC:₡:2 DOP:RD$:2 GTQ:Q:2 HNL:L:2 NIO:C$:2 PAB:B/.:2 JMD:J$:2 " +
            "TTD:TT$:2 BSD:B$:2 BBD:Bds$:2 KZT:₸:2 UZS:soʻm:2 GEL:₾:2 AMD:֏:2 AZN:₼:2 BYN:Br:2 MDL:L:2 RSD:RSD:2 " +
            "MKD:ден:2 ALL:L:2 BAM:KM:2 MNT:₮:2 LAK:₭:2 KHR:៛:2 MMK:K:2 BND:B$:2 MOP:MOP$:2 FJD:FJ$:2 " +
            "PGK:K:2 SBD:SI$:2 TOP:T$:2 WST:WS$:2 VUV:VT:0 MUR:₨:2 SCR:₨:2 MVR:Rf:2 BWP:P:2 NAD:N$:2 MZN:MT:2 " +
            "AOA:Kz:2 CDF:FC:2 GMD:D:2 GNF:FG:0 SLE:Le:2 LRD:L$:2 SOS:Sh:2 SDG:SDG:2 XCD:EC$:2 AFN:؋:2 IRR:IRR:2 " +
            "SYP:£S:2 YER:YER:2 LBP:L£:2 KGS:сом:2 TJS:SM:2 TMT:m:2 BTN:Nu:2 CVE:CVE:2 DJF:Fdj:0 KMF:CF:0 BIF:FBu:0 " +
            "AWG:Afl:2 BMD:BD$:2 BZD:BZ$:2 CUP:CUP:2 ERN:Nfk:2 FKP:FK£:2 GIP:GI£:2 GYD:G$:2 HTG:G:2 KPW:₩:2 KYD:CI$:2 LSL:L:2 " +
            "MGA:Ar:2 MRU:UM:2 MWK:MK:2 SHP:SH£:2 SRD:Sr$:2 SSP:SSP:2 STN:Db:2 SZL:E:2 XCG:Cg:2 ZWG:ZiG:2 SVC:₡:2"
            ).split(' ').map { e ->
                val p = e.split(':')
                FiatCurrency(p.first(), p.subList(1, p.size - 1).joinToString(":"), p.last().toInt())
            }.sortedBy { it.code }

        /** Every ISO 4217 currency offered in the picker, by code. Frozen order (see above). */
        val ALL: List<FiatCurrency> = TABLE

        /**
         * Codes that left ISO 4217 (BGN and HRK joined the euro, ANG became XCG). They are not in the picker, but a rate stored under one still
         * reads and shows, so a saved value does not vanish.
         */
        val RETIRED: List<FiatCurrency> = listOf(FiatCurrency("ANG", "\u0192", 2), FiatCurrency("BGN", "\u043b\u0432", 2), FiatCurrency("HRK", "kn", 2))

        private val BY_CODE: Map<String, FiatCurrency> = (ALL + RETIRED).associateBy { it.code }

        /**
         * The stored record keeps a rate in a slot named by this list, in this order: a currency is only ever APPENDED, never inserted,
         * moved or sorted in, so a record written earlier keeps meaning what it meant. The first 133 are the order of the first version of the
         * record; [SLOT_CAPACITY] slots are always there, so the record has one size however many are used.
         */
        val SLOT_CODES: List<String> = (
            "AED AFN ALL AMD AOA ARS AUD AZN BAM BBD BDT BGN BHD BIF BND BOB BRL BSD BTN BWP BYN CAD CDF CHF CLP CNY COP CRC CVE CZK DJF DKK DOP DZD EGP " +
            "ETB EUR FJD GBP GEL GHS GMD GNF GTQ HKD HNL HRK HUF IDR ILS INR IQD IRR ISK JMD JOD JPY KES KGS KHR KMF KRW KWD KZT LAK LBP LKR LRD LYD MAD " +
            "MDL MKD MMK MNT MOP MUR MVR MXN MYR MZN NAD NGN NIO NOK NPR NZD OMR PAB PEN PGK PHP PKR PLN PYG QAR RON RSD RUB RWF SAR SBD SCR SDG SEK SGD " +
            "SLE SOS SYP THB TJS TMT TND TOP TRY TTD TWD TZS UAH UGX USD UYU UZS VES VND VUV WST XAF XCD XOF XPF YER ZAR ZMW " +
            "AWG BMD BZD CUP ERN FKP GIP GYD HTG KPW KYD LSL MGA MRU MWK SHP SRD SSP STN SVC SZL XCG ZWG ANG"
            ).split(' ')

        /** Slots in a record: room to append, so the record is one size. */
        const val SLOT_CAPACITY = 192

        fun byCode(code: String): FiatCurrency? = BY_CODE[code]
        /** The slot of [code], or -1 when it has none. */
        fun indexOf(code: String): Int = SLOT_CODES.indexOf(code)

        /** Words that must not pass for the coin or its unit, matched as whole words after [skeleton] (and as short names, see [checkUnitName]). */
        private val COIN_WORDS = setOf("bsv", "btc", "bch", "xbt", "bitcoin", "sat", "sats", "satoshi", "satoshis")

        /** The same words in other scripts, matched whole after NFKC and case folding. */
        private val COIN_WORDS_OTHER = setOf("сатоши", "сат", "сатс", "биткоин", "биткойн", "聪", "サトシ", "さとし", "ビットコイン", "比特币", "比特幣", "비트코인", "사토시")

        // σ and ς: NFKD turns the Greek capital lunate sigma (U+03F9) into a sigma, which lower-cases to one of these, so they fold to "c" like it (the vector for U+0392 U+03A4 U+03F9 needs this).
        /** Letters of other scripts that look like Latin ones, folded to them before the check ("ВТС" in Cyrillic is "btc"). */
        private val LOOKALIKE: Map<Char, Char> = ("а:a в:b е:e к:k м:m н:h о:o р:p с:c т:t у:y х:x і:i ѕ:s ј:j ѵ:v ԛ:q ԝ:w ɡ:g " +
            "α:a β:b ε:e ι:i κ:k ο:o ρ:p τ:t υ:u ν:v χ:x ϲ:c ϳ:j ϻ:m ϸ:p σ:c ς:c "+
            "ƀ:b ɓ:b ß:b ȼ:c ƈ:c ŧ:t ƭ:t ɨ:i ø:o ɵ:o ƒ:f ǥ:g ɠ:g "+
            "ꓐ:b ꓑ:p ꓓ:d ꓔ:t ꓗ:k ꓚ:c ꓜ:z ꓟ:m ꓡ:l ꓢ:s ꓣ:r ꓦ:v ꓧ:h ꓪ:w ꓫ:x ꓬ:y ꓮ:a ꓰ:e ꓲ:i ꓳ:o").split(' ').associate { it[0] to it[2] }

        /** The name as the check reads it: NFKD with accents dropped, case-folded, look-alikes folded to Latin, punctuation, spaces and digits removed. */
        fun skeleton(text: String): String {
            val n = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFKD).lowercase(java.util.Locale.ROOT)
            return n.filter { it.isLetter() }.map { LOOKALIKE[it] ?: it }.joinToString("")
        }

        /** Characters that show nothing or change what is shown: controls, format and joiner characters, variation selectors, tags, fillers. */
        private fun invisible(c: Int): Boolean {
            val t = Character.getType(c)
            return t == Character.FORMAT.toInt() || t == Character.CONTROL.toInt() || t == Character.PRIVATE_USE.toInt() ||
                t == Character.UNASSIGNED.toInt() || t == Character.SURROGATE.toInt() ||
                c == 0x3164 || c == 0x115F || c == 0x1160 || c == 0xFFA0 || c == 0x034F || c in 0x180B..0x180F || c in 0xFE00..0xFE0F ||
                c in 0xE0000..0xE0FFF || c in 0x2000..0x200F || c in 0x2028..0x202F || c in 0x2060..0x206F
        }

        /** Phonetic and small-capital letters (ʙ, ᴠ) look like Latin ones and fold to nothing a check can read: refused. */
        private fun phonetic(c: Int): Boolean {
            val b = Character.UnicodeBlock.of(c)
            return b == Character.UnicodeBlock.IPA_EXTENSIONS || b == Character.UnicodeBlock.PHONETIC_EXTENSIONS ||
                b == Character.UnicodeBlock.PHONETIC_EXTENSIONS_SUPPLEMENT || b == Character.UnicodeBlock.SPACING_MODIFIER_LETTERS
        }

        /** Han, Hiragana, Katakana and the long mark (U+30FC) are one Japanese group; every other script stands alone. */
        private fun groupOf(c: Int): String {
            if (c == 0x30FC) return "JAPANESE"
            val sc = Character.UnicodeScript.of(c)
            return if (sc == Character.UnicodeScript.HAN || sc == Character.UnicodeScript.HIRAGANA || sc == Character.UnicodeScript.KATAKANA) "JAPANESE" else sc.name
        }

        /** True when [text] is a currency code the table knows, in any case: such a unit is picked from the list, not named. */
        fun isCurrencyCode(text: String): Boolean = BY_CODE.containsKey(text.trim().uppercase(java.util.Locale.ROOT))

        /**
         * A unit name the user may give: at most [MAX_NAME] visible letters of ONE script group, left to right, with single spaces,
         * dots or hyphens between them; no digits, no invisible characters, no phonetic or small-capital letters. Combining marks belong
         * to the letter before them. It must not pass for the coin: read through [skeleton] (accents dropped, look-alikes folded) it must
         * not be, or have as a word, bsv, btc, bch, xbt, bitcoin, sat, sats, satoshi or satoshis (or the same in other scripts), and a name
         * of at most two letters more than such a word that contains it ("mBSV", "BSVs", "msat") is refused. Right-to-left scripts
         * (Hebrew, Arabic) are refused whole; their currencies are still offered by ISO code. Null when refused.
         */
        fun checkUnitName(text: String): String? {
            val t = text.trim()
            if (isCurrencyCode(t)) return null
            if (t.isEmpty() || t.codePointCount(0, t.length) > MAX_NAME) return null
            var group: String? = null
            var prevJoin = true
            var marks = 0
            var i = 0
            while (i < t.length) {
                val c = t.codePointAt(i); i += Character.charCount(c)
                if (invisible(c)) return null
                if (c == ' '.code || c == '.'.code || c == '-'.code) { if (prevJoin) return null; prevJoin = true; continue }
                val type = Character.getType(c)
                if (type == Character.NON_SPACING_MARK.toInt() || type == Character.COMBINING_SPACING_MARK.toInt()) {
                    if (prevJoin || ++marks > MAX_MARKS) return null   // a mark must follow a letter, and a letter carries at most two
                    continue
                }
                if (!Character.isLetter(c) && c != 0x30FC) return null
                if (phonetic(c)) return null
                if (Character.getDirectionality(c) != Character.DIRECTIONALITY_LEFT_TO_RIGHT) return null
                val g = groupOf(c)
                if (group != null && g != group) return null
                group = g; prevJoin = false; marks = 0
            }
            if (prevJoin || group == null) return null
            val words = t.split(' ', '.', '-').filter { it.isNotEmpty() }
            val folded = java.text.Normalizer.normalize(t, java.text.Normalizer.Form.NFKC).lowercase(java.util.Locale.ROOT)
            val foldedWords = java.text.Normalizer.normalize(words.joinToString(" "), java.text.Normalizer.Form.NFKC).lowercase(java.util.Locale.ROOT).split(' ')
            if (foldedWords.any { it in COIN_WORDS_OTHER } || folded.filter { it.isLetter() } in COIN_WORDS_OTHER) return null
            val whole = skeleton(t)
            val skWords = words.map { skeleton(it) }
            if (whole in COIN_WORDS || skWords.any { it in COIN_WORDS }) return null
            if (COIN_WORDS.any { w -> w in whole && whole.length <= w.length + 2 }) return null
            return t
        }
    }
}
