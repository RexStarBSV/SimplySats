// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.signer.BitcoinMessage
import io.github.rexstarbsv.simplysats.core.signer.SignerInvite
import io.github.rexstarbsv.simplysats.core.signer.SignerProblem
import io.github.rexstarbsv.simplysats.core.signer.SignerWire
import io.github.rexstarbsv.simplysats.core.signer.SignerWireException
import java.math.BigInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The reader's strictness: what it accepts as a version, a member and a number, and the two forms of canonical text. */
class SignerWireTest {
    private val deviceKey = BigInteger(1, ByteArray(32) { (it + 9).toByte() })
    private val account = Keygen.account(PHRASE_12)
    private val invite = SignerInvite("02" + "11".repeat(32), "std-9", "Wallet", "Wallet")

    private fun export(name: String, ascii: Boolean): ByteArray {
        val body = linkedMapOf<String, Any?>(
            "v" to 1L, "type" to "cold-signer-export", "instance" to invite.instance, "account_ref" to invite.accountRef, "mode" to "standard",
            "name" to name, "account_label" to "Wallet", "xpub" to account.xpub(), "account_pubkey" to Hex.encode(account.pubKey),
            "device" to Hex.encode(Secp256k1.pubKey(deviceKey)),
        )
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(("cold-signer-export-v1" + SignerWire.canonical(body, ascii)).toByteArray())
        return SignerWire.canonical(mapOf("body" to body, "sig" to Hex.encode(Secp256k1.signDer(deviceKey, digest))), ascii).toByteArray()
    }

    @Test
    fun `canonical text sorts keys, has no spaces and escapes only what JSON needs`() {
        assertEquals("""{"a":1,"b":[true,null,"x\n\"y\\"],"c":{"d":"\u0001"}}""", SignerWire.canonical(mapOf("c" to mapOf("d" to "\u0001"), "b" to listOf(true, null, "x\n\"y\\"), "a" to 1L)))
        assertEquals("\"\u00e9\"", SignerWire.canonical("\u00e9"))
        assertEquals("\"\\u00e9\"", SignerWire.canonical("\u00e9", asciiOnly = true))
    }

    @Test
    fun `an export with a name that is not ASCII reads whichever way the signer wrote it`() {
        for (ascii in listOf(false, true)) {
            val read = SignerWire.readExport(export("T\u00e9l\u00e9phone", ascii), invite)
            assertEquals("T\u00e9l\u00e9phone", read.name, "ascii=$ascii")
        }
    }

    @Test
    fun `the version must be the integer 1, and a text that is not one JSON value is not read`() {
        val good = String(export("Phone", false))
        SignerWire.readExport(good.toByteArray(), invite)
        for ((name, text) in mapOf(
            "1.0" to good.replace("\"v\":1,", "\"v\":1.0,"),
            "1e0" to good.replace("\"v\":1,", "\"v\":1e0,"),
            "a string" to good.replace("\"v\":1,", "\"v\":\"1\","),
            "true" to good.replace("\"v\":1,", "\"v\":true,"),
            "zero padded" to good.replace("\"v\":1,", "\"v\":01,"),
        )) {
            assertFailsWith<SignerWireException>(name) { SignerWire.readExport(text.toByteArray(), invite) }
        }
        for ((name, text) in mapOf(
            "a repeated key" to good.replace("\"mode\":\"standard\"", "\"mode\":\"standard\",\"mode\":\"standard\""),
            "text after the value" to "$good x",
            "not UTF-8" to "\u00ff",
        )) {
            val bytes = if (name == "not UTF-8") byteArrayOf(0xff.toByte(), 0xfe.toByte()) else text.toByteArray()
            assertEquals(SignerProblem.NOT_JSON, assertFailsWith<SignerWireException>(name) { SignerWire.readExport(bytes, invite) }.problem, name)
        }
        assertEquals(SignerProblem.TOO_BIG, assertFailsWith<SignerWireException> { SignerWire.readExport(ByteArray(SignerWire.MAX_BYTES + 1), invite) }.problem)
    }

    @Test
    fun `the message hash and the compact signature check are strict`() {
        val text = "hello"
        val hash = BitcoinMessage.hash(text)
        assertEquals(32, hash.size)
        val key = BigInteger(1, ByteArray(32) { (it + 1).toByte() })
        val pub = Secp256k1.pubKey(key)
        val der = Secp256k1.signDer(key, hash)
        val rl = der[3].toInt()
        fun b32(v: BigInteger) = v.toByteArray().let { b -> ByteArray(32).also { b.takeLast(32).toByteArray().copyInto(it, 32 - minOf(32, b.size)) } }
        val r = b32(BigInteger(1, der.copyOfRange(4, 4 + rl)))
        val s = b32(BigInteger(1, der.copyOfRange(6 + rl, 6 + rl + der[5 + rl].toInt())))
        val good = (0..1).map { byteArrayOf((31 + it).toByte()) + r + s }.single { BitcoinMessage.verifyCompact(it, text, pub) }
        assertFalse(BitcoinMessage.verifyCompact(good, "hello!", pub))
        assertFalse(BitcoinMessage.verifyCompact(good, text, Secp256k1.pubKey(key.add(BigInteger.ONE))))
        assertFalse(BitcoinMessage.verifyCompact(good.copyOf().also { it[0] = (it[0] + 2).toByte() }, text, pub))
        assertFalse(BitcoinMessage.verifyCompact(good.copyOf().also { it[0] = 27 }, text, pub), "an uncompressed header")
        assertFalse(BitcoinMessage.verifyCompact(good.copyOf().also { it[0] = 33 }, text, pub))
        assertFalse(BitcoinMessage.verifyCompact(good.copyOfRange(0, 64), text, pub))
        // a high s (the other half of the curve) is not accepted even though it verifies
        val highS = b32(Secp256k1.N.subtract(BigInteger(1, s)))
        assertFalse(BitcoinMessage.verifyCompact(byteArrayOf(good[0]) + r + highS, text, pub))
        assertFalse(BitcoinMessage.verifyCompact(byteArrayOf(good[0]) + ByteArray(32) + s, text, pub))
        assertTrue(BitcoinMessage.verifyCompact(good, text, pub))
    }
}
