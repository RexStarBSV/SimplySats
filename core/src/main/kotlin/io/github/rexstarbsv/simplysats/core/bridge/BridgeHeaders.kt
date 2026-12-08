// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.bridge

import io.github.rexstarbsv.simplysats.core.BlockHeader
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.Json

/** A header a bridge sent, rebuilt from its fields and checked against the hash it claimed. */
class BridgeHeader(val height: Int, val header: BlockHeader)

/**
 * The header JSON of a relay bridge, exactly as the Sable bridge builds it (its chain routes, read 2026-12-01):
 * `height` (JSON integer, 1 or more), `hash`, `merkleRoot` and `prevHash` (64 hex characters each, display order, the
 * byte order a block explorer shows), `timestamp`, `bits` and `nonce` (JSON integers 0 to 2^32-1; `bits` is the compact
 * target as a NUMBER, never hex text), `version` (a JSON integer, signed 32-bit). The tip answer carries two more
 * fields (`validatedAt`, `peers`), which are ignored. Anything else, a missing field, a repeated key, a fraction or an
 * exponent is refused. The 80 bytes are rebuilt from the fields and their double SHA-256 must equal `hash`; proof of
 * work, linkage, difficulty and time are the header store's to judge.
 */
object BridgeHeaders {

    class BadHeader(message: String) : java.io.IOException(message)

    private val HASH = Regex("^[0-9a-fA-F]{64}$")
    private const val MAX_CHARS = 8 * 1024

    fun parse(text: String): BridgeHeader {
        if (text.length > MAX_CHARS) throw BadHeader("the bridge's header is too long")
        val map = try {
            Json.parse(text) as? Map<*, *> ?: throw BadHeader("the bridge's header is not an object")
        } catch (e: Json.JsonException) {
            throw BadHeader("the bridge's header is not JSON this wallet reads")
        }
        fun whole(name: String, lo: Long, hi: Long): Long {
            val v = map[name] as? Long ?: throw BadHeader("header field $name is not a whole number")
            if (v < lo || v > hi) throw BadHeader("header field $name is out of range")
            return v
        }
        fun hash(name: String): ByteArray {
            val v = map[name] as? String ?: throw BadHeader("header field $name is not text")
            if (!HASH.matches(v)) throw BadHeader("header field $name is not 32 bytes of hex")
            return Hex.decode(v.lowercase()).reversedArray()
        }
        val height = whole("height", 1, Int.MAX_VALUE.toLong()).toInt()
        val version = whole("version", Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()) and 0xffffffffL
        val timestamp = whole("timestamp", 0, 0xffffffffL)
        val nonce = whole("nonce", 0, 0xffffffffL)
        val bits = whole("bits", 0, 0xffffffffL)
        val raw = ByteArray(80)
        putLe(raw, 0, version)
        System.arraycopy(hash("prevHash"), 0, raw, 4, 32)
        System.arraycopy(hash("merkleRoot"), 0, raw, 36, 32)
        putLe(raw, 68, timestamp)
        putLe(raw, 72, bits)
        putLe(raw, 76, nonce)
        val claimed = (map["hash"] as? String)?.takeIf { HASH.matches(it) }?.lowercase()
            ?: throw BadHeader("header field hash is not 32 bytes of hex")
        val header = BlockHeader(raw)
        if (header.hashHex() != claimed) throw BadHeader("the bridge's header does not hash to the hash it claims")
        return BridgeHeader(height, header)
    }

    private fun putLe(dst: ByteArray, off: Int, v: Long) {
        for (i in 0 until 4) dst[off + i] = ((v ushr (8 * i)) and 0xff).toByte()
    }
}
