// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import org.bouncycastle.asn1.sec.SECNamedCurves
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.params.ECDomainParameters
import org.bouncycastle.crypto.params.ECPrivateKeyParameters
import org.bouncycastle.crypto.params.ECPublicKeyParameters
import org.bouncycastle.crypto.signers.ECDSASigner
import org.bouncycastle.crypto.signers.HMacDSAKCalculator
import org.bouncycastle.math.ec.ECPoint
import org.bouncycastle.math.ec.FixedPointCombMultiplier
import java.math.BigInteger

/**
 * secp256k1 primitives: deterministic ECDSA (RFC 6979) producing low-S DER, plus the
 * point arithmetic BIP32 needs. Matches bitcoinx: sign/verify take the 32-byte message hash
 * DIRECTLY (no extra hashing), signatures are DER with S normalised to the lower half of N.
 */
object Secp256k1 {
    private val params = SECNamedCurves.getByName("secp256k1")
    val curve = params.curve
    val G: ECPoint = params.g
    val N: BigInteger = params.n
    private val domain = ECDomainParameters(curve, G, N, params.h)
    private val HALF_N = N.shiftRight(1)

    /** Compressed public key (33 bytes) for a private scalar. */
    fun pubKey(priv: BigInteger): ByteArray = mulG(priv).getEncoded(true)

    /** priv * G with the fixed-point comb multiplier that signing uses too. */
    fun mulG(priv: BigInteger): ECPoint = FixedPointCombMultiplier().multiply(G, priv).normalize()

    fun decodePoint(pub: ByteArray): ECPoint = curve.decodePoint(pub)

    fun compress(point: ECPoint): ByteArray = point.normalize().getEncoded(true)

    /** parentPoint + IL*G , BIP32 non-hardened public child point derivation. */
    fun pointAddTweak(point: ECPoint, tweak: BigInteger): ECPoint =
        point.add(mulG(tweak)).normalize()

    /** Deterministic (RFC 6979) ECDSA over a 32-byte hash → DER-encoded, low-S. */
    fun signDer(priv: BigInteger, hash32: ByteArray): ByteArray {
        val signer = ECDSASigner(HMacDSAKCalculator(SHA256Digest()))
        signer.init(true, ECPrivateKeyParameters(priv, domain))
        val sig = signer.generateSignature(hash32)
        val r = sig[0]
        var s = sig[1]
        if (s > HALF_N) s = N.subtract(s)            // low-S normalisation
        return der(r, s)
    }

    fun verifyDer(pub: ByteArray, hash32: ByteArray, der: ByteArray): Boolean = try {
        val (r, s) = parseDer(der)
        val signer = ECDSASigner()
        signer.init(false, ECPublicKeyParameters(decodePoint(pub), domain))
        signer.verifySignature(hash32, r, s)
    } catch (e: Exception) {
        // A malformed signature or public key is "not valid", never a crash: this
        // is a shared primitive reached from scanned data, so it fails closed on its own rather than
        // relying on every caller to wrap it.
        false
    }

    /**
     * [verifyDer], held to the encoding a transaction signature must have: strict DER (BIP66) and S in the
     * lower half of N, exactly what [signDer] produces. For checking a payer's signature:
     * a signature the network refuses for its encoding is "not valid" here too. [der] is without the
     * sighash byte.
     */
    fun verifyDerStrict(pub: ByteArray, hash32: ByteArray, der: ByteArray): Boolean {
        if (!isStrictDer(der)) return false
        val s = try { parseDer(der).second } catch (e: Exception) { return false }
        if (s > HALF_N) return false
        return verifyDer(pub, hash32, der)
    }

    /** BIP66 IsValidSignatureEncoding, for a DER signature WITHOUT its sighash byte:
     *  0x30 [total-length] 0x02 [R-length] [R] 0x02 [S-length] [S], each integer minimal and positive. */
    private fun isStrictDer(sig: ByteArray): Boolean {
        if (sig.size < 8 || sig.size > 72) return false
        fun b(i: Int) = sig[i].toInt() and 0xff
        if (b(0) != 0x30 || b(1) != sig.size - 2) return false
        val lenR = b(3)
        if (5 + lenR >= sig.size) return false
        val lenS = b(5 + lenR)
        if (lenR + lenS + 6 != sig.size) return false
        if (b(2) != 0x02 || lenR == 0) return false
        if ((b(4) and 0x80) != 0) return false                                   // R negative
        if (lenR > 1 && b(4) == 0 && (b(5) and 0x80) == 0) return false          // R not minimal
        if (b(lenR + 4) != 0x02 || lenS == 0) return false
        if ((b(lenR + 6) and 0x80) != 0) return false                            // S negative
        if (lenS > 1 && b(lenR + 6) == 0 && (b(lenR + 7) and 0x80) == 0) return false   // S not minimal
        return true
    }

    // ── DER ──────────────────────────────────────────────────────────────────────────────────
    fun der(r: BigInteger, s: BigInteger): ByteArray {
        val rb = intBytes(r)
        val sb = intBytes(s)
        val body = ByteArray(2 + rb.size + 2 + sb.size)
        var i = 0
        body[i++] = 0x02; body[i++] = rb.size.toByte(); System.arraycopy(rb, 0, body, i, rb.size); i += rb.size
        body[i++] = 0x02; body[i++] = sb.size.toByte(); System.arraycopy(sb, 0, body, i, sb.size); i += sb.size
        val out = ByteArray(2 + body.size)
        out[0] = 0x30; out[1] = body.size.toByte()
        System.arraycopy(body, 0, out, 2, body.size)
        return out
    }

    /**
     * DER integer body for a positive r/s. BigInteger.toByteArray() already returns the minimal
     * big-endian two's-complement form, which for a positive value is exactly the DER integer
     * content (a leading 0x00 present iff the high bit would otherwise make it negative).
     */
    private fun intBytes(v: BigInteger): ByteArray = v.toByteArray()

    private fun parseDer(der: ByteArray): Pair<BigInteger, BigInteger> {
        // Bounds-checked so a crafted DER (oversized/short length fields) is a clean "bad DER" failure,
        // not an IndexOutOfBounds. Every length is validated to stay within der.
        require(der.size >= 6 && der[0].toInt() == 0x30) { "bad DER" }
        var i = 2
        require(i + 2 <= der.size && der[i].toInt() == 0x02) { "bad DER r" }
        val rlen = der[i + 1].toInt() and 0xff; i += 2
        require(rlen > 0 && i + rlen <= der.size) { "bad DER r length" }
        val r = BigInteger(1, signedTrim(der.copyOfRange(i, i + rlen))); i += rlen
        require(i + 2 <= der.size && der[i].toInt() == 0x02) { "bad DER s" }
        val slen = der[i + 1].toInt() and 0xff; i += 2
        require(slen > 0 && i + slen <= der.size) { "bad DER s length" }
        val s = BigInteger(1, signedTrim(der.copyOfRange(i, i + slen)))
        return r to s
    }

    private fun signedTrim(b: ByteArray): ByteArray =
        if (b.isNotEmpty() && b[0].toInt() == 0) b.copyOfRange(1, b.size) else b
}
