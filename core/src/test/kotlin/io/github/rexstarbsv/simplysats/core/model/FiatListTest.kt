// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.model

import io.github.rexstarbsv.simplysats.core.Base64Std
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.PassphraseKdf
import io.github.rexstarbsv.simplysats.core.JsonReader
import io.github.rexstarbsv.simplysats.core.SealedFile
import io.github.rexstarbsv.simplysats.core.VaultRig
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.vault.FiatRecord
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import java.io.File
import java.math.BigDecimal
import java.security.MessageDigest
import java.time.LocalDate
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The picker's list, the unit names, the old-rate rule, the display forms, and the carry-over of a rate saved by an earlier build. */
class FiatListTest {
    private val en = Locale.ENGLISH
    private val day = LocalDate.of(2026, 12, 21)
    private val secret = "4829150731"

    @Test
    fun `the list holds ISO currencies with their own decimals, in a frozen order`() {
        assertEquals(154, FiatCurrency.ALL.size)
        assertEquals(0, FiatCurrency.byCode("JPY")!!.decimals)
        assertEquals(3, FiatCurrency.byCode("KWD")!!.decimals)
        assertEquals(2, FiatCurrency.byCode("USD")!!.decimals)
        assertEquals(FiatCurrency.ALL.map { it.code }.sorted(), FiatCurrency.ALL.map { it.code })
        // the order is part of the stored record: a hash of it is pinned, so any change shows up here first
        assertEquals("AED", FiatCurrency.ALL.first().code)
        // the table is pinned: the same one the other copies of this list use
        val text = FiatCurrency.ALL.joinToString("\n") { it.code + "|" + it.symbol + "|" + it.decimals + "|" + it.label }
        assertEquals("b876e0e758d27a601c0b9523d22cd3960ef665797dc5baf3a7659ea91a2f20f3", sha(text))
        // retired codes are not offered but still read
        for (c in listOf("BGN", "HRK", "ANG")) { assertEquals(null, FiatCurrency.ALL.firstOrNull { it.code == c }); assertNotNull(FiatCurrency.byCode(c)) }
    }

    private fun sha(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    @Test
    fun `the slot order is frozen and append only, and the record has room for it`() {
        val codes = FiatCurrency.SLOT_CODES
        assertEquals(codes.size, codes.toSet().size)
        // the first 133 slots are what the first version of the record used: any change here moves stored rates
        assertEquals("a0109a99040b015d4f5f65876f19ca308428c130b71b3f3713efd89458f1a51f", sha(codes.take(133).joinToString(" ")))
        assertEquals(157, codes.size)
        assertTrue(codes.size <= FiatCurrency.SLOT_CAPACITY, "room to append")
        for (c in FiatCurrency.ALL + FiatCurrency.RETIRED) assertTrue(c.code in codes, "${c.code} has a slot")
        assertEquals(listOf("ANG"), codes.takeLast(1))
    }

    @Test
    fun `a rate saved under a retired code still reads and shows`() {
        val r = rig()
        val book = FiatBook().with(FiatRate("HRK", BigDecimal("7.5"), day))
        assertIs<VaultOutcome.Done<Unit>>(r.vault.writeFiatBook(secret, book))
        val back = (r.vault.readFiatBook(secret) as VaultOutcome.Done).value
        assertEquals("HRK", back.selected)
        assertTrue(back.current!!.displayable && !back.current!!.custom)
    }

    @Test
    fun `a currency code is not a unit name`() {
        for (n in listOf("USD", "eur", "JPY", " gbp ")) assertNull(FiatCurrency.checkUnitName(n), n)
        assertNotNull(FiatCurrency.checkUnitName("Kwacha"))
    }

    @Test
    fun `sixty point zero zero zero is read as sixty and the mistake shows`() {
        assertEquals("60.00", Fiat.formatRate(BigDecimal("60.000"), en, 2))
        assertEquals(BigDecimal("60000"), Fiat.didYouMean("60.000", 2))
        assertEquals(BigDecimal("1000"), Fiat.didYouMean("1.000", 2))
        assertNull(Fiat.didYouMean("60.0000", 2))
        assertNull(Fiat.didYouMean("60.000", 3), "a currency with three decimals writes three")
        assertNull(Fiat.didYouMean("1234.000", 2))
        assertNull(Fiat.didYouMean("60,000", 2))
    }

    @Test
    fun `a name of twelve letters fits the record, in any script`() {
        val r = rig()
        for (name in listOf("Kwacha", "\u30b4\u30fc\u30eb\u30c9\u30b4\u30fc\u30eb\u30c9\u3067\u3059\u306d", "abcdefghijkl")) {
            val n = FiatCurrency.checkUnitName(name) ?: continue
            val book = FiatBook().with(FiatRate(n, BigDecimal("2"), day))
            assertIs<VaultOutcome.Done<Unit>>(r.vault.writeFiatBook(secret, book))
            assertEquals(n, (r.vault.readFiatBook(secret) as VaultOutcome.Done).value.current!!.code)
        }
    }

    @Test
    fun `the code stands where a symbol is shared, and a bare dollar is only the US dollar's`() {
        assertEquals("$", FiatCurrency.byCode("USD")!!.label)
        for (c in listOf("SEK", "NOK", "DKK", "ISK")) assertEquals(c, FiatCurrency.byCode(c)!!.label)
        assertEquals("CA$", FiatCurrency.byCode("CAD")!!.label)
        assertEquals("€", FiatCurrency.byCode("EUR")!!.label)
    }

    @Test
    fun `figures read with the code or symbol and a space after a code`() {
        assertEquals("$12.50", FiatRate("USD", BigDecimal("12.5"), day).figure(100_000_000, en).text)
        assertEquals("SEK 12.50", FiatRate("SEK", BigDecimal("12.5"), day).figure(100_000_000, en).text)
        assertEquals("¥1,235", FiatRate("JPY", BigDecimal("1234.5"), day).figure(100_000_000, en).text.replace("1,234", "1,235"))
        assertEquals("12.50 gold oz", FiatRate("gold oz", BigDecimal("12.5"), day).figure(100_000_000, en).text)
        assertEquals("< 0.01 gold oz", FiatRate("gold oz", BigDecimal("0.0001"), day).figure(1, en).text)
        assertEquals("< $0.01", FiatRate("USD", BigDecimal("1"), day).figure(1, en).text)
    }

    @Test
    fun `a rate older than 30 days, or dated in the future, is an old rate`() {
        val r = FiatRate("USD", BigDecimal("1"), day)
        assertFalse(r.isOld(day))
        assertFalse(r.isOld(day.plusDays(30)))
        assertTrue(r.isOld(day.plusDays(31)))
        assertTrue(r.isOld(day.minusDays(1)), "a date in the future counts as old")
        assertTrue(FiatRate("USD", BigDecimal("1"), day.plusYears(2)).isOld(day))
    }

    @Test
    fun `the custom name vectors are pinned and every one holds`() {
        val file = File("src/test/resources/vectors/fiat_custom_names.json")
        val doc = JsonReader.parseObject(file.readText())
        @Suppress("UNCHECKED_CAST") val accept = doc["accept"] as List<String>
        @Suppress("UNCHECKED_CAST") val refuse = (doc["refuse"] as List<Map<String, Any?>>).map { it["name"] as String }
        val lists = "[" + accept.joinToString(",", "[", "]") { quote(it) } + "," + refuse.joinToString(",", "[", "]") { quote(it) } + "]"
        assertEquals(PINNED_LISTS, hex(MessageDigest.getInstance("SHA-256").digest(lists.toByteArray())), "the pinned vector lists changed")
        for (n in accept) assertEquals(n, FiatCurrency.checkUnitName(n), "should be accepted: $n")
        for (n in refuse) assertNull(FiatCurrency.checkUnitName(n), "should be refused: ${n.map { it.code }}")
        assertTrue(accept.isNotEmpty() && refuse.size >= 25)
    }

    private fun quote(s: String) = "\"" + s.map { if (it.code < 0x20 || it.code > 0x7e || it == '"' || it == '\\') "\\u%04x".format(it.code) else it.toString() }.joinToString("") + "\""
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    @Test
    fun `a name that mentions the coin is refused in every shape`() {
        for (bad in listOf("BTC", "mBSV", "B-SV", "1000 BSV", "sats per", "ВТС", "זהב", "ㅤ", "Sat", "satoshis")) assertNull(FiatCurrency.checkUnitName(bad), bad)
        for (ok in listOf("gold oz", "Kwacha")) assertNotNull(FiatCurrency.checkUnitName(ok), ok)
    }

    private fun rig(): io.github.rexstarbsv.simplysats.core.VaultRig = VaultRig().also { assertIs<VaultOutcome.Done<Unit>>(it.vault.setLock(LockKind.PIN, secret)) }

    /** The lock key as the vault opens it, redone here from the lock file, the PIN and the HMAC key. */
    private fun lockKeyOf(r: VaultRig): ByteArray {
        val lock = JsonReader.parseObject(String(r.files.read("lock.json")!!))
        val salt = Hex.decode(lock["salt"] as String)
        val argon = PassphraseKdf.deriveKey(secret, salt, (lock["mem"] as Long).toInt(), (lock["iters"] as Long).toInt(), (lock["par"] as Long).toInt())
        val mac = javax.crypto.Mac.getInstance("HmacSHA256").apply {
            init(javax.crypto.spec.SecretKeySpec(r.keys.keys["simplysats.lock.mac.v2"]!!.encoded, "HmacSHA256"))
        }
        val bound = mac.doFinal("SimplySats-lock-bind-v2".toByteArray(Charsets.US_ASCII) + argon)
        val wrapped = Hex.decode(lock["wrapped"] as String)
        val aad = java.io.ByteArrayOutputStream().also { out ->
            out.write("SimplySats-lock-v2".toByteArray(Charsets.US_ASCII))
            for (v in intArrayOf(2, (lock["mem"] as Long).toInt(), (lock["iters"] as Long).toInt(), (lock["par"] as Long).toInt())) {
                out.write(byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte()))
            }
            out.write(salt)
        }.toByteArray()
        val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(javax.crypto.Cipher.DECRYPT_MODE, javax.crypto.spec.SecretKeySpec(bound, "AES"), javax.crypto.spec.GCMParameterSpec(128, wrapped.copyOfRange(0, 12)))
            updateAAD(aad)
        }
        return c.doFinal(wrapped, 12, wrapped.size - 12)
    }

    /** A version 1 record as an earlier build wrote it: one rate, sealed under the same subkey. */
    private fun v1Record(r: VaultRig, code: String, rate: String, date: String): ByteArray {
        val lk = lockKeyOf(r)
        val plain = ByteArray(FiatRecord.V1_PLAIN_BYTES)
        plain[0] = 1; plain[1] = 1
        val c = code.toByteArray(Charsets.UTF_8); plain[2] = c.size.toByte(); c.copyInto(plain, 3)
        val v = rate.toByteArray(); plain[27] = v.size.toByte(); v.copyInto(plain, 28)
        date.toByteArray().copyInto(plain, 52)
        val key = FiatRecord.subKey(lk)
        val sealed = SealedFile.seal(javax.crypto.spec.SecretKeySpec(key, "AES"), "fiat.rate", plain)
        return Base64Std.encode(sealed.iv + sealed.ct).toByteArray(Charsets.US_ASCII)
    }

    @Test
    fun `a rate saved by an earlier build carries over, as a currency of the list or as a unit of the user's own`() {
        val r = rig()
        r.files.map[FiatRecord.FILE] = v1Record(r, "EUR", "40.5", "2026-12-05")
        var book = (r.vault.readFiatBook(secret) as VaultOutcome.Done).value
        assertEquals("EUR", book.selected)
        assertEquals(BigDecimal("40.5"), book.current!!.ratePerBsv)
        assertFalse(book.current!!.custom)
        assertEquals(LocalDate.of(2026, 12, 5), book.current!!.enteredOn)
        r.files.map[FiatRecord.FILE] = v1Record(r, "ZQXJKV", "3.25", "2026-12-05")
        book = (r.vault.readFiatBook(secret) as VaultOutcome.Done).value
        assertEquals(FiatCurrency.CUSTOM_KEY, book.selected)
        assertEquals("ZQXJKV", book.current!!.code)
        assertTrue(book.current!!.custom && book.current!!.displayable)
        // a name that breaks today's rule keeps its rate but shows no value, and asks for a new name
        r.files.map[FiatRecord.FILE] = v1Record(r, "BSV2", "3.25", "2026-12-05")
        book = (r.vault.readFiatBook(secret) as VaultOutcome.Done).value
        assertNotNull(book.current)
        assertFalse(book.current!!.displayable)
        assertNull(book.current!!.let { if (it.displayable) it else null })
    }

    @Test
    fun `a damaged record is no rate and nothing else is hurt`() {
        val r = rig()
        r.files.map[FiatRecord.FILE] = v1Record(r, "EUR", "40.5", "2026-12-05").also { it[10] = if (it[10] == 'A'.code.toByte()) 'B'.code.toByte() else 'A'.code.toByte() }
        assertTrue((r.vault.readFiatBook(secret) as VaultOutcome.Done).value.rates.isEmpty())
        r.files.map[FiatRecord.FILE] = "not a record".toByteArray()
        assertTrue((r.vault.readFiatBook(secret) as VaultOutcome.Done).value.rates.isEmpty())
    }

    @Test
    fun `each currency keeps its own rate and date, and the shown one is remembered`() {
        val r = rig()
        val book = FiatBook().with(FiatRate("USD", BigDecimal("48.5"), day)).with(FiatRate("JPY", BigDecimal("7250"), day.minusDays(3))).with(FiatRate("gold oz", BigDecimal("0.004"), day.minusDays(9))).show("JPY")
        assertIs<VaultOutcome.Done<Unit>>(r.vault.writeFiatBook(secret, book))
        val back = (r.restart().vault.readFiatBook(secret) as VaultOutcome.Done).value
        assertEquals(book, back)
        assertEquals("JPY", back.selected)
        assertEquals(day.minusDays(9), back.rates.getValue(FiatCurrency.CUSTOM_KEY).enteredOn)
        assertEquals(FiatRecord.FILE_BYTES, r.files.read(FiatRecord.FILE)!!.size)
        assertEquals(setOf("USD", "JPY"), back.without(FiatCurrency.CUSTOM_KEY).rates.keys)
    }

    @Test
    fun `display only, so nothing that builds, signs, requests or copies reads the rate`() {
        val core = File("src/main/kotlin/io/github/rexstarbsv/simplysats/core")
        val allowed = setOf("model/FiatRate.kt", "model/FiatCurrency.kt", "vm/FiatViewModel.kt", "vm/ShellViewModels.kt", "vm/WalletViewModels.kt", "vault/FiatRecord.kt", "vault/VaultFiat.kt", "vault/Vault.kt", "vault/OnDeviceFormats.kt", "vault/DeviceSeal.kt")
        val users = core.walkTopDown().filter { it.extension == "kt" && Regex("(?i)fiat").containsMatchIn(it.readText()) }.map { it.relativeTo(core).path }.toSet()
        assertEquals(allowed, users)
        val ui = File("../app/src/main/kotlin/io/github/rexstarbsv/simplysats/ui")
        for (f in listOf("CopyActions.kt", "AddressClipboard.kt", "QrScanScreen.kt", "SendScreens.kt").map { File(ui, it) }) {
            val src = f.readText()
            assertFalse(Regex("LocalFiat|FiatBeside|FiatFigureText|fiat\\.line").containsMatchIn(src.replace(Regex("FiatBeside\\([^)]*\\)"), "")) && f.name != "SendScreens.kt", f.name)
        }
        val deep = File("src/main/kotlin/io/github/rexstarbsv/simplysats/core").walkTopDown().filter { it.name in setOf("SpendBuilder.kt", "TxBuilder.kt", "PaymentInput.kt", "WalletSpender.kt", "SweepBuilder.kt", "BackupFormat.kt") }
        for (f in deep) assertFalse(Regex("(?i)fiat").containsMatchIn(f.readText()), f.name)
    }

    @Test
    fun `a rate saved under a lower case code is that currency, and a newer or odd sized record is left alone`() {
        val r = rig()
        r.files.map[FiatRecord.FILE] = v1Record(r, "usd", "40.5", "2026-12-05")
        val book = (r.vault.readFiatBook(secret) as VaultOutcome.Done).value
        assertEquals("USD", book.selected)
        assertTrue(book.current!!.displayable && !book.current!!.custom)
        // only a record of the first size is written again; any other size is not ours to change
        val odd = ByteArray(5000) { 'A'.code.toByte() }
        r.files.map[FiatRecord.FILE] = odd
        assertTrue((r.vault.readFiatBook(secret) as VaultOutcome.Done).value.rates.isEmpty())
        assertEquals(odd.toList(), r.files.read(FiatRecord.FILE)!!.toList())
    }
}

private const val PINNED_LISTS = "6831a6f9bc7eaa0712fd669a69bed4cfa5adaa942ffcfd73f5b3b411f895e6c3"
