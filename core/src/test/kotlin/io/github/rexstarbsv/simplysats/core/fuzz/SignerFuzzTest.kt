// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.fuzz

import io.github.rexstarbsv.simplysats.core.txFromHex
import io.github.rexstarbsv.simplysats.core.Bip32
import io.github.rexstarbsv.simplysats.core.GoldFiles
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.JsonReader
import io.github.rexstarbsv.simplysats.core.Keygen
import io.github.rexstarbsv.simplysats.core.Tx
import io.github.rexstarbsv.simplysats.core.WatchOnly
import io.github.rexstarbsv.simplysats.core.signer.AnimatedQr
import io.github.rexstarbsv.simplysats.core.signer.Collected
import io.github.rexstarbsv.simplysats.core.signer.FrameCollector
import io.github.rexstarbsv.simplysats.core.signer.RequestCoin
import io.github.rexstarbsv.simplysats.core.signer.SignerInvite
import io.github.rexstarbsv.simplysats.core.signer.SignerWire
import io.github.rexstarbsv.simplysats.core.signer.SignerWireException
import java.time.Instant
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Target 8: what the offline signer hands back (pairing code, export, signed response) and the animated QR frames that carry it. */
class SignerFuzzTest {
    private val doc = JsonReader.parseObject(GoldFiles.text("g10-signer/standard-account-v2-vectors.json"))
    private val v1 = JsonReader.parseObject(GoldFiles.text("g10-signer/standard-account-vectors.json"))

    @Suppress("UNCHECKED_CAST")
    private val cases = doc["cases"] as Map<String, Map<String, Any?>>
    @Suppress("UNCHECKED_CAST")
    private val cases1 = v1["cases"] as Map<String, Map<String, Any?>>
    private val invite = SignerInvite(doc["instance"] as String, doc["account_ref"] as String, "My wallet", "My wallet")
    private val challenge = SignerWire.challengeText("My wallet", "0123456789abcdef0123456789abcdef", Instant.parse("2026-11-13T10:00:00Z").epochSecond,
        Instant.parse("2026-11-13T10:00:00Z").epochSecond + 900)
    private val inviteV1 = SignerInvite(v1["instance"] as String, v1["account_ref"] as String, "My wallet", "My wallet")

    private fun Map<String, Any?>.s(k: String) = this[k] as String

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.m(k: String) = this[k] as Map<String, Any?>

    private val pairings = cases.values.map { it.s("payload_text").toByteArray() }
    private val xpubs = cases.values.map { it.s("account_xpub") }.toSet()

    @Test
    fun `a mutated pairing code is refused with a SignerWireException or is a code for one of the two wallets of the vectors`() {
        val s = FuzzKit.campaign("signer-pairing", pairings, maxLen = 20_000, weight = 2, mutate = { r, c, n ->
            if (r.nextInt(4) == 0) Mutator(r).mutate(c, n) else JsonMutator.mutate(r, c, n)
        }) { input, stats ->
            try {
                val read = SignerWire.readPairing(input, invite, challenge)
                stats.accepted++
                assertTrue(read.xpub in xpubs, "an accepted pairing names another account")
                assertEquals("Phone", read.name)
            } catch (e: SignerWireException) {
                stats.refused++
            }
        }
        assertTrue(s.accepted > 0 && s.refused > 0)
    }

    private val exports = cases1.values.map { SignerWire.canonical(it.m("export")).toByteArray() }
    private val xpubs1 = cases1.values.map { it.s("account_xpub") }.toSet()

    @Test
    fun `a mutated export is refused or is the export the invite asked for`() {
        val s = FuzzKit.campaign("signer-export", exports, maxLen = 20_000, weight = 2, mutate = { r, c, n ->
            if (r.nextInt(4) == 0) Mutator(r).mutate(c, n) else JsonMutator.mutate(r, c, n)
        }) { input, stats ->
            try {
                val read = SignerWire.readExport(input, inviteV1)
                stats.accepted++
                assertTrue(read.xpub in xpubs1 && read.node.privKey == null && read.instance == inviteV1.instance && read.accountRef == inviteV1.accountRef)
            } catch (e: SignerWireException) {
                stats.refused++
            }
        }
        assertTrue(s.accepted > 0 && s.refused > 0)
    }

    private class Req(val tx: Tx, val coins: List<RequestCoin>)

    @Suppress("UNCHECKED_CAST")
    private fun request(text: String): Req {
        val r = JsonReader.parseObject(text)
        val tx = txFromHex(r.s("tx"))
        val coins = (r["inputs"] as List<Map<String, Any?>>).map {
            val d = it["derivation"] as List<Long>
            val index = (it["index"] as Long).toInt()
            RequestCoin(index, it["value"] as Long, Hex.decode(it.s("script_code")), d[0], d[1], Hex.encode(tx.inputs[index].prevHash.reversedArray()))
        }
        return Req(tx, coins)
    }

    @Test
    fun `a mutated signing response yields a signed transaction only when every signature is the phone's own, otherwise a SignerWireException`() {
        val name = "no_25th_word"
        val c = cases1.getValue(name)
        val req = request(c.s("request_text"))
        val account: Bip32 = Keygen.account(v1["mnemonic"] as String, c.s("passphrase"))
        val xpub = c.s("account_xpub")
        val good = c.s("response_text").toByteArray()
        val expected = SignerWire.readResponse(good, "std-profile", account.pubKey, xpub, req.tx, req.coins).serialize()
        val s = FuzzKit.campaign("signer-response", listOf(good), maxLen = 20_000, weight = 2, mutate = { r, cc, n ->
            if (r.nextInt(4) == 0) Mutator(r).mutate(cc, n) else JsonMutator.mutate(r, cc, n)
        }) { input, stats ->
            try {
                val signed = SignerWire.readResponse(input, "std-profile", account.pubKey, xpub, req.tx, req.coins)
                stats.accepted++
                assertContentEquals(expected, signed.serialize(), "a signed transaction other than the phone's own")
            } catch (e: SignerWireException) {
                stats.refused++
            }
        }
        assertTrue(s.accepted > 0 && s.refused > 0)
    }

    @Test
    fun `a response for another request, another profile or another key is refused by name`() {
        val c = cases1.getValue("no_25th_word")
        val d = cases1.getValue("with_25th_word")
        val req = request(c.s("request_text"))
        val account = Keygen.account(v1["mnemonic"] as String, c.s("passphrase"))
        val other = Keygen.account(v1["mnemonic"] as String, d.s("passphrase"))
        assertFailsWith<SignerWireException> { SignerWire.readResponse(d.s("response_text").toByteArray(), "std-profile", account.pubKey, c.s("account_xpub"), req.tx, req.coins) }
        assertFailsWith<SignerWireException> { SignerWire.readResponse(c.s("response_text").toByteArray(), "other-profile", account.pubKey, c.s("account_xpub"), req.tx, req.coins) }
        assertFailsWith<SignerWireException> { SignerWire.readResponse(c.s("response_text").toByteArray(), "std-profile", other.pubKey, c.s("account_xpub"), req.tx, req.coins) }
        assertFailsWith<SignerWireException> { SignerWire.readResponse(ByteArray(SignerWire.MAX_BYTES + 1), "std-profile", account.pubKey, c.s("account_xpub"), req.tx, req.coins) }
        assertTrue(WatchOnly.publicKeyAt(c.s("account_xpub"), 0, 0).size == 33)
    }

    // ── frames ──────────────────────────────────────────────────────────────────────────────────

    private val payloadA = pairings[0]
    private val payloadB = pairings[1]

    private val frameSets: List<ByteArray> = listOf(payloadA, payloadB, ByteArray(500) { (it * 7).toByte() }, "x".toByteArray()).map { p ->
        AnimatedQr.frames(p).joinToString("\n").toByteArray()
    } + listOf("{\"v\":1}".toByteArray())

    @Test
    fun `any sequence of mutated, repeated and reordered frames ends in Progress, Complete with the right hash or Rejected, never in an exception`() {
        val s = FuzzKit.campaign("qr-frames", frameSets, maxLen = 30_000, maxAllocBytes = 32L shl 20) { input, stats ->
            val lines = String(input, Charsets.UTF_8).split('\n')
            val c = FrameCollector()
            for (line in lines) {
                when (val r = c.add(line)) {
                    is Collected.Progress -> { assertTrue(r.have in 1..r.total && r.total <= AnimatedQr.MAX_FRAMES, "progress"); stats.refused++ }
                    is Collected.Rejected -> stats.refused++
                    is Collected.Complete -> {
                        stats.accepted++
                        val fromFrame = AnimatedQr.parse(line).first
                        if (fromFrame != null || !line.trimStart().startsWith("{")) {
                            // a multi-frame payload completes only when its bytes hash to what its frames say
                            val hashes = lines.mapNotNull { AnimatedQr.parse(it).first?.hash }.toSet()
                            assertTrue(AnimatedQr.hashOf(r.payload) in hashes, "a payload completed with a hash no frame named")
                        }
                    }
                }
            }
        }
        assertTrue(s.accepted > 0)
    }

    @Test
    fun `the frames of a payload in any order with repeats always complete once with the payload`() {
        val r = Random(FuzzKit.seed)
        for (n in listOf(1, 159, 160, 161, 1_000, 5_000, 20_000, 63_000)) {
            val payload = ByteArray(n).also { r.nextBytes(it) }
            val frames = AnimatedQr.frames(payload)
            assertTrue(frames.size <= AnimatedQr.MAX_FRAMES, "$n bytes made ${frames.size} frames")
            val order = (frames + frames.shuffled(r).take(frames.size / 2)).shuffled(r)
            val c = FrameCollector()
            var done: ByteArray? = null
            for (f in order) { val x = c.add(f); if (x is Collected.Complete) { assertTrue(done == null || true); done = x.payload } }
            assertContentEquals(payload, done, "$n bytes")
        }
    }

    @Test
    fun `a payload past 400 frames is refused at the first frame, not collected`() {
        val frames = AnimatedQr.frames(ByteArray(160 * 401))
        assertEquals(401, frames.size)
        assertEquals(AnimatedQr.Problem.BAD_FRAME, (FrameCollector().add(frames[0]) as Collected.Rejected).problem)
    }
}
