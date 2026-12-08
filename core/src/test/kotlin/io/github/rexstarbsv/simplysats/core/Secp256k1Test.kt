// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.math.BigInteger
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * verifyDer is a shared primitive reached from SCANNED data, so it must fail CLOSED: a crafted DER
 * signature (bad length fields) or a bad public key is "not valid", never an uncaught crash. Before the fix, a short/oversized length reached an IndexOutOfBounds in parseDer and
 * propagated out of verifyDer (which did not catch); now it is a clean false.
 */
class Secp256k1Test {
    private val priv = BigInteger.valueOf(0xC0FFEE)
    private val pub = Secp256k1.pubKey(priv)
    private val msg = MessageDigest.getInstance("SHA-256").digest("hello".toByteArray())

    @Test fun a_real_signature_round_trips() {
        assertTrue(Secp256k1.verifyDer(pub, msg, Secp256k1.signDer(priv, msg)))
    }

    @Test fun a_signature_over_a_different_message_does_not_verify() {
        val other = MessageDigest.getInstance("SHA-256").digest("world".toByteArray())
        assertFalse(Secp256k1.verifyDer(pub, other, Secp256k1.signDer(priv, msg)))
    }

    @Test fun malformed_der_fails_closed_without_crashing() {
        val garbage = listOf(
            ByteArray(0),                               // empty
            Hex.decode("30"),                           // just the SEQUENCE tag
            Hex.decode("ffffffffffffffff"),             // 8 bytes, not a SEQUENCE
            Hex.decode("30080220" + "11223344"),        // SEQUENCE but r length 0x20 overruns an 8-byte buffer
            Hex.decode("30060221" + "1122330220"),      // r length 0x21 overruns; misshapen s
            Hex.decode("deadbeefdeadbeefdeadbeef"),     // random bytes
        )
        for (c in garbage) assertFalse(Secp256k1.verifyDer(pub, msg, c), "verifyDer must be false, not crash, for ${Hex.encode(c)}")
    }

    @Test fun a_bad_public_key_fails_closed() {
        assertFalse(Secp256k1.verifyDer(Hex.decode("00".repeat(33)), msg, Secp256k1.signDer(priv, msg)))
    }
}
