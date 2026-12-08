// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.test.fail

object GoldFiles {
    fun dir(): File {
        var d: File? = File("").absoluteFile
        while (d != null) {
            val g = File(d, "gold")
            if (g.isDirectory) return g
            d = d.parentFile
        }
        fail("gold directory not found")
    }

    fun text(name: String): String = File(dir(), name).readText(Charsets.UTF_8)
}

/** The dice rule (NewWords.kt) against vectors made by a shell script that shares no code with it. */
class DiceRuleTest {
    @Suppress("UNCHECKED_CAST")
    private val vectors = (JsonReader.parseObject(GoldFiles.text("g6-dice.json"))["vectors"] as List<Map<String, Any?>>)

    @Test
    fun everyGoldVectorIsReproducedByteForByte() {
        assertTrue(vectors.size >= 5)
        for (v in vectors) {
            val random = Hex.decode(v["random_bytes"] as String)
            val count = (v["words"] as String).split(" ").size
            assertEquals(if (random.size == 32) 24 else 12, count, v["name"] as String)
            val got = NewWords.generate(count, v["rolls"] as String, random = { n -> random.copyOf(n) })
            assertEquals(v["words"], got, v["name"] as String)
            assertContentEquals(Hex.decode(v["entropy"] as String), Bip39.mnemonicToEntropy(got), v["name"] as String)
        }
    }

    @Test
    fun theHashIsOfTheDigitsAsText() {
        val v = vectors.first { it["sha256_of_digits"] != null }
        assertEquals(v["sha256_of_digits"], Hex.encode(DiceEntropy.userEntropy(v["rolls"] as String)))
        // sha256sum of the text 111111, made outside the code
        assertEquals("bcb15f821479b4d5772bd0ca866c00ad5f926e3580720659cc80d39c9d09802a", Hex.encode(DiceEntropy.userEntropy("111111")))
        assertNotEquals(Hex.encode(DiceEntropy.userEntropy("16")), Hex.encode(DiceEntropy.userEntropy("61")))
    }

    @Test
    fun otherCharactersAreDroppedBeforeHashing() {
        assertEquals("123456", DiceEntropy.cleanRolls("1 2-3,4 5\n6 07 9 x"))
        assertContentEquals(DiceEntropy.userEntropy("123456"), DiceEntropy.userEntropy(" 1 2 3 4 5 6 0 7"))
    }

    @Test
    fun theDiceCannotRemoveRandomnessFromThePhone() {
        // the same dice with two different random sources give different words: the random source is the HMAC key
        val rolls = "1".repeat(60)
        val a = NewWords.generate(24, rolls, random = { n -> ByteArray(n) { 1 } })
        val b = NewWords.generate(24, rolls, random = { n -> ByteArray(n) { 2 } })
        assertNotEquals(a, b)
    }

    @Test
    fun wordCountsAreTwelveOrTwentyFourOnly() {
        assertEquals(24, NewWords.generate().split(" ").size)
        assertEquals(24, NewWords.generate(24).split(" ").size)
        assertEquals(12, NewWords.generate(12).split(" ").size)
        for (n in listOf(0, 11, 13, 15, 18, 21, 25)) assertFailsWith<IllegalArgumentException> { NewWords.generate(n) }
    }

    @Test
    fun aBrokenRandomSourceStopsInsteadOfMakingWords() {
        assertFailsWith<IllegalArgumentException> { NewWords.generate(24, null, random = { ByteArray(16) }) }
    }

    @Test
    fun freshWordsAreAlwaysValidAndDiffer() {
        val seen = HashSet<String>()
        repeat(20) {
            val w = NewWords.generate(if (it % 2 == 0) 24 else 12, "3".repeat(it))
            assertTrue(Bip39.isValidMnemonic(w))
            assertTrue(seen.add(w))
        }
    }
}
