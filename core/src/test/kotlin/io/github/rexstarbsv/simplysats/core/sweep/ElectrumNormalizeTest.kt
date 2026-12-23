// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.sweep

import io.github.rexstarbsv.simplysats.core.ElectrumWords
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.SeedOrigin
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The seeds below were made with the normalize_text and PBKDF2 of the MIT-licensed Electrum 2.9 source, run on the same
 * input text (see ElectrumText). They pin the text rule for passphrases in other scripts and for unusual white space.
 */
class ElectrumNormalizeTest {
    private fun seed(phrase: String, passphrase: String) = Hex.encode(ElectrumWords.standardSeed(phrase, passphrase))

    @Test
    fun `a Japanese phrase and passphrase with wide spaces, double spaces and a line break`() = assertEquals(
        "d733154460f7b167b823127b3d09d0c1aa4456bb33a472f8f8a2e9386495af3294dbd698beef4bd7c6d06e8e51de8dd25fea3ca8de8cc1d33b5a826da235adb2",
        seed("こころ　たいおう  あいこく\nあいさつ", "パスワード 日本語　テスト"))

    @Test
    fun `a Chinese phrase and passphrase lose the spaces between characters`() = assertEquals(
        "5608839bc382acfb15813f80fce1bf6fa6381773589b72f513e02c3d52db40a178857dd23b7383f58f0553ee85060f46eb67481a57358f04aa314f9fee3fe0ce",
        seed("的 一 是 在 不 了 有 和 人 这 中 大", "密 码 测 试"))

    @Test
    fun `characters outside the first plane count as CJK`() = assertEquals(
        "2cb981141638c05e2ac3d088724bb2f919bb64777b8f56553a69eb11e62d747bb7590ce0534006f09fe24294629669060a55316af61718282c8130d8996b3735",
        seed("𠀀 𠀁 abc", "𠀂 𠀃"))

    @Test
    fun `a Devanagari passphrase keeps its vowel signs and marks of class zero, and loses the virama`() = assertEquals(
        "75cabcf43e596be2240b1930175e7efbbbd2ecc3fd6843c3220a1e03b205712b505942a64bbcd1153ecd7e92eb0110ffbecb629cd3a59b3c863027651266c2fb",
        seed("abandon about able above", "पासवर्ड कुंजी"))

    @Test
    fun `a Thai passphrase keeps its marks of class zero`() = assertEquals(
        "b9ecf6c483ccd0ae39332355b6b48ed25eb89943a17a5e02faa11f1337da9823f0f755980de294e0ded3c51c97bf6b5e72708b497aba63d874fccc9b512865dc",
        seed("abandon about able above", "รหัสผ่าน ทดสอบ"))

    @Test
    fun `unusual white space splits as Python does`() = assertEquals(
        "79d6ee82f2bbfff9177416fb80da34a42437d57d1e0e8d91e55abac1c8dcf7aa80271077cadf1b982aab7d6bd2db3ccfeeba0747846fb9b46893f70ff2766fd6",
        seed("abandon\u0085about able above\u001cabsent ability acid", "pass word x"))

    @Test
    fun `accents and capitals are dropped`() = assertEquals(
        "661b822c0ce87fe1eb25bc2458610394df044b1113851299c8fb85ff317c9fca758b1e5d074301ed57f6ef267c9367369601186d1980d89bd8fb7463529c7860",
        seed("Ábandon  Cañón", "Éñtry"))

    @Test
    fun `the text rule itself`() {
        assertEquals("abandon about able", SeedOrigin.electrumNormalize("  Abandon\u0085about able "))
        assertEquals("あい x", SeedOrigin.electrumNormalize("あ い x"))
        assertEquals("aัb", SeedOrigin.electrumNormalize("aัb"))
    }
}
