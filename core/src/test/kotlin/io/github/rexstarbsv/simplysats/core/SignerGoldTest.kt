// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.signer.RequestCoin
import io.github.rexstarbsv.simplysats.core.signer.ChangeClaim
import io.github.rexstarbsv.simplysats.core.signer.SignerInvite
import io.github.rexstarbsv.simplysats.core.signer.SignerWire
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The frozen vectors of the compatible offline signer for a standard account (gold/g10-signer): every value is
 * reproduced byte for byte, for the words alone and for the words with the 25th word.
 */
class SignerGoldTest {
    @Suppress("UNCHECKED_CAST")
    private val doc = JsonReader.parseObject(GoldFiles.text("g10-signer/standard-account-vectors.json"))
    @Suppress("UNCHECKED_CAST")
    private val cases = doc["cases"] as Map<String, Map<String, Any?>>
    private val mnemonic = doc["mnemonic"] as String
    private val invite = SignerInvite(doc["instance"] as String, doc["account_ref"] as String, "My wallet", "My wallet")

    private fun Map<String, Any?>.s(k: String) = this[k] as String

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.m(k: String) = this[k] as Map<String, Any?>

    private fun forEachCase(f: (String, Map<String, Any?>, Bip32) -> Unit) {
        assertEquals(setOf("no_25th_word", "with_25th_word"), cases.keys)
        for ((name, c) in cases) f(name, c, Keygen.account(mnemonic, c.s("passphrase")))
    }

    @Test
    fun theAccountAndTheFirstAddress() = forEachCase { name, c, account ->
        assertEquals(c.s("account_xpub"), account.xpub(), name)
        assertEquals(c.s("account_pubkey"), Hex.encode(account.pubKey), name)
        assertEquals(c.s("first_address"), WatchOnly.receiveAddress(c.s("account_xpub"), 0, Address.P2PKH_MAINNET), name)
        assertEquals(c.s("device_pubkey").length, 66)
    }

    @Test
    fun theExportIsReadAndEveryDigestMatches() = forEachCase { name, c, account ->
        val export = c.m("export")
        val body = export.m("body")
        assertEquals(c.s("export_canonical_body"), SignerWire.canonical(body), name)
        assertEquals(c.s("export_digest_sha256"), Hex.encode(SignerWire.exportDigest(body)), name)
        val read = SignerWire.readExport(SignerWire.canonical(export).toByteArray(), invite)
        assertEquals(c.s("account_xpub"), read.xpub, name)
        assertEquals(c.s("device_pubkey"), read.deviceHex, name)
        assertContentEquals(account.pubKey, read.accountPub, name)
        assertEquals("Phone", read.name)
    }

    private class Parsed(val tx: Tx, val coins: List<RequestCoin>, val parents: Map<String, ByteArray>, val change: List<ChangeClaim>)

    @Suppress("UNCHECKED_CAST")
    private fun parseRequest(text: String, xpub: String): Parsed {
        val r = JsonReader.parseObject(text)
        val tx = txFromHex(r.s("tx"))
        val coins = (r["inputs"] as List<Map<String, Any?>>).map {
            val d = it["derivation"] as List<Long>
            val index = (it["index"] as Long).toInt()
            RequestCoin(index, it["value"] as Long, Hex.decode(it.s("script_code")), d[0], d[1], Hex.encode(tx.inputs[index].prevHash.reversedArray()))
        }
        val parents = (r["parents"] as Map<String, String>).mapValues { Hex.decode(it.value) }
        val change = (r["change_outputs"] as List<Map<String, Any?>>).map {
            ChangeClaim((it["index"] as Long).toInt(), (it["derivation"] as List<Long>)[1], Hex.decode(it.s("script_code")))
        }
        for (c in coins) assertContentEquals(TxBuilder.p2pkhScript(WatchOnly.publicKeyAt(xpub, c.chain, c.keyIndex)), c.scriptCode)
        return Parsed(tx, coins, parents, change)
    }

    @Test
    fun theRequestTextIsBuiltFromTheSameInputs() = forEachCase { name, c, account ->
        val p = parseRequest(c.s("request_text"), c.s("account_xpub"))
        val text = SignerWire.requestText("std-profile", invite.instance, account.pubKey, "My wallet", invite.accountRef, p.tx, p.coins, p.parents, p.change)
        assertEquals(c.s("request_text"), text, name)
        // every parent hashes to the txid it is sent under, and is exactly the parents of the inputs
        assertEquals(p.coins.map { it.txidHex }.toSet(), p.parents.keys, name)
        for ((txid, raw) in p.parents) assertEquals(txid, Tx.parseExact(raw).txidHex(), name)
        // the change claimed is the key at 1/j below the account
        for (ch in p.change) assertContentEquals(p.tx.outputs[ch.outputIndex].script, ch.script)
    }

    @Test
    fun theResponseIsVerifiedAndThePhoneMakesTheSameSignatures() = forEachCase { name, c, account ->
        val p = parseRequest(c.s("request_text"), c.s("account_xpub"))
        val signed = SignerWire.readResponse(c.s("response_text").toByteArray(), "std-profile", account.pubKey, c.s("account_xpub"), p.tx, p.coins)
        assertEquals(2, signed.inputs.size, name)
        @Suppress("UNCHECKED_CAST")
        val sigs = c.m("response")["signatures"] as List<Map<String, Any?>>
        for (coin in p.coins) {
            val key = Keygen.signingKey(account, coin.chain, coin.keyIndex)
            val own = TxBuilder.signHash(Bip143.sighash(p.tx, coin.index, coin.valueSats, coin.scriptCode), key)
            assertEquals(sigs[coin.index].s("signature"), Hex.encode(own), "$name input ${coin.index}")
            assertEquals(Hex.encode(key.pubKey), sigs[coin.index].s("pubkey"), name)
        }
        assertContentEquals(c.s("response_text").toByteArray(), SignerWire.canonical(c.m("response")).toByteArray(), name)
    }

    private fun issued() = Instant.parse("2026-11-13T10:00:00Z").epochSecond

    @Test
    fun theKeyCheckOfTheFirstFormStillChecks() = forEachCase { name, c, _ ->
        val challenge = SignerWire.challengeText("My wallet", "0123456789abcdef0123456789abcdef", issued(), issued() + 900)
        val response = JsonReader.parseObject(c.s("keycheck_response_text"))
        assertEquals(SignerWire.challengeSha256(challenge), response.s("challenge_sha256"), name)
        assertEquals(c.s("keycheck_pubkey"), Hex.encode(WatchOnly.publicKeyAt(c.s("account_xpub"), 0, 0)), name)
        assertEquals(c.s("keycheck_signature"), response.s("signature"), name)
        val part = mapOf("challenge_sha256" to response["challenge_sha256"], "pubkey" to response["pubkey"], "signature" to response["signature"])
        SignerWire.checkKeyCheck(part, challenge, c.s("account_xpub"))
    }
}
