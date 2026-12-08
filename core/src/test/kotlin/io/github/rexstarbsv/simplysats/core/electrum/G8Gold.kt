// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.electrum

import io.github.rexstarbsv.simplysats.core.JsonReader
import java.io.File
import java.math.BigInteger
import java.security.MessageDigest

/**
 * Builds gold/g8-scripthash.json: the ElectrumX script hash of every G1c sample address. The hashing here is written
 * out on its own (BigInteger base58, MessageDigest) and shares nothing with the app's Address and Scripthash code.
 * `gradle :core:writeG8Gold` rewrites the file; the gold test compares the app code and this code to it.
 */
object G8Gold {
    private const val B58 = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    fun independentScript(address: String): ByteArray {
        var n = BigInteger.ZERO
        for (c in address) n = n.multiply(BigInteger.valueOf(58)).add(BigInteger.valueOf(B58.indexOf(c).also { require(it >= 0) }.toLong()))
        val body = n.toByteArray().let { if (it.size > 1 && it[0] == 0.toByte()) it.copyOfRange(1, it.size) else it }
        val zeros = address.takeWhile { it == '1' }.length
        val raw = ByteArray(zeros) + body
        require(raw.size == 25 && raw[0] == 0.toByte())
        val sha = MessageDigest.getInstance("SHA-256")
        require(sha.digest(sha.digest(raw.copyOfRange(0, 21))).copyOfRange(0, 4).contentEquals(raw.copyOfRange(21, 25)))
        return byteArrayOf(0x76, 0xa9.toByte(), 0x14) + raw.copyOfRange(1, 21) + byteArrayOf(0x88.toByte(), 0xac.toByte())
    }

    fun independentScripthash(address: String): String =
        hex(MessageDigest.getInstance("SHA-256").digest(independentScript(address)).reversedArray())

    @Suppress("UNCHECKED_CAST")
    fun build(g1: File): String {
        val wallets = JsonReader.parseObject(g1.readText(Charsets.UTF_8))["wallets"] as List<Map<String, Any?>>
        val rows = ArrayList<String>()
        for (w in wallets) {
            for ((chain, key) in listOf(0 to "receive_m_44h_0h_0h_0_i", 1 to "change_m_44h_0h_0h_1_i")) {
                (w[key] as List<String>).forEachIndexed { i, addr ->
                    rows += """  {"wallet": "${w["id"]}", "chain": $chain, "index": $i, "address": "$addr", """ +
                        """"script_hex": "${hex(independentScript(addr))}", "scripthash": "${independentScripthash(addr)}"}"""
                }
            }
        }
        return """{
 "header": {
  "set": "G8 ElectrumX script hashes of the G1c sample addresses",
  "source": [
   {
    "title": "ElectrumX protocol, blockchain.scripthash methods: the SHA-256 of the output script, byte order reversed, as hex",
    "licence": "protocol description, facts only"
   },
   {
    "title": "g1-simplysats-wallets.json (the addresses)",
    "licence": "own, MIT"
   }
  ],
  "licence_of_source": "Own work, MIT. Addresses come from g1-simplysats-wallets.json.",
  "how_produced": "gradle :core:writeG8Gold: base58check decode with BigInteger, P2PKH script built by hand, SHA-256 with MessageDigest, bytes reversed.",
  "how_cross_checked": "GoldVectorsTest recomputes every value with the app code (Address, Scripthash) and again with the independent code in G8Gold.",
  "date": "2026-12-01"
 },
 "vectors": [
${rows.joinToString(",\n")}
 ]
}
"""
    }

    @JvmStatic
    fun main(args: Array<String>) {
        File(args[1]).writeText(build(File(args[0])), Charsets.UTF_8)
    }
}
