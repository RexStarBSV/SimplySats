// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.signer

import io.github.rexstarbsv.simplysats.core.Base64Std
import io.github.rexstarbsv.simplysats.core.Bip143
import io.github.rexstarbsv.simplysats.core.Bip32
import io.github.rexstarbsv.simplysats.core.ExtendedFormat
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.Json
import io.github.rexstarbsv.simplysats.core.LE
import io.github.rexstarbsv.simplysats.core.Secp256k1
import io.github.rexstarbsv.simplysats.core.Tx
import io.github.rexstarbsv.simplysats.core.TxBuilder
import io.github.rexstarbsv.simplysats.core.WatchOnly
import java.math.BigInteger
import java.security.MessageDigest

/** Why a payload of the offline signer was refused. Never carries any of the scanned text. */
enum class SignerProblem {
    NOT_JSON, WRONG_VERSION, WRONG_TYPE, BAD_MEMBERS, BAD_VALUE, TOO_BIG,

    // the export
    WRONG_MODE, EXPORT_SIGNATURE, XPUB_NOT_ACCOUNT, XPUB_KEY_MISMATCH, WRONG_INSTANCE, WRONG_ACCOUNT_REF,

    // the key check
    KEYCHECK_CHALLENGE, KEYCHECK_KEY, KEYCHECK_SIGNATURE,

    // the response
    WRONG_PROFILE, WRONG_SIGNER, SIGNATURE_COUNT, SIGNATURE_INPUT, SIGNATURE_KEY, SIGNATURE_INVALID,
}

/** Which part of a pairing code a fault is in: the code as a whole, the export inside it, or the key check inside it. */
enum class PairPart { MESSAGE, EXPORT, KEY_CHECK }

class SignerWireException(val problem: SignerProblem, val part: PairPart = PairPart.MESSAGE) : Exception(problem.name)

/** What the phone asks the signer to enrol with: it names the entry and nothing else. */
data class SignerInvite(val instance: String, val accountRef: String, val instanceName: String, val accountLabel: String)

/** A checked export: the account node, the device that made it, and the names it carries. */
class SignerExport(
    val instance: String, val accountRef: String, val name: String, val accountLabel: String,
    val xpub: String, val accountPub: ByteArray, val device: ByteArray, val node: Bip32,
    /** The key check of a pairing code, already verified by [SignerWire.readPairing]; null for a bare export. */
    val keyCheck: Map<String, Any?>? = null,
) {
    val deviceHex: String get() = Hex.encode(device)
    override fun toString(): String = "SignerExport(hidden)"
}

/** One coin the signer is asked to sign for: its place in the transaction, its value, and the key's place under the account. */
class RequestCoin(val index: Int, val valueSats: Long, val scriptCode: ByteArray, val chain: Long, val keyIndex: Long, val txidHex: String)

/** A change output the request claims: its place in the transaction and the key below the account that it pays. */
class ChangeClaim(val outputIndex: Int, val keyIndex: Long, val script: ByteArray)

/**
 * The wire format of the compatible offline signer for a standard account, version 1 (BRC-225 transport, see
 * gold/FORMAT-LEDGER.md). Every reader refuses a `v` other than the JSON integer 1, an unknown or missing member and any
 * type not listed. Payloads are canonical JSON (sorted keys, no spaces).
 */
object SignerWire {
    const val VERSION = 1L
    const val MODE = "standard"
    const val PROFILE_ID = "std-profile"
    const val T_INVITE = "cold-signer-invite"
    const val T_EXPORT = "cold-signer-export"
    const val T_EXPORT_KEYCHECK = "cold-signer-export-keycheck"
    const val PAIRING_VERSION = 2L
    const val T_REQUEST = "cold-signer-request"
    const val T_RESPONSE = "cold-signer-response"
    const val EXPORT_DOMAIN = "cold-signer-export-v1"
    const val KEYCHECK_PURPOSE = "Signer key check"
    const val SIGHASH_BYTE = 0x41

    /** A scanned payload larger than this is refused before it is read. */
    const val MAX_BYTES = 400_000

    // ---- canonical JSON ------------------------------------------------------------------------------------------

    /** Sorted keys, no spaces. Strings keep their characters except `"`, `\` and control characters ([asciiOnly] also escapes non-ASCII). */
    fun canonical(value: Any?, asciiOnly: Boolean = false): String = StringBuilder().also { put(it, value, asciiOnly) }.toString()

    private fun put(out: StringBuilder, v: Any?, ascii: Boolean) {
        when (v) {
            null -> out.append("null")
            is String -> str(out, v, ascii)
            is Boolean -> out.append(v.toString())
            is Int, is Long -> out.append(v.toString())
            is Map<*, *> -> {
                out.append('{')
                var first = true
                for (k in v.keys.map { it as String }.sorted()) {
                    if (!first) out.append(',')
                    first = false
                    str(out, k, ascii)
                    out.append(':')
                    put(out, v[k], ascii)
                }
                out.append('}')
            }
            is List<*> -> {
                out.append('[')
                v.forEachIndexed { i, x -> if (i > 0) out.append(','); put(out, x, ascii) }
                out.append(']')
            }
            else -> throw IllegalArgumentException("cannot write ${v.javaClass.simpleName}")
        }
    }

    private fun str(out: StringBuilder, s: String, ascii: Boolean) {
        out.append('"')
        for (c in s) {
            when {
                c == '"' -> out.append("\\\"")
                c == '\\' -> out.append("\\\\")
                c == '\n' -> out.append("\\n")
                c == '\r' -> out.append("\\r")
                c == '\t' -> out.append("\\t")
                c == '\b' -> out.append("\\b")
                c == '\u000c' -> out.append("\\f")
                c < ' ' || (ascii && c.code > 0x7f) -> out.append("\\u").append(c.code.toString(16).padStart(4, '0'))
                else -> out.append(c)
            }
        }
        out.append('"')
    }

    // ---- 1. invite -----------------------------------------------------------------------------------------------

    /** The invite of pairing v2: the entry's names and the key check challenge the signer will sign, in one code. */
    fun inviteText(i: SignerInvite, challenge: String): String = canonical(
        mapOf("v" to PAIRING_VERSION, "type" to T_INVITE, "mode" to MODE, "instance" to i.instance, "account_ref" to i.accountRef,
            "instance_name" to i.instanceName, "account_label" to i.accountLabel,
            "keycheck" to mapOf("network" to "mainnet", "challenge" to challenge)),
    )

    // ---- 2. export -----------------------------------------------------------------------------------------------

    /** Reads and checks an export against the invite the phone showed. Throws [SignerWireException]. */
    fun readExport(bytes: ByteArray, invite: SignerInvite): SignerExport = readExport(objectOf(bytes), invite)

    private fun readExport(top: Map<String, Any?>, invite: SignerInvite): SignerExport {
        exactly(top, "body", "sig")
        val body = top["body"] as? Map<*, *> ?: bad(SignerProblem.BAD_VALUE)
        @Suppress("UNCHECKED_CAST")
        val b = body as Map<String, Any?>
        header(b, T_EXPORT)
        exactly(b, "v", "type", "instance", "account_ref", "mode", "name", "account_label", "xpub", "account_pubkey", "device")
        val instance = text(b, "instance")
        val accountRef = text(b, "account_ref")
        val name = text(b, "name")
        val label = text(b, "account_label")
        val xpubText = text(b, "xpub")
        val accountPub = pubkey(b, "account_pubkey")
        val device = pubkey(b, "device")
        if (text(b, "mode") != MODE) bad(SignerProblem.WRONG_MODE)
        val der = lowerHex(text(top, "sig")) ?: bad(SignerProblem.BAD_VALUE)
        val signed = listOf(false, true).any { ascii ->
            val digest = MessageDigest.getInstance("SHA-256").digest((EXPORT_DOMAIN + canonical(b, ascii)).toByteArray(Charsets.UTF_8))
            Secp256k1.verifyDerStrict(device, digest, der)
        }
        if (!signed) bad(SignerProblem.EXPORT_SIGNATURE)
        val node = try { ExtendedFormat.parseXpub(xpubText) } catch (e: Exception) { bad(SignerProblem.BAD_VALUE) }
        if (node.privKey != null || node.depth != 3 || node.childNumber != Bip32.HARDENED) bad(SignerProblem.XPUB_NOT_ACCOUNT)
        if (!node.pubKey.contentEquals(accountPub)) bad(SignerProblem.XPUB_KEY_MISMATCH)
        if (instance != invite.instance) bad(SignerProblem.WRONG_INSTANCE)
        if (accountRef != invite.accountRef) bad(SignerProblem.WRONG_ACCOUNT_REF)
        return SignerExport(instance, accountRef, name, label, xpubText, accountPub, device, node)
    }

    /** The digest the export signature covers: SHA-256 of the domain text and the canonical body. */
    fun exportDigest(body: Map<String, Any?>): ByteArray =
        MessageDigest.getInstance("SHA-256").digest((EXPORT_DOMAIN + canonical(body)).toByteArray(Charsets.UTF_8))

    // ---- 3. key check --------------------------------------------------------------------------------------------

    /** The v1 ownership challenge of the key check. [issued] and [expires] are written as UTC seconds, `2026-11-13T10:00:00Z`. */
    fun challengeText(verifier: String, nonceHex: String, issuedSeconds: Long, expiresSeconds: Long): String =
        "BSV address ownership challenge v1\nPurpose: $KEYCHECK_PURPOSE\nVerifier: $verifier\nNetwork: mainnet\nNonce: $nonceHex\n" +
            "Issued: ${utc(issuedSeconds)}\nExpires: ${utc(expiresSeconds)}"

    private val UTC_TIME = Regex("""\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}Z""")
    private val NONCE_HEX = Regex("[0-9a-f]{32}")

    /** Whether [text] is a challenge in the format of [challengeText] with Purpose exactly [KEYCHECK_PURPOSE]. */
    fun isKeyCheckChallenge(text: String): Boolean {
        val lines = text.split('\n')
        if (lines.size != 7) return false
        val verifier = lines[2].removePrefix("Verifier: ")
        return lines[0] == "BSV address ownership challenge v1" && lines[1] == "Purpose: $KEYCHECK_PURPOSE" &&
            lines[2].startsWith("Verifier: ") && verifier.isNotEmpty() && lines[3] == "Network: mainnet" &&
            lines[4].startsWith("Nonce: ") && NONCE_HEX.matches(lines[4].removePrefix("Nonce: ")) &&
            lines[5].startsWith("Issued: ") && UTC_TIME.matches(lines[5].removePrefix("Issued: ")) &&
            lines[6].startsWith("Expires: ") && UTC_TIME.matches(lines[6].removePrefix("Expires: "))
    }

    private fun utc(seconds: Long): String = java.time.Instant.ofEpochSecond(seconds).toString().let {
        if (it.length == 20) it else it.substringBefore('.').substringBefore('Z') + "Z"
    }

    fun challengeSha256(challenge: String): String = Hex.encode(MessageDigest.getInstance("SHA-256").digest(challenge.toByteArray(Charsets.UTF_8)))

    /**
     * Checks the key check of a pairing code: the hash of OUR challenge, the key WE derive at m/44'/0'/0'/0/0 from the
     * account xpub (never the one the code names alone), and the compact signature over the message hash, strictly.
     * Throws [SignerWireException]. A failure means the two unlocks did not open the same seed.
     */
    fun checkKeyCheck(m: Map<String, Any?>, challenge: String, accountXpub: String) {
        exactly(m, "challenge_sha256", "pubkey", "signature")
        if (text(m, "challenge_sha256") != challengeSha256(challenge)) bad(SignerProblem.KEYCHECK_CHALLENGE)
        val mine = WatchOnly.publicKeyAt(accountXpub, 0, 0)
        val named = pubkey(m, "pubkey")
        if (!named.contentEquals(mine)) bad(SignerProblem.KEYCHECK_KEY)
        val sig = try { Base64Std.decode(text(m, "signature")) } catch (e: IllegalArgumentException) { bad(SignerProblem.BAD_VALUE) }
        if (!BitcoinMessage.verifyCompact(sig, challenge, mine)) bad(SignerProblem.KEYCHECK_SIGNATURE)
    }

    /**
     * Reads the code the signer shows after an invite of pairing v2: `v` the JSON integer 2, the type, exactly the listed
     * members; the export checked exactly as in v1 against [invite]; then the key check against [challenge], the one the
     * invite carried, with the key derived from the export's xpub. Throws [SignerWireException] naming the part that failed.
     */
    fun readPairing(bytes: ByteArray, invite: SignerInvite, challenge: String): SignerExport {
        val top = objectOf(bytes)
        if (top["v"] != PAIRING_VERSION) bad(if ("v" in top) SignerProblem.WRONG_VERSION else SignerProblem.BAD_MEMBERS)
        val type = top["type"] as? String ?: bad(SignerProblem.BAD_MEMBERS)
        if (type != T_EXPORT_KEYCHECK) bad(SignerProblem.WRONG_TYPE)
        exactly(top, "v", "type", "export", "keycheck")
        @Suppress("UNCHECKED_CAST")
        val export = top["export"] as? Map<String, Any?> ?: bad(SignerProblem.BAD_VALUE)
        @Suppress("UNCHECKED_CAST")
        val keycheck = top["keycheck"] as? Map<String, Any?> ?: bad(SignerProblem.BAD_VALUE)
        val read = try {
            readExport(export, invite)
        } catch (e: SignerWireException) {
            throw SignerWireException(e.problem, PairPart.EXPORT)
        }
        try {
            checkKeyCheck(keycheck, challenge, read.xpub)
        } catch (e: SignerWireException) {
            throw SignerWireException(e.problem, PairPart.KEY_CHECK)
        }
        return SignerExport(read.instance, read.accountRef, read.name, read.accountLabel, read.xpub, read.accountPub, read.device, read.node, keycheck)
    }

    /**
     * What a signer's invite reader checks of an invite of pairing v2 (the refusals of the vectors), so the phone can
     * test that nothing it writes is one. Null when the invite reads; else the first thing wrong.
     */
    fun inviteProblem(bytes: ByteArray): SignerProblem? = try {
        val m = objectOf(bytes)
        if (m["v"] != PAIRING_VERSION) bad(if ("v" in m) SignerProblem.WRONG_VERSION else SignerProblem.BAD_MEMBERS)
        exactly(m, "v", "type", "mode", "instance", "account_ref", "instance_name", "account_label", "keycheck")
        if (m["type"] != T_INVITE) bad(SignerProblem.WRONG_TYPE)
        if (m["mode"] != MODE) bad(SignerProblem.WRONG_MODE)
        pubkey(m, "instance")
        text(m, "account_ref"); text(m, "instance_name"); text(m, "account_label")
        @Suppress("UNCHECKED_CAST")
        val k = m["keycheck"] as? Map<String, Any?> ?: bad(SignerProblem.BAD_MEMBERS)
        exactly(k, "network", "challenge")
        if (k["network"] != "mainnet") bad(SignerProblem.BAD_VALUE)
        challengeProblem(text(k, "challenge"))?.let { bad(it) }
        null
    } catch (e: SignerWireException) {
        e.problem
    }

    private val ISSUED = Regex("Issued: \\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\dZ")
    private val EXPIRES = Regex("Expires: \\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\dZ")

    /** The key check challenge in exactly the written shape: seven lines, Purpose, mainnet, a 16 byte nonce, a window of at most 15 minutes. */
    private fun challengeProblem(c: String): SignerProblem? {
        val lines = c.split("\n")
        val shaped = lines.size == 7 && lines[0] == "BSV address ownership challenge v1" && lines[1] == "Purpose: $KEYCHECK_PURPOSE" &&
            lines[2].startsWith("Verifier: ") && lines[2].length > "Verifier: ".length && lines[3] == "Network: mainnet" &&
            lines[4].matches(Regex("Nonce: [0-9a-f]{32}")) && lines[5].matches(ISSUED) && lines[6].matches(EXPIRES)
        if (!shaped) return SignerProblem.KEYCHECK_CHALLENGE
        return try {
            val issued = java.time.Instant.parse(lines[5].removePrefix("Issued: ")).epochSecond
            val expires = java.time.Instant.parse(lines[6].removePrefix("Expires: ")).epochSecond
            if (expires <= issued || expires - issued > KEYCHECK_WINDOW_SECONDS) SignerProblem.KEYCHECK_CHALLENGE else null
        } catch (e: java.time.format.DateTimeParseException) {
            SignerProblem.KEYCHECK_CHALLENGE
        }
    }

    /** The longest a key check challenge may be valid: the phone writes 15 minutes. */
    const val KEYCHECK_WINDOW_SECONDS = 15L * 60

    // ---- 4. request ----------------------------------------------------------------------------------------------

    fun requestText(
        profileId: String, instance: String, accountPub: ByteArray, accountLabel: String, accountRef: String,
        tx: Tx, coins: List<RequestCoin>, parents: Map<String, ByteArray>, change: List<ChangeClaim>,
    ): String = canonical(
        mapOf(
            "v" to VERSION, "type" to T_REQUEST, "profile_id" to profileId, "instance" to instance, "device" to Hex.encode(accountPub),
            "account_label" to accountLabel, "account_ref" to accountRef, "tx" to tx.toHex(),
            "inputs" to coins.map { mapOf("index" to it.index.toLong(), "value" to it.valueSats, "script_code" to Hex.encode(it.scriptCode),
                "derivation" to listOf(it.chain, it.keyIndex)) },
            "parents" to parents.mapValues { Hex.encode(it.value) },
            "change_outputs" to change.map { mapOf("index" to it.outputIndex.toLong(), "derivation" to listOf(1L, it.keyIndex),
                "script_code" to Hex.encode(it.script)) },
        ),
    )

    // ---- 5. response ---------------------------------------------------------------------------------------------

    /**
     * Checks the answer to a request the phone built and froze, and returns the transaction signed with it. One signature
     * for each input and no more; each under the key the PHONE derives from [xpub] for that coin (a key the answer names
     * that differs is refused), each valid over the sighash of [unsigned], the transaction the phone froze. Throws
     * [SignerWireException]; nothing is returned for an answer with any fault.
     */
    fun readResponse(bytes: ByteArray, profileId: String, accountPub: ByteArray, xpub: String, unsigned: Tx, coins: List<RequestCoin>): Tx {
        val m = objectOf(bytes)
        header(m, T_RESPONSE)
        exactly(m, "v", "type", "profile_id", "signer_pubkey", "signatures")
        if (text(m, "profile_id") != profileId) bad(SignerProblem.WRONG_PROFILE)
        if (!pubkey(m, "signer_pubkey").contentEquals(accountPub)) bad(SignerProblem.WRONG_SIGNER)
        val list = m["signatures"] as? List<*> ?: bad(SignerProblem.BAD_VALUE)
        if (list.size != coins.size) bad(SignerProblem.SIGNATURE_COUNT)
        val byIndex = HashMap<Int, Map<String, Any?>>()
        for (e in list) {
            @Suppress("UNCHECKED_CAST")
            val s = e as? Map<String, Any?> ?: bad(SignerProblem.BAD_VALUE)
            exactly(s, "index", "signature", "pubkey")
            val idx = s["index"] as? Long ?: bad(SignerProblem.BAD_VALUE)
            if (idx < 0 || idx >= coins.size || byIndex.put(idx.toInt(), s) != null) bad(SignerProblem.SIGNATURE_INPUT)
        }
        require(unsigned.inputs.size == coins.size) { "one coin for each input" }
        var signed = unsigned
        for (coin in coins) {
            val s = byIndex[coin.index] ?: bad(SignerProblem.SIGNATURE_INPUT)
            val mine = WatchOnly.publicKeyAt(xpub, coin.chain, coin.keyIndex)
            if (!pubkey(s, "pubkey").contentEquals(mine)) bad(SignerProblem.SIGNATURE_KEY)
            val withFlag = lowerHex(text(s, "signature")) ?: bad(SignerProblem.BAD_VALUE)
            if (withFlag.isEmpty() || (withFlag.last().toInt() and 0xff) != SIGHASH_BYTE) bad(SignerProblem.SIGNATURE_INVALID)
            val hash = Bip143.sighash(unsigned, coin.index, coin.valueSats, TxBuilder.p2pkhScript(mine))
            if (!Secp256k1.verifyDerStrict(mine, hash, withFlag.copyOfRange(0, withFlag.size - 1))) bad(SignerProblem.SIGNATURE_INVALID)
            signed = signed.withInputScript(coin.index, TxBuilder.p2pkhUnlockingScript(withFlag, mine))
        }
        return signed
    }

    // ---- reading helpers -----------------------------------------------------------------------------------------

    private fun bad(p: SignerProblem): Nothing = throw SignerWireException(p)

    @Suppress("UNCHECKED_CAST")
    private fun objectOf(bytes: ByteArray): Map<String, Any?> {
        if (bytes.size > MAX_BYTES) bad(SignerProblem.TOO_BIG)
        return try { Json.parse(bytes) as? Map<String, Any?> ?: bad(SignerProblem.NOT_JSON) } catch (e: Json.JsonException) { bad(SignerProblem.NOT_JSON) }
    }

    /** `v` the JSON integer 1 and a type the reader knows, before anything else is looked at. */
    private fun header(m: Map<String, Any?>, type: String) {
        if (m["v"] != VERSION) bad(if ("v" in m) SignerProblem.WRONG_VERSION else SignerProblem.BAD_MEMBERS)
        val t = m["type"] as? String ?: bad(SignerProblem.BAD_MEMBERS)
        if (t !in KNOWN_TYPES || t != type) bad(SignerProblem.WRONG_TYPE)
    }

    private val KNOWN_TYPES = setOf(T_INVITE, T_EXPORT, T_EXPORT_KEYCHECK, T_REQUEST, T_RESPONSE)

    private fun exactly(m: Map<String, Any?>, vararg names: String) {
        if (m.keys != names.toSet()) bad(SignerProblem.BAD_MEMBERS)
    }

    private fun text(m: Map<String, Any?>, k: String): String = m[k] as? String ?: bad(SignerProblem.BAD_VALUE)

    private fun lowerHex(s: String): ByteArray? =
        if (s.length % 2 != 0 || !s.all { it in '0'..'9' || it in 'a'..'f' }) null else Hex.decode(s)

    private fun pubkey(m: Map<String, Any?>, k: String): ByteArray {
        val b = lowerHex(text(m, k)) ?: bad(SignerProblem.BAD_VALUE)
        if (b.size != 33 || (b[0].toInt() != 2 && b[0].toInt() != 3)) bad(SignerProblem.BAD_VALUE)
        try { Secp256k1.decodePoint(b) } catch (e: Exception) { bad(SignerProblem.BAD_VALUE) }
        return b
    }
}

/** The signed-message hash and the strict check of a compact signature over it (65 bytes: header 31 to 34, r, s). */
object BitcoinMessage {
    private const val MAGIC = "Bitcoin Signed Message:\n"

    fun hash(text: String): ByteArray {
        val body = text.toByteArray(Charsets.UTF_8)
        val magic = MAGIC.toByteArray(Charsets.US_ASCII)
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(md.digest(byteArrayOf(magic.size.toByte()) + magic + LE.varint(body.size.toLong()) + body))
    }

    /** True only for a compressed-key signature with r and s in range, s in the lower half, that recovers to [pubkey]. */
    fun verifyCompact(sig: ByteArray, text: String, pubkey: ByteArray): Boolean = try {
        if (sig.size != 65) false else check(sig, hash(text), pubkey)
    } catch (e: Exception) {
        false
    }

    private fun check(sig: ByteArray, hash: ByteArray, pubkey: ByteArray): Boolean {
        val header = sig[0].toInt() and 0xff
        if (header !in 31..32) return false
        val r = BigInteger(1, sig.copyOfRange(1, 33))
        val s = BigInteger(1, sig.copyOfRange(33, 65))
        val n = Secp256k1.N
        if (r.signum() <= 0 || r >= n || s.signum() <= 0 || s > n.shiftRight(1)) return false
        val rPoint = Secp256k1.decodePoint(byteArrayOf(if (header == 31) 2 else 3) + sig.copyOfRange(1, 33))
        val e = BigInteger(1, hash)
        val q = rPoint.multiply(s).subtract(Secp256k1.G.multiply(e)).multiply(r.modInverse(n)).normalize()
        if (q.isInfinity || !Secp256k1.compress(q).contentEquals(pubkey)) return false
        return Secp256k1.verifyDer(pubkey, hash, Secp256k1.der(r, s))
    }
}
