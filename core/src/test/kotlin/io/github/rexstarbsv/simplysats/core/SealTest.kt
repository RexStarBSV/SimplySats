// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import inkan.Inkan
import io.github.rexstarbsv.simplysats.core.data.FakeBackend
import io.github.rexstarbsv.simplysats.core.data.InkanSealProvider
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.release.ReleaseSeal
import java.io.File
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.test.fail

class SealTest {
    private val seals = InkanSealProvider()

    private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b)

    private fun goldDir(): File {
        var d: File? = File(System.getProperty("user.dir")).absoluteFile
        while (d != null) {
            if (File(d, "gold/GOLD.md").isFile) return File(d, "gold")
            d = d.parentFile
        }
        fail("gold directory not found")
    }

    /** The anchor built by hand from the byte layout, not through the engine. */
    private fun rawAnchor(kind: String, data: String): String {
        val k = kind.toByteArray(Charsets.UTF_8)
        val bytes = "inkan/v1\u0000".toByteArray(Charsets.UTF_8) + byteArrayOf(k.size.toByte()) + k + data.toByteArray(Charsets.UTF_8)
        return Hex.encode(sha256(bytes))
    }

    private fun pixelsHash(s: io.github.rexstarbsv.simplysats.core.model.Seal): String =
        Hex.encode(sha256(InkanSealProvider.rgb(s).map { it.toByte() }.toByteArray()))

    @Test
    fun g6_seals_gold_vectors() {
        val wallets = JsonReader.parseObject(File(goldDir(), "g1-simplysats-wallets.json").readText())["wallets"] as List<*>
        val byId = wallets.associateBy { (it as Map<*, *>)["id"] }
        val rows = JsonReader.parseObject(File(goldDir(), "g6-seals.json").readText())["seals"] as List<*>
        assertEquals(10, rows.size)
        for (r in rows) {
            val row = r as Map<*, *>
            val w = byId.getValue(row["wallet"]) as Map<*, *>
            val account = Keygen.account(w["words"] as String, w["passphrase"] as String)
            val pubHex = Hex.encode(account.pubKey)
            assertEquals(row["account_pubkey_hex"], pubHex)
            val ws = seals.wallet(account.pubKey)
            assertEquals(row["wallet_anchor"], ws.anchor, row["wallet"] as String)
            assertEquals(rawAnchor("account", pubHex), ws.anchor)
            assertEquals(row["wallet_short_code"], ws.code)
            assertEquals(row["wallet_rgb_sha256"], pixelsHash(ws))
            val addr = Keygen.address(account, Keygen.RECEIVE, 0)
            assertEquals(row["receive_address_0"], addr)
            val a = seals.address(addr)
            assertEquals(row["address_anchor"], a.anchor)
            assertEquals(rawAnchor("address", addr), a.anchor)
            assertEquals(row["address_short_code"], a.code)
            assertEquals(row["address_rgb_sha256"], pixelsHash(a))
        }
    }

    @Test
    fun codes_have_the_inkan_shape_and_full_code_matches_engine() {
        val pub = Hex.decode("029de14ceb93ebc9504bef9b4cd37af16094acecfe51077d62062fe684aeb50293")
        val s = seals.wallet(pub)
        assertEquals(Inkan.code(Hex.encode(pub), "account"), s.fullCode)
        assertEquals(Inkan.shortCode(Hex.encode(pub), "account"), s.code)
        assertTrue(s.code.matches(Regex("ik1[0-9a-f]{16}")))
    }

    @Test
    fun the_wallet_seal_takes_the_compressed_public_key_only() {
        val acct = Keygen.account("abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about")
        assertFailsWith<IllegalArgumentException> { seals.wallet(ByteArray(32) { 1 }) }
        assertFailsWith<IllegalArgumentException> { seals.wallet(acct.pubKey + ByteArray(32)) }
        assertFailsWith<IllegalArgumentException> { seals.wallet(byteArrayOf(4) + ByteArray(32)) }
    }

    @Test
    fun a_seal_depends_on_the_public_key_and_nothing_secret() {
        val words = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
        val priv = Keygen.account(words)
        val watch = ExtendedFormat.parseXpub(priv.xpub())
        assertEquals(seals.wallet(priv.pubKey), seals.wallet(watch.pubKey))
        // The chain code is in the xpub but not in the seal: same key bytes, any chain code, same seal.
        assertEquals(seals.wallet(priv.pubKey).anchor, rawAnchor("account", Hex.encode(priv.pubKey)))
        assertNotEquals(seals.wallet(priv.pubKey), seals.wallet(Keygen.account(words, "x").pubKey))
        assertNotEquals(seals.wallet(priv.pubKey).anchor, seals.address(Keygen.address(priv, Keygen.RECEIVE, 0)).anchor)
    }

    @Test
    fun the_seal_text_holds_no_secret_bytes() {
        val priv = Keygen.account("abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about")
        val s = seals.wallet(priv.pubKey)
        val shown = listOf(s.code, s.fullCode, s.anchor, s.kind)
        val secrets = listOf(priv.privKey!!.toString(16).padStart(64, '0'), Hex.encode(priv.chainCode), priv.xprv(), priv.xpub())
        for (t in shown) for (sec in secrets) assertTrue(!t.contains(sec))
    }

    @Test
    fun seal_pixels_are_the_engine_pixels_with_no_theme_input() {
        val s = seals.address("18CquoRzbEYzK9LaNigoukKj4z3cY6Gy9g")
        val rgb = InkanSealProvider.rgb(s)
        val argb = InkanSealProvider.argb(s)
        assertEquals(InkanSealProvider.canvas * InkanSealProvider.canvas, argb.size)
        for (i in argb.indices) {
            assertEquals(0xFF, argb[i] ushr 24)
            assertEquals(rgb[i * 3], (argb[i] shr 16) and 0xFF)
            assertEquals(rgb[i * 3 + 1], (argb[i] shr 8) and 0xFF)
            assertEquals(rgb[i * 3 + 2], argb[i] and 0xFF)
        }
    }

    @Test
    fun sample_wallets_get_real_seals_from_their_public_keys() {
        val b = FakeBackend(seededWallets = 2)
        for (w in b.wallets()) {
            assertEquals("account", w.seal.kind)
            assertEquals(64, w.seal.anchor.length)
            assertTrue(w.seal.code.matches(Regex("ik1[0-9a-f]{16}")))
        }
        assertNotEquals(b.wallets()[0].seal, b.wallets()[1].seal)
        assertEquals(ColdLevel.ONE, b.wallets()[0].level)
    }

    @Test
    fun the_seal_of_an_app_file_is_the_same_each_time_and_changes_with_any_byte() {
        val bytes = "the installed app file".toByteArray()
        val a = ReleaseSeal.of("base.apk", bytes.inputStream())
        val b = ReleaseSeal.of("other-name.apk", bytes.inputStream())
        assertEquals(a.seal, b.seal)
        assertEquals(a.sha256, b.sha256)
        for (i in bytes.indices) {
            val changed = bytes.copyOf().also { it[i] = (it[i] + 1).toByte() }
            assertNotEquals(a.seal.fullCode, ReleaseSeal.of("base.apk", changed.inputStream()).seal.fullCode, "byte $i")
        }
        assertNotEquals(a.seal.fullCode, ReleaseSeal.of("base.apk", (bytes + 0).inputStream()).seal.fullCode)
    }

    @Test
    fun release_seal_is_the_code_kind_of_the_file_hash_and_the_sidecar_is_checked() {
        val dir = createTempDir("seal")
        try {
            val apk = File(dir, "app-test-release-unsigned.apk")
            apk.writeBytes("not really an apk".toByteArray())
            val r = ReleaseSeal.write(apk)
            val h = Hex.encode(sha256(apk.readBytes()))
            assertEquals(h, r.sha256)
            assertEquals(Inkan.code(h, "code"), r.seal.fullCode)
            assertEquals(rawAnchor("code", h), r.seal.anchor)
            assertTrue(File(apk.path + ".inkan.json").readText().contains(h))
            assertTrue(File(apk.path + ".inkan.png").readBytes().size > 100)
            assertEquals(emptyList(), ReleaseSeal.check(apk))
            apk.appendBytes(byteArrayOf(0))
            assertEquals(2, ReleaseSeal.check(apk).size)
            File(apk.path + ".inkan.json").delete()
            assertEquals(1, ReleaseSeal.check(apk).size)
        } finally {
            dir.deleteRecursively()
        }
    }
}
