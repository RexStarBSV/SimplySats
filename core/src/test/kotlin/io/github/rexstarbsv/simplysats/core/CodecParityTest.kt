// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.text.Normalizer
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The app runs from Android 7.0 (API 24), where the JCE `PBKDF2WithHmacSHA512` does not exist (it
 * arrived in API 26). The core therefore uses BouncyCastle's PBKDF2 instead. These tests hold the
 * replacement to the JDK original it replaced, which this desktop JVM still has: the same bytes
 * out. A desktop test cannot show that an Android 7 phone lacks the original; it can show that
 * nothing changed by leaving it.
 */
class CodecParityTest {
    private val rnd = Random(24)

    @Test fun bip39_seed_matches_jce_pbkdf2_on_300_random_phrases() {
        val words = listOf("abandon", "zoo", "café", "über", "ナ", "ж", "wörd", "x")
        repeat(300) {
            val m = List(rnd.nextInt(1, 25)) { words[rnd.nextInt(words.size)] }.joinToString(" ")
            val p = if (rnd.nextBoolean()) "" else List(rnd.nextInt(1, 4)) { words[rnd.nextInt(words.size)] }.joinToString("")
            val nm = Normalizer.normalize(m, Normalizer.Form.NFKD)
            val np = Normalizer.normalize(p, Normalizer.Form.NFKD)
            val jce = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA512")
                .generateSecret(PBEKeySpec(nm.toCharArray(), ("mnemonic$np").toByteArray(Charsets.UTF_8), 2048, 512)).encoded
            assertContentEquals(jce, Bip39.seed(m, p), "mnemonic=$m pass=$p")
        }
    }

    /** The BIP39 reference vectors (passphrase "TREZOR"), checked here against an independent
     *  PBKDF2 (Python hashlib) as well, besides vectors.json's one passphrase-free vector. */
    @Test fun bip39_reference_vectors() {
        val vectors = listOf(
            "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about" to
                "c55257c360c07c72029aebc1b53c05ed0362ada38ead3e3e9efa3708e53495531f09a6987599d18264c1e1c92f2cf141630c7a3c4ab7c81b2f001698e7463b04",
            "legal winner thank year wave sausage worth useful legal winner thank yellow" to
                "2e8905819b8723fe2c1d161860e5ee1830318dbf49a83bd451cfb8440c28bd6fa457fe1296106559a3c80937a1c1069be3a3a5bd381ee6260e8d9739fce1f607",
            "letter advice cage absurd amount doctor acoustic avoid letter advice cage above" to
                "d71de856f81a8acc65e6fc851a38d4d7ec216fd0796d0a6827a3ad6ed5511a30fa280f12eb2e47ed2ac03b5c462a0358d18d69fe4f985ec81778c1b370b652a8",
            "zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo wrong" to
                "ac27495480225222079d7be181583751e86f571027b0497b5b5d11218e0a8a13332572917f0f8e5a589620c6f15b11c61dee327651a14c34e18231052e48c069",
            (List(23) { "abandon" } + "art").joinToString(" ") to
                "bda85446c68413707090a52022edd26a1c9462295029f2e60cd7c4f2bbd3097170af7a4d73245cafa9c3cca8d561a7c3de6f5d4a10be8ed2a5e608d68f92fcc8",
        )
        for ((mnemonic, seedHex) in vectors) {
            assertTrue(Bip39.isValidMnemonic(mnemonic), mnemonic)
            assertEquals(seedHex, Hex.encode(Bip39.seed(mnemonic, "TREZOR")), mnemonic)
        }
    }
}
