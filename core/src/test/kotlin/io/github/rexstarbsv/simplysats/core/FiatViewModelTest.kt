// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.model.CodeCheck
import io.github.rexstarbsv.simplysats.core.model.FiatAccess
import io.github.rexstarbsv.simplysats.core.model.FiatRate
import io.github.rexstarbsv.simplysats.core.model.FiatRateStore
import io.github.rexstarbsv.simplysats.core.model.MemoryFiatRateStore
import io.github.rexstarbsv.simplysats.core.model.RateCheck
import io.github.rexstarbsv.simplysats.core.model.RateRefusal
import io.github.rexstarbsv.simplysats.core.vm.FiatError
import io.github.rexstarbsv.simplysats.core.vm.FiatViewModel
import io.github.rexstarbsv.simplysats.core.vm.HistoryViewModel
import io.github.rexstarbsv.simplysats.core.vm.HomeViewModel
import io.github.rexstarbsv.simplysats.core.vm.SendViewModel
import io.github.rexstarbsv.simplysats.core.vm.SettingsViewModel
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FiatViewModelTest {
    private val en = Locale.forLanguageTag("en")
    private val de = Locale.forLanguageTag("de")
    private val day = LocalDate.of(2026, 12, 5)
    private val goodAddress = "1BoatSLRHtKNngkdXEeobR76b53LETtpyT"

    private fun env(store: FiatRateStore = MemoryFiatRateStore(secret = PASSWORD), unlocked: Boolean = true) =
        TestEnv(seeded = 1).let { it to SettingsViewModel(it.services, fiatStore = store) }.also { if (unlocked) assertTrue(it.second.fiat.unlockWith(PASSWORD)) }

    private fun typed(settings: SettingsViewModel, code: String, rate: String, secret: String = PASSWORD) {
        settings.fiat.open(en); settings.fiat.setCode(code); settings.fiat.setRate(rate); settings.fiat.setSecret(secret)
    }

    @Test
    fun `with no rate nothing shows at all`() {
        val (e, settings) = env()
        val home = HomeViewModel(e.services, settings)
        val history = HistoryViewModel(e.services, settings, ZoneOffset.UTC, pageSize = 10)
        assertNull(settings.fiat.state.rate)
        assertNull(home.fiatBalance(en))
        assertNull(home.fiatWallet(home.state.current!!.id, en))
        home.setRequestText("0.001")
        assertNull(home.fiatRequest(en))
        assertNull(history.fiatBalance(en))
        assertNull(history.fiatRow(history.state.rows[0], en))
        val send = SendViewModel(e.services, settings)
        send.setInput(goodAddress); send.setAmount("0.001"); send.send()
        assertNull(settings.fiat.line(send.state.quote!!.fee, en))
    }

    @Test
    fun `balance, wallet list, request, history and the send review show the figure at the typed rate`() {
        val (e, settings) = env()
        typed(settings, "USD", "50")
        assertTrue(settings.fiat.save(en))
        val rate = settings.fiat.state.rate!!
        val home = HomeViewModel(e.services, settings)
        val history = HistoryViewModel(e.services, settings, ZoneOffset.UTC, pageSize = 10)
        val proven = home.state.balance!!.proven
        assertEquals(rate.figure(proven, en), home.fiatBalance(en)!!.figure)
        assertEquals("USD", home.fiatBalance(en)!!.code)
        assertEquals(rate.enteredOn, home.fiatBalance(en)!!.enteredOn)
        assertEquals(rate.figure(proven, en), home.fiatWallet(home.state.current!!.id, en)!!.figure)
        home.setRequestText("0.001")
        assertEquals("0.05", home.fiatRequest(en)!!.figure.number)
        assertNull(HomeViewModel(e.services, settings).fiatRequest(en))
        assertEquals(rate.figure(history.balance!!, en), history.fiatBalance(en)!!.figure)
        val row = history.state.rows[0]
        assertEquals(rate.figure(row.delta, en), history.fiatRow(row, en)!!.figure)
        val send = SendViewModel(e.services, settings)
        send.setInput(goodAddress); send.setAmount("0.001"); send.send()
        val q = send.state.quote!!
        assertEquals("0.05", settings.fiat.line(q.outputs[0].sats, en)!!.figure.number)
        assertEquals(rate.figure(q.fee, en), settings.fiat.line(q.fee, en)!!.figure)
        assertEquals(rate.figure(q.total, en), settings.fiat.line(q.total, en)!!.figure)
    }

    @Test
    fun `removing the rate hides every figure and clears the store`() {
        val store = MemoryFiatRateStore(secret = PASSWORD)
        val (e, settings) = env(store)
        typed(settings, "EUR", "40")
        assertTrue(settings.fiat.save(en))
        assertNotNull(store.value)
        val home = HomeViewModel(e.services, settings)
        assertNotNull(home.fiatBalance(en))
        settings.fiat.open(en); settings.fiat.setSecret(PASSWORD)
        assertTrue(settings.fiat.remove())
        assertNull(settings.fiat.state.rate)
        assertNull(store.value)
        assertNull(home.fiatBalance(en))
        assertNull(settings.fiat.line(1_000, en))
    }

    @Test
    fun `editing keeps one rate, dated the day it was entered`() {
        var today = day
        val store = MemoryFiatRateStore(secret = PASSWORD)
        val fiat = FiatViewModel(store) { today }
        fiat.open(en); fiat.setCode("USD"); fiat.setRate("50"); fiat.setSecret(PASSWORD); assertTrue(fiat.save(en))
        assertEquals(day, store.value!!.enteredOn)
        today = LocalDate.of(2026, 12, 9)
        fiat.open(en)
        assertEquals("USD", fiat.state.codeText)
        assertEquals("50", fiat.state.rateText)
        fiat.setRate("52,5"); fiat.setSecret(PASSWORD)
        assertFalse(fiat.save(en))
        assertEquals(BigDecimal("50"), store.value!!.ratePerBsv)
        assertTrue(fiat.save(de))
        assertEquals(BigDecimal("52.5"), store.value!!.ratePerBsv)
        assertEquals(LocalDate.of(2026, 12, 9), store.value!!.enteredOn)
        assertFalse(fiat.state.editing)
    }

    @Test
    fun `live validation names the problem and refuses to save`() {
        val fiat = FiatViewModel(MemoryFiatRateStore()) { day }
        fiat.open(en)
        assertEquals(CodeCheck.Empty, fiat.draft(en).code)
        assertEquals(RateCheck.Refused(RateRefusal.EMPTY), fiat.draft(en).rate)
        fiat.setCode("US D"); fiat.setRate("0")
        assertEquals(CodeCheck.Invalid, fiat.draft(en).code)
        assertEquals(RateCheck.Refused(RateRefusal.ZERO), fiat.draft(en).rate)
        assertFalse(fiat.draft(en).canSave)
        assertFalse(fiat.save(en))
        fiat.setCode("USD"); fiat.setRate("1e3")
        assertEquals(RateCheck.Refused(RateRefusal.NOT_A_NUMBER), fiat.draft(en).rate)
        fiat.setRate("12.5")
        assertTrue(fiat.draft(en).canSave)
        assertNull(fiat.state.rate)
    }

    @Test
    fun `a locked app shows no figure, and locking again hides them at once`() {
        val kept = FiatRate("CHF", BigDecimal("44.5"), day)
        val store = MemoryFiatRateStore(kept, PASSWORD)
        val (e, settings) = env(store, unlocked = false)
        val home = HomeViewModel(e.services, settings)
        assertNull(settings.fiat.state.rate)
        assertFalse(settings.fiat.state.known)
        assertNull(home.fiatBalance(en))
        assertNull(settings.fiat.line(1_000_000, en))
        assertFalse(settings.fiat.unlockWith("wrong secret"))
        assertNull(home.fiatBalance(en))
        assertTrue(settings.fiat.unlockWith(PASSWORD))
        assertNotNull(home.fiatBalance(en))
        settings.fiat.lock()
        assertNull(home.fiatBalance(en))
        assertNull(settings.fiat.state.rate)
        assertEquals(kept, store.value, "locking forgets it in memory and does not touch the record")
    }

    @Test
    fun `an open that was under way when the app locked is dropped`() {
        val kept = FiatRate("CHF", BigDecimal("44.5"), day)
        lateinit var fiat: FiatViewModel
        val store = object : FiatRateStore {
            override fun read(secret: String): FiatAccess<FiatRate?> { fiat.lock(); return FiatAccess.Done(kept) }
            override fun write(secret: String, rate: FiatRate?): FiatAccess<Unit> = FiatAccess.Done(Unit)
        }
        fiat = FiatViewModel(store) { day }
        assertFalse(fiat.unlockWith("x"))
        assertNull(fiat.state.rate)
        assertFalse(fiat.state.known)
    }

    @Test
    fun `a wrong secret or a throttle changes nothing and a store that throws is no rate`() {
        val store = MemoryFiatRateStore(secret = PASSWORD)
        val fiat = FiatViewModel(store) { day }
        fiat.unlockWith(PASSWORD)
        fiat.open(en); fiat.setCode("USD"); fiat.setRate("50"); fiat.setSecret("nope")
        assertFalse(fiat.save(en))
        assertEquals(FiatError.WRONG_SECRET, fiat.state.error)
        assertNull(store.value)
        assertNull(fiat.state.rate)
        val throttled = object : FiatRateStore {
            override fun read(secret: String): FiatAccess<FiatRate?> = FiatAccess.Throttled(7)
            override fun write(secret: String, rate: FiatRate?): FiatAccess<Unit> = FiatAccess.Throttled(7)
        }
        val t = FiatViewModel(throttled) { day }
        t.open(en); t.setCode("USD"); t.setRate("5"); t.setSecret("x")
        assertFalse(t.save(en))
        assertEquals(FiatError.THROTTLED, t.state.error)
        assertEquals(7, t.state.waitSeconds)
        val broken = object : FiatRateStore {
            override fun read(secret: String): FiatAccess<FiatRate?> = throw IllegalStateException("damaged")
            override fun write(secret: String, rate: FiatRate?): FiatAccess<Unit> = throw IllegalStateException("damaged")
        }
        val b = FiatViewModel(broken) { day }
        assertFalse(b.unlockWith("x"))
        assertNull(b.state.rate)
        b.open(en); b.setCode("USD"); b.setRate("5")
        assertFalse(b.save(en))
        assertEquals(FiatError.UNAVAILABLE, b.state.error)
    }

    @Test
    fun `after a fingerprint unlock the rate is hidden until the secret is typed`() {
        val kept = FiatRate("CHF", BigDecimal("44.5"), day)
        val fiat = FiatViewModel(MemoryFiatRateStore(kept, PASSWORD)) { day }
        fiat.open(en)
        assertEquals("", fiat.state.codeText)
        fiat.setSecret(PASSWORD); fiat.show(en)
        assertEquals(kept, fiat.state.rate)
        assertEquals("CHF", fiat.state.codeText)
        assertEquals("", fiat.state.secretText)
    }

    @Test
    fun `the wallet list shows a balance in fiat only with a rate and only while the balance is not hidden`() {
        val (e, settings) = env()
        val home = HomeViewModel(e.services, settings)
        val id = home.state.current!!.id
        assertNull(home.fiatWallet(id, en), "no rate")
        typed(settings, "USD", "50")
        assertTrue(settings.fiat.save(en))
        assertNotNull(home.fiatWallet(id, en))
        assertEquals(home.state.balance!!.proven, home.walletProven(id))
        home.toggleHidden()
        assertTrue(home.state.hidden)
        assertNull(home.fiatWallet(id, en), "a hidden balance stays hidden in the wallet list")
        home.toggleHidden()
        assertNotNull(home.fiatWallet(id, en))
    }

    private class RaceStore(private val onCall: () -> Unit, private val kept: FiatRate?) : FiatRateStore {
        override fun read(secret: String): FiatAccess<FiatRate?> { onCall(); return FiatAccess.Done(kept) }
        override fun write(secret: String, rate: FiatRate?): FiatAccess<Unit> { onCall(); return FiatAccess.Done(Unit) }
    }

    private fun racing(kept: FiatRate? = null): Pair<FiatViewModel, () -> Unit> {
        lateinit var fiat: FiatViewModel
        val trigger = { fiat.lock() }
        fiat = FiatViewModel(RaceStore(trigger, kept)) { day }
        return fiat to trigger
    }

    @Test
    fun `a show, save or remove that ends after the app locked puts nothing back`() {
        val kept = FiatRate("CHF", BigDecimal("44.5"), day)
        val (a, _) = racing(kept)
        a.open(en); a.setSecret(PASSWORD); a.show(en)
        assertNull(a.state.rate); assertFalse(a.state.known)
        assertEquals("", a.state.codeText)
        val (b, _) = racing()
        b.open(en); b.setCode("USD"); b.setRate("50"); b.setSecret(PASSWORD)
        assertFalse(b.save(en))
        assertNull(b.state.rate); assertFalse(b.state.known); assertFalse(b.state.editing)
        val (c, _) = racing(kept)
        c.open(en); c.setSecret(PASSWORD)
        assertFalse(c.remove())
        assertNull(c.state.rate); assertFalse(c.state.known)
        val failing = object : FiatRateStore {
            lateinit var fiat: FiatViewModel
            override fun read(secret: String): FiatAccess<FiatRate?> { fiat.lock(); return FiatAccess.WrongSecret }
            override fun write(secret: String, rate: FiatRate?): FiatAccess<Unit> { fiat.lock(); return FiatAccess.WrongSecret }
        }
        val d = FiatViewModel(failing) { day }.also { failing.fiat = it }
        d.open(en); d.setCode("USD"); d.setRate("50"); d.setSecret("x")
        assertFalse(d.save(en))
        assertNull(d.state.error, "a failure that ends after a lock leaves no state behind")
    }

    @Test
    fun `an open that ends after a fingerprint unlock still cannot show the rate`() {
        val kept = FiatRate("CHF", BigDecimal("44.5"), day)
        val (fiat, _) = racing(kept)
        fiat.open(en); fiat.setSecret(PASSWORD); fiat.show(en)
        // the app is unlocked again by fingerprint, which gives no key: nothing is known
        assertNull(fiat.line(1_000_000, en))
        assertFalse(fiat.state.known)
    }

    @Test
    fun `a store that throws an IO error becomes an error state, loses nothing and never crashes`() {
        val kept = FiatRate("CHF", BigDecimal("44.5"), day)
        var failing = false
        val store = object : FiatRateStore {
            var value: FiatRate? = kept
            override fun read(secret: String): FiatAccess<FiatRate?> { if (failing) throw java.io.IOException("disk full"); return FiatAccess.Done(value) }
            override fun write(secret: String, rate: FiatRate?): FiatAccess<Unit> { if (failing) throw java.io.IOException("No space left on device"); value = rate; return FiatAccess.Done(Unit) }
        }
        val fiat = FiatViewModel(store) { day }
        failing = true
        assertFalse(fiat.unlockWith(PASSWORD))
        assertFalse(fiat.state.known)
        failing = false
        assertTrue(fiat.unlockWith(PASSWORD))
        fiat.open(en); fiat.setCode("USD"); fiat.setRate("50"); fiat.setSecret(PASSWORD)
        failing = true
        assertFalse(fiat.save(en))
        assertEquals(FiatError.UNAVAILABLE, fiat.state.error)
        assertEquals(kept, fiat.state.rate, "the rate on screen is as it was")
        assertEquals(kept, store.value, "and on disk")
        fiat.setSecret(PASSWORD)
        assertFalse(fiat.remove())
        assertEquals(FiatError.UNAVAILABLE, fiat.state.error)
        assertEquals(kept, fiat.state.rate)
        fiat.setSecret(PASSWORD); fiat.show(en)
        assertEquals(FiatError.UNAVAILABLE, fiat.state.error)
        failing = false
        fiat.setSecret(PASSWORD)
        assertTrue(fiat.remove())
        assertNull(store.value)
    }

    /** The files under [dir] that mention fiat in any case, as paths below it. */
    private fun fiatFiles(dir: File): Set<String> =
        dir.walkTopDown().filter { it.isFile && it.extension == "kt" && it.readText().contains("fiat", ignoreCase = true) }
            .map { it.relativeTo(dir).invariantSeparatorsPath }.toSet()

    /** The code lines of [file] that mention fiat in any case, trimmed; comments left out. */
    private fun fiatLines(file: File): List<String> =
        file.readLines().map { it.trim() }.filter {
            it.contains("fiat", ignoreCase = true) && !it.startsWith("*") && !it.startsWith("/*") && !it.startsWith("//")
        }

    @Test
    fun `the scan finds a fiat mention in any case, in any core file`() {
        val dir = java.nio.file.Files.createTempDirectory("fiatscan").toFile()
        try {
            File(dir, "CoinSelection.kt").writeText("internal fun leak(v: Any) = v.fiat.state.rate\n")
            File(dir, "Other.kt").writeText("class Other\n")
            File(dir, "Third.kt").writeText("val x = FIAT\n")
            assertEquals(setOf("CoinSelection.kt", "Third.kt"), fiatFiles(dir))
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun `the fiat classes are read by the formatter and the view models only`() {
        val core = File("src/main/kotlin/io/github/rexstarbsv/simplysats/core")
        val allowedCore = setOf(
            "model/FiatRate.kt", "vm/FiatViewModel.kt", "vm/ShellViewModels.kt", "vm/WalletViewModels.kt",
            "vault/FiatRecord.kt", "vault/VaultFiat.kt", "vault/Vault.kt", "vault/OnDeviceFormats.kt", "vault/DeviceSeal.kt",
        )
        assertEquals(allowedCore, fiatFiles(core), "only the formatter, the view models and the vault record mention fiat, in any case")
        val vm = File(core, "vm")
        assertEquals(
            listOf(
                "val fiat = FiatViewModel(fiatStore) { Instant.ofEpochMilli(s.clock()).atZone(ZoneId.systemDefault()).toLocalDate() }",
                "fiatStore: FiatRateStore = MemoryFiatRateStore(),",
                "fun fiatBalance(locale: Locale): FiatLine? = state.balance?.let { settings.fiat.line(it.proven, locale) }",
                "fun fiatRequest(locale: Locale): FiatLine? = state.requestSats?.let { settings.fiat.line(it, locale) }",
                "fun fiatWallet(id: String, locale: Locale): FiatLine? =",
                "if (state.hidden || settings.fiat.state.rate == null) null else walletProven(id)?.let { settings.fiat.line(it, locale) }",
                "return fiatWallet(id, locale)?.let { WalletFigure.Known(sats, it) }",
                "data class Known(val sats: Long, val line: FiatLine) : WalletFigure",
                "import io.github.rexstarbsv.simplysats.core.model.FiatLine",
                "import io.github.rexstarbsv.simplysats.core.model.FiatRateStore",
                "import io.github.rexstarbsv.simplysats.core.model.MemoryFiatRateStore",
                "/** Told the typed secret once it was accepted, so the sealed fiat rate can be opened. Never kept. */",
            ).filterNot { it.startsWith("/**") }.sorted(),
            fiatLines(File(vm, "ShellViewModels.kt")).sorted(),
        )
        assertEquals(
            listOf(
                "fun fiatBalance(locale: Locale): FiatLine? = balance?.let { settings.fiat.line(it, locale) }",
                "fun fiatRow(row: HistoryRow, locale: Locale): FiatLine? = settings.fiat.line(row.delta, locale)",
                "import io.github.rexstarbsv.simplysats.core.model.FiatLine",
            ).sorted(),
            fiatLines(File(vm, "WalletViewModels.kt")).sorted(),
        )
        assertEquals(
            listOf(
                "files.deleteTree(FiatRecord.FILE)",
                "fun readFiat(secret: String): VaultOutcome<FiatRate?> = withLockKey(secret) { lk ->",
                "fun writeFiat(secret: String, rate: FiatRate?): VaultOutcome<Unit> = withLockKey(secret) { lk ->",
                "if (file == null) runCatching { files.write(FiatRecord.FILE, FiatRecord.decoy(random)) }",
                "import io.github.rexstarbsv.simplysats.core.model.FiatRate",
                "runCatching { files.write(FiatRecord.FILE, FiatRecord.decoy(random)) }",
                "val file = files.read(FiatRecord.FILE)",
                "VaultOutcome.Done(FiatRecord.open(file, lk))",
                "files.write(FiatRecord.FILE, FiatRecord.seal(lk, rate, random))",
            ).sorted(),
            fiatLines(File(core, "vault/Vault.kt")).sorted(),
        )
        val app = File("../app/src/main/kotlin/io/github/rexstarbsv/simplysats")
        val allowedApp = setOf(
            "AppHolder.kt", "AppSession.kt", "ui/AddressScreens.kt", "ui/AppRoot.kt", "ui/FiatScreens.kt", "ui/HistoryScreen.kt",
            "ui/HomeScreen.kt", "ui/SendScreens.kt",
        )
        assertEquals(allowedApp, fiatFiles(app))
    }

    @Test
    fun `no fiat file holds network code`() {
        val files = listOf(
            "src/main/kotlin/io/github/rexstarbsv/simplysats/core/model/FiatRate.kt",
            "src/main/kotlin/io/github/rexstarbsv/simplysats/core/vm/FiatViewModel.kt",
            "src/main/kotlin/io/github/rexstarbsv/simplysats/core/vault/FiatRecord.kt",
            "src/main/kotlin/io/github/rexstarbsv/simplysats/core/vault/VaultFiat.kt",
            "../app/src/main/kotlin/io/github/rexstarbsv/simplysats/ui/FiatScreens.kt",
        )
        val net = Regex("java\\.net|javax\\.net|Transport|Http|Socket|okhttp|\\bURL\\b|\\bUri\\b|\\bTor\\b|Endpoint|android\\.net|WebView|ConnectivityManager", RegexOption.IGNORE_CASE)
        for (f in files) {
            val text = File(f).takeIf { it.exists() }?.readText() ?: continue
            assertFalse(net.containsMatchIn(text.lines().filterNot { it.trimStart().startsWith("*") || it.trimStart().startsWith("/*") || it.trimStart().startsWith("//") }.joinToString("\n")), f)
        }
        assertTrue(files.take(4).all { File(it).exists() })
    }
}
