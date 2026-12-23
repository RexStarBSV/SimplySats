// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import android.content.Context
import android.content.Intent
import android.os.Bundle
import io.github.rexstarbsv.simplysats.app.AppLocale
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.luminance
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import io.github.rexstarbsv.simplysats.core.Endpoint
import io.github.rexstarbsv.simplysats.core.Keygen
import io.github.rexstarbsv.simplysats.core.bridge.BridgeBroadcast
import io.github.rexstarbsv.simplysats.core.bridge.BridgeProbe
import io.github.rexstarbsv.simplysats.core.bridge.BridgeWhy
import io.github.rexstarbsv.simplysats.core.net.MemoryNetworkStore
import io.github.rexstarbsv.simplysats.core.net.NetworkSettings
import io.github.rexstarbsv.simplysats.core.vm.BridgeViewModel
import io.github.rexstarbsv.simplysats.core.data.CoinRow
import io.github.rexstarbsv.simplysats.core.data.LedgerStatus
import io.github.rexstarbsv.simplysats.core.ledger.CoinState
import io.github.rexstarbsv.simplysats.core.ledger.Notice
import io.github.rexstarbsv.simplysats.core.model.Balance
import io.github.rexstarbsv.simplysats.core.model.BackupFreshness
import io.github.rexstarbsv.simplysats.core.model.LastBackup
import io.github.rexstarbsv.simplysats.core.model.MemoryBackupFreshnessStore
import io.github.rexstarbsv.simplysats.core.model.GapStatus
import io.github.rexstarbsv.simplysats.core.model.ProofState
import io.github.rexstarbsv.simplysats.core.backup.Age
import io.github.rexstarbsv.simplysats.core.backup.AgeError
import io.github.rexstarbsv.simplysats.core.backup.AgeException
import io.github.rexstarbsv.simplysats.core.backup.ToolSaveResult
import io.github.rexstarbsv.simplysats.core.backup.BackupFormat
import io.github.rexstarbsv.simplysats.core.backup.BackupSheets
import io.github.rexstarbsv.simplysats.core.print.Paper
import io.github.rexstarbsv.simplysats.core.vm.PdfSaveViewModel
import io.github.rexstarbsv.simplysats.core.backup.BackupKind
import io.github.rexstarbsv.simplysats.core.backup.BackupPassword
import io.github.rexstarbsv.simplysats.core.backup.BackupPayee
import io.github.rexstarbsv.simplysats.core.backup.BackupPayload
import io.github.rexstarbsv.simplysats.core.backup.BackupWallet
import io.github.rexstarbsv.simplysats.core.backup.PaperShape
import io.github.rexstarbsv.simplysats.core.backup.CollectOutcome
import io.github.rexstarbsv.simplysats.core.data.FakeAppLock
import io.github.rexstarbsv.simplysats.core.data.FakeBackupFiles
import io.github.rexstarbsv.simplysats.core.data.FakeBackend
import io.github.rexstarbsv.simplysats.core.data.InkanSealProvider
import io.github.rexstarbsv.simplysats.core.data.NewWalletRequest
import io.github.rexstarbsv.simplysats.core.data.Prepared
import io.github.rexstarbsv.simplysats.core.data.SecondSourceOutcome
import io.github.rexstarbsv.simplysats.core.data.SecondSourceRow
import io.github.rexstarbsv.simplysats.core.data.SendResult
import io.github.rexstarbsv.simplysats.core.send.CoinVerdict
import io.github.rexstarbsv.simplysats.core.vm.ScanReject
import io.github.rexstarbsv.simplysats.core.vm.SecondCheckPhase
import io.github.rexstarbsv.simplysats.core.model.Quote
import io.github.rexstarbsv.simplysats.core.model.SkipReason
import io.github.rexstarbsv.simplysats.core.model.SkippedCoin
import io.github.rexstarbsv.simplysats.core.signer.AnimatedQr
import io.github.rexstarbsv.simplysats.core.signer.Level3
import io.github.rexstarbsv.simplysats.core.signer.SignerProblem
import io.github.rexstarbsv.simplysats.core.radio.FakeRadios
import io.github.rexstarbsv.simplysats.core.send.PaperSignResult
import io.github.rexstarbsv.simplysats.core.model.QuoteOutput
import io.github.rexstarbsv.simplysats.core.paymail.PayMailProblem
import io.github.rexstarbsv.simplysats.core.data.SampleWordList
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.model.Chain
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.model.RouteState
import io.github.rexstarbsv.simplysats.core.model.SealDetails
import io.github.rexstarbsv.simplysats.core.model.StartFailureCause
import io.github.rexstarbsv.simplysats.core.model.StartResult
import io.github.rexstarbsv.simplysats.core.model.ThemeMode
import io.github.rexstarbsv.simplysats.core.nav.Route
import io.github.rexstarbsv.simplysats.core.startup.StartupColors
import io.github.rexstarbsv.simplysats.core.startup.StartupTimeline
import io.github.rexstarbsv.simplysats.core.vm.AddressTab
import io.github.rexstarbsv.simplysats.core.vm.AddressesViewModel
import io.github.rexstarbsv.simplysats.core.vm.BackupExportViewModel
import io.github.rexstarbsv.simplysats.core.vm.BackupOpenViewModel
import io.github.rexstarbsv.simplysats.core.vm.BackupViewModel
import io.github.rexstarbsv.simplysats.core.vm.ChangeLevelViewModel
import io.github.rexstarbsv.simplysats.core.vm.EraseViewModel
import io.github.rexstarbsv.simplysats.core.vm.HistoryViewModel
import io.github.rexstarbsv.simplysats.core.vm.MoreViewModel
import io.github.rexstarbsv.simplysats.core.vm.PrintViewModel
import io.github.rexstarbsv.simplysats.core.vm.SendViewModel
import io.github.rexstarbsv.simplysats.core.vm.XpubViewModel
import io.github.rexstarbsv.simplysats.core.vm.CheckMode
import io.github.rexstarbsv.simplysats.core.vm.InkanCheckerViewModel
import io.github.rexstarbsv.simplysats.ui.AppRoot
import io.github.rexstarbsv.simplysats.ui.BootScreen
import io.github.rexstarbsv.simplysats.core.net.NetworkMode
import io.github.rexstarbsv.simplysats.ui.GoOnlineDialog
import io.github.rexstarbsv.simplysats.ui.NetworkScreen
import io.github.rexstarbsv.simplysats.ui.SealSheet
import io.github.rexstarbsv.simplysats.ui.TorStartingPanel
import io.github.rexstarbsv.simplysats.ui.StartupPanel
import io.github.rexstarbsv.simplysats.ui.observe
import io.github.rexstarbsv.simplysats.ui.rememberSheetTexts
import io.github.rexstarbsv.simplysats.ui.theme.SimplySatsTheme

private val NETWORK_PIECES = setOf("warning", "prompt", "prompt-direct", "tor-starting")

/**
 * The gallery's own services: a fixture backend, a lock that is already unlocked, sample words and the real Inkan seals.
 * Nothing here opens the real vault or the Keystore, so a gallery run can never touch a wallet.
 */
class GalleryHolder : ViewModel() {
    val seals = InkanSealProvider()
    val lock = FakeAppLock()
    val backend = FakeBackend(seals, SampleWordList(), System::currentTimeMillis, 0, lock)
    val ledger = GalleryLedger()

    /** Level 2: radios and the signer are scripted by hand. */
    val radios = FakeRadios()
    val paper = GalleryPaper()
    val services = Services(
        wallets = backend, gate = backend, backup = backend, addresses = backend, history = backend, send = backend,
        lock = lock, words = SampleWordList(), seals = seals, secrets = backend,
        clock = System::currentTimeMillis,
    ).withLedger(ledger).also {
        it.backupVault = FakeBackupFiles(seals, System::currentTimeMillis, lock)
        it.radios = radios
        it.paper = paper
    }
    val session = AppSession(services)
}

/**
 * Debug only. Opens one screen on sample data so it can be screenshotted:
 * am start -n io.github.rexstarbsv.simplysats/.GalleryActivity --es route home --es theme dark [--es state picker]
 * The window is deliberately not secure here so screencap works; MainActivity stays secure in every build.
 */
class GalleryActivity : GuardedActivity() {
    private val password = "gallery-pass-1"
    private val passphrase = "river"
    private val wif = "5HueCGU8rMjxEXxiPuD5BDku4MkFqeZyd4dZ1jvhTVqvbTLvyTJ"
    private val bip38 = "6P" + "f".repeat(56)
    private val b58 = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"
    private val rolls = "6254315243".repeat(10)

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(AppLocale.apply(base, GalleryLanguage.load(base)))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // --ez probe true logs how far every scrolling part of the entry can scroll (tag SCROLLPROBE), see tools/scroll_probe.py
        io.github.rexstarbsv.simplysats.ui.ScrollProbe.on = intent.getBooleanExtra("probe", false)
        // --es lang de (or zh-CN, system, ...) shows the entry in that language; the index picker sets the same choice
        intent.getStringExtra("lang")?.let { GalleryLanguage.fromExtra(it) }?.let { wanted ->
            if (wanted != GalleryLanguage.load(this)) {
                GalleryLanguage.save(this, wanted)
                recreate()
                return
            }
        }
        if (intent.getStringExtra("route").isNullOrEmpty()) {
            setContent {
                SimplySatsTheme(ThemeMode.LIGHT) {
                    GalleryIndex(
                        GalleryLanguage.load(this),
                        { GalleryLanguage.save(this, it); recreate() },
                        { r, s -> startActivity(Intent(this, GalleryActivity::class.java).putExtra("route", r).putExtra("state", s ?: "-")) },
                    )
                }
            }
            return
        }
        val holder = ViewModelProvider(this)[GalleryHolder::class.java]
        val session = holder.session
        val route = intent.getStringExtra("route").orEmpty()
        val state = intent.getStringExtra("state")?.takeIf { it != "-" }
        val dark = intent.getStringExtra("theme") == "dark"
        var known = true
        // Debug builds have level 3 on; the level3off entries draw the same screens with the switch off, as a release build has it.
        Level3.enabled = route != "level3off" && BuildConfig.LEVEL3_ENABLED
        if (savedInstanceState == null) {
            session.settings.setTheme(if (dark) ThemeMode.DARK else ThemeMode.LIGHT)
            known = GalleryEntries.all.contains(route to state)
            if (known) {
                val (r, st) = if (route == "level3off") level3OffScreen(state) else route to state
                setUp(holder, r, st)
            }
        }
        setContent {
            val settings = session.settings.observe()
            SimplySatsTheme(settings.theme) {
                when {
                    !known -> Surface(color = MaterialTheme.colorScheme.background) { Text("Unknown gallery entry: $route ${state ?: "-"}") }
                    route == "boot" -> Boot(session, state)
                    GallerySheets.isSheet(route) -> GallerySheets.Page(route, holder, rememberSheetTexts(), intent.getStringExtra("paper") == "letter")
                    route == "sweep" -> GallerySweep.Sweep(state, holder.seals)
                    route == "importcash" -> GallerySweep.Import(state, holder.seals)
                    route == "signerenrol" -> GallerySigner.Enrol(state, holder.seals)
                    route == "fields" -> GallerySigner.Fields(state)
                    route == "setupsaving" -> io.github.rexstarbsv.simplysats.ui.ScreenScaffold("New wallet", null) {
                        io.github.rexstarbsv.simplysats.ui.SetupSavingPanel(
                            io.github.rexstarbsv.simplysats.core.vm.SetupState(saving = true, fromFile = state == "file", fileTotal = if (state == "file") 20 else 0, fileIndex = if (state == "file") 7 else 0, fileName = "T07 Gifts"),
                        )
                    }
                    route == "network" && state in NETWORK_PIECES -> NetworkPiece(state!!)
                    route == "seal" -> Box {
                        AppRoot(session, onExit = { finish() })
                        SealSheet(sealDetails(holder, state)) { finish() }
                    }
                    else -> AppRoot(session, onExit = { finish() })
                }
            }
        }
    }

    /** The screens a release build shows with level 3 off, as the route and state that set them up. */
    private fun level3OffScreen(state: String?): Pair<String, String?> = when (state) {
        "setup-choose" -> "setup" to "choose"
        "setup-options" -> "setup" to "new"
        "home" -> "home" to "level3"
        "scan-rejected" -> "home" to "scan-not-recognised"
        "more" -> "more" to "level3"
        "guide" -> "guide" to null
        else -> "backup" to "level3"
    }

    /** The network pieces drawn on their own: the question, the warning of the switch and the Tor-starting panel. */
    @Composable
    private fun NetworkPiece(state: String) {
        when (state) {
            "prompt" -> GoOnlineDialog(viaTor = true, onYes = {}, onNo = {})
            "prompt-direct" -> GoOnlineDialog(viaTor = false, onYes = {}, onNo = {})
            "tor-starting" -> TorStartingPanel(onStayOffline = {})
            else -> NetworkScreen(
                "", NetworkMode.OFFLINE, false, onGoOnline = {}, onGoOffline = {}, onSetWithoutTor = {}, onBack = {}, askFirst = true,
            )
        }
    }

    @Composable
    private fun Boot(session: AppSession, state: String?) {
        val colors = StartupColors.of(MaterialTheme.colorScheme.background.luminance() < 0.5f)
        when (state) {
            "still" -> BootScreen(session, animate = false)
            "mid" -> StartupPanel(StartupTimeline.frame(0.6), colors)
            else -> BootScreen(session)
        }
    }

    private fun sealDetails(holder: GalleryHolder, state: String?): SealDetails {
        val s = holder.services
        return when (state) {
            "address" -> s.addresses.receiveAddress(s.wallets.currentId()!!)!!.let { SealDetails(it.seal, it.address) }
            "signer" -> SealDetails(holder.seals.signer("02" + "5a".repeat(32)))
            "release" -> SealDetails(holder.seals.file("c96d3aa5614f911e723af1a4e85d4958ae1b61093c4b207c917dd3b4bf985309"))
            else -> SealDetails(s.wallets.wallets().first { it.id == s.wallets.currentId() }.seal)
        }
    }

    /** Four wallets of the roles the screens care about, and a fifth that uses a 25th word. All fixtures, all in memory. */
    private fun secondCheckFixture(s: Services, withSpent: Boolean): SecondSourceOutcome {
        val id = s.wallets.currentId()!!
        val addrs = s.addresses.list(id, Chain.RECEIVE).take(3).map { it.address }
        val verdicts = if (withSpent) listOf(CoinVerdict.STILL_UNSPENT, CoinVerdict.SPENT, CoinVerdict.UNKNOWN) else List(3) { CoinVerdict.STILL_UNSPENT }
        return SecondSourceOutcome.Checked(addrs.mapIndexed { i, a -> SecondSourceRow(a, 0, i.toLong(), "%064x".format(i + 1), 0, 120_000L * (i + 1), verdicts[i]) })
    }

    private fun seedWallets(holder: GalleryHolder): List<String> {
        val s = holder.services
        val specs = listOf(
            Triple("Everyday", ColdLevel.ONE, 24), Triple("Paper savings", ColdLevel.TWO, 12),
            Triple("Signer watch", ColdLevel.THREE, 0), Triple("Spending", ColdLevel.ONE, 12),
            Triple("Travel", ColdLevel.ONE, 24),
        )
        return specs.mapIndexed { i, (title, level, count) ->
            val w = if (level == ColdLevel.THREE) {
                s.wallets.addWatch("xpub" + (0 until 107).map { b58[(it * 7 + 3) % b58.length] }.joinToString(""))!!
            } else {
                val pass = if (i == 4) passphrase else null
                val w = s.wallets.beginNew(NewWalletRequest(level, count, pass, null))
                check(s.gate.verify(w.id, s.backup.words(w.id)!!, pass))
                w
            }
            s.wallets.rename(w.id, title)
            w.id
        }
    }

    private fun setUp(holder: GalleryHolder, route: String, state: String?) {
        val session = holder.session
        val s = holder.services
        val ids = seedWallets(holder)
        if (!(route == "setup" && (state?.startsWith("password") == true || state == "level2-lock"))) holder.lock.setPassword(password)
        holder.backend.select(
            ids[
                when {
                    GallerySheets.isSheet(route) -> GallerySheets.walletIndex(route)
                    state == "level2" || (route == "send" && state?.startsWith("paper") == true) || (route == "changelevel" && state?.startsWith("two") == true) -> 1
                    route == "changelevel" && (state?.startsWith("three") == true || state?.startsWith("watch") == true) -> 2
                    route == "send" && state == "passphrase" -> 4
                    state == "level3" || state == "level3-signer" || (route == "send" && (state == "request" || state == "paymail-level3" || state?.startsWith("level3") == true)) || route == "signer" -> 2
                    route == "print" && state?.contains("passphrase") == true -> 4
                    else -> 0
                },
            ],
        )
        if (state == "level3-signer" || (route == "changelevel" && state?.startsWith("three") == true)) holder.backend.markSigner(ids[2])
        if (state == "offline") holder.backend.setRoute(RouteState.NONE)
        scanState(holder, route, state)
        val target: Route? = when (route) {
            "setup" -> Route.Setup
            "home", "seal" -> Route.Home
            "history" -> Route.History
            "send" -> Route.Send
            "more" -> Route.More
            "backup" -> Route.Backup
            "print" -> Route.Print
            "backupfile" -> Route.BackupFile
            "testbackup" -> Route.TestBackup
            "addresses" -> Route.Addresses
            "addressbook" -> Route.AddressBook
            "coins" -> Route.Coins
            "address" -> when (state) {
                "receive", "pdf-note" -> Route.Address(Chain.RECEIVE, 1)
                "reported" -> Route.Address(Chain.RECEIVE, 2)
                "unused" -> Route.Address(Chain.RECEIVE, 5)
                else -> Route.Address(Chain.CHANGE, 1)
            }
            "xpub" -> Route.Xpub
            "inkanchecker" -> Route.InkanChecker
            "guide" -> Route.Guide
            "help" -> Route.Help
            "disclaimer" -> Route.Disclaimer
            "about" -> Route.About
            "network" -> Route.Network
            "signer" -> Route.Signer
            "changelevel" -> Route.ChangeLevel
            "erase" -> Route.Erase
            "unlock" -> Route.Unlock
            else -> null
        }
        if (route == "unlock") {
            holder.lock.relock()
            session.lockScreen.refresh()
            if (state == "wrong") session.lockScreen.submit("not the password")
        }
        when (route) {
            "boot" -> bootState(session, holder, state)
            "setup" -> driveSetup(session, s, state, holder)
            "network" -> { driveBridge(session, state); GalleryServers.drive(session, state) }
            "backupfile" -> driveBackupFile(session, s, state)
            "testbackup" -> driveTestBackup(session, s, state, holder)
            "home", "seal" -> {
                val vm = session.home
                vm.refresh()
                when (state) {
                    "hidden" -> vm.toggleHidden()
                    "picker" -> vm.openPicker()
                    "menu" -> vm.openMenu()
                    "qr-sheet" -> vm.openActions()
                    "request" -> { vm.openRequest(); vm.setRequestText("0.05") }
                    "request-any" -> { vm.openRequest(); vm.setAnyAmount(true) }
                    "request-any-present" -> { vm.openRequest(); vm.setAnyAmount(true); vm.confirmRequest() }
                    "request-present" -> { vm.setRequestText("0.05"); vm.openPresent() }
                    "big" -> vm.setRequestText("9999.99999999")
                    "big-present" -> { vm.setRequestText("9999.99999999"); vm.openPresent() }
                    "scan-camera" -> vm.openScan()
                    "scan-not-recognised" -> vm.showScanRejected(ScanReject.NOT_RECOGNISED)
                    "scan-no-signer-send" -> vm.showScanRejected(ScanReject.NO_WAITING_SEND)
                }
            }
            "history" -> {
                val vm = session.scoped(Route.History, "history") { HistoryViewModel(s, session.settings) }
                if (state == "sats") vm.toggleUnit()
                if (state == "detail") vm.select(vm.state.rows[3])
                if (state == "notes") {
                    // The notes a sweep and an import write on their own transactions, as the app writes them (see AppRoot autoNote).
                    val paper = getString(R.string.note_from_paper)
                    val import = getString(R.string.note_from_import)
                    val rows = vm.state.rows
                    session.addressBook.addNoteIfAbsent(rows[0].txid, getString(R.string.note_part, import, 3, 50))
                    session.addressBook.addNoteIfAbsent(rows[2].txid, paper)
                    session.addressBook.addNoteIfAbsent(rows[3].txid, import)
                }
            }
            "send" -> sendState(holder, state, ids)
            "more" -> {
                val vm = session.scoped(Route.More, "more") { MoreViewModel(s) }
                if (state == "rename") vm.startRename()
            }
            "backup" -> {
                val vm = session.scoped(Route.Backup, "backup") { BackupViewModel(s) }
                if (state == "words" || state == "pdf-note") vm.unlock(password)
                if (state == "pdf-note") drivePdf(session.scoped(Route.Backup, "pdf") { PrintViewModel(s) { session.sheetTexts() }.standardPdfSaver(Paper.A4) }, state)
            }
            "address" -> if (state == "pdf-note") {
                val entry = AddressesViewModel(s).entry(Chain.RECEIVE, 1)!!
                drivePdf(session.scoped(Route.Address(Chain.RECEIVE, 1), "pdf") { PrintViewModel(s) { session.sheetTexts() }.receivePdfSaver(entry, Paper.A4) }, state)
            }
            "print" -> {
                val pdf = session.scoped(Route.Print, "pdf") { PrintViewModel(s) { session.sheetTexts() }.standardPdfSaver(Paper.A4) }
                if (state?.startsWith("pdf") == true) drivePdf(pdf, state)
                val vm = session.scoped(Route.Print, "print") { PrintViewModel(s) { session.sheetTexts() } }
                if (state?.startsWith("secret") == true) {
                    vm.beginSecret()
                    if (state != "secret-confirm") vm.confirm(PrintViewModel.CONFIRM_PHRASE)
                    if (state == "secret-notice") vm.unlock(password)
                }
            }
            "addresses" -> {
                val vm = session.scoped(Route.Addresses, "addresses") { AddressesViewModel(s) }
                when (state) {
                    "change" -> vm.setTab(AddressTab.CHANGE)
                    "unspent" -> vm.setTab(AddressTab.UNSPENT)
                    "gap", "gap-stopped" -> vm.toggleGap()
                    "check-explain" -> vm.startSecondCheck()
                    "check-working" -> vm.showSecondCheck(SecondCheckPhase.WORKING)
                    "check-done", "check-spent" -> vm.showSecondCheck(SecondCheckPhase.DONE, secondCheckFixture(s, state == "check-spent"))
                    "check-cannot" -> vm.showSecondCheck(SecondCheckPhase.DONE, SecondSourceOutcome.CannotCheck)
                    "check-none" -> vm.showSecondCheck(SecondCheckPhase.DONE, SecondSourceOutcome.NoCoins)
                }
            }
            "addressbook" -> if (state != "empty") {
                session.addressBook.add(BackupPayee("address", "1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa", "Alice", "bubble gum"))
                session.addressBook.add(BackupPayee("address", "1BvBMSEYstWetqTFn5Au4m4GFg7xJaNVN2", "Charlie", "books"))
                session.addressBook.add(BackupPayee("paymail", "bob@example.com", "Bob", null))
                session.addressBook.add(BackupPayee("paymail", "dave@example.com", "Dave", null))
            }
            "coins" -> {
                val lg = s.ledger as GalleryLedger
                if (state == "empty") {
                    lg.coins = emptyList()
                } else {
                    lg.coins = listOf(
                        CoinRow("22".repeat(32), 1, 1_000_000, CoinState.PROVEN, held = false, immature = false),
                        CoinRow("11".repeat(32), 0, 250_000, CoinState.PROVEN, held = false, immature = false),
                        CoinRow("33".repeat(32), 0, 5_000, CoinState.PROVEN, held = false, immature = false),
                        CoinRow("44".repeat(32), 0, 1, CoinState.PROVEN, held = false, immature = false, ordinal = true),
                    )
                    if (state == "frozen") s.wallets.currentId()?.let { session.frozenCoins.freeze(it, "33".repeat(32), 0) }
                }
            }
            "xpub" -> {
                val vm = session.scoped(Route.Xpub, "xpub") { XpubViewModel(s) }
                if (state != null) vm.acknowledge()
                if (state == "copy-confirm") vm.requestCopy()
            }
            "inkanchecker" -> {
                val vm = session.scoped(Route.InkanChecker, "inkanchecker") { InkanCheckerViewModel { null } }
                val seal = "ik120a2d9aea481c1e1"
                when (state) {
                    "any" -> { vm.setKind("address"); vm.setData("1BvBMSEYstWetqTFn5Au4m4GFg7xJaNVN2") }
                    "other-kind" -> { vm.setKind(null); vm.setOtherKind("acme:invoice@t1"); vm.setData("invoice 1042") }
                    "hex" -> { vm.setKind("code"); vm.setHex(true); vm.setData("00ff10 ab") }
                    "error" -> { vm.setKind(null); vm.setOtherKind("x".repeat(256)); vm.setData("anything") }
                    "sheet", "sheet-error" -> {
                        vm.setMode(CheckMode.SHEET)
                        vm.setPrintId(if (state == "sheet") "jpks-g5s8" else "JPKS-G5S0")
                        vm.setPage("1"); vm.setPages("2"); vm.setWallet(seal)
                    }
                }
            }
            "changelevel" -> GalleryChangeLevel.drive(session.scoped(Route.ChangeLevel, "changelevel") { ChangeLevelViewModel(s) }, s, state)
            "erase" -> {
                val phrase = getString(R.string.erase_phrase)
                val vm = session.scoped(Route.Erase, "erase") { EraseViewModel(s, phrase) }
                if (state == "typed") vm.setPhrase(phrase)
                if (state == "error") { vm.setPhrase("wrong"); vm.confirm() }
            }
        }
        if (target != null) check(session.nav.replaceAll(target)) { "route not reachable: $route" }
    }

    /** The send screen's states: the fixture planner, scripted to answer as each state needs. */
    private fun sendState(holder: GalleryHolder, state: String?, ids: List<String>) {
        val session = holder.session
        val s = holder.services
        val planner = GallerySend(holder.backend)
        val services = Services(
            s.wallets, s.gate, s.backup, s.addresses, s.history, planner, s.lock, s.words, s.seals, s.secrets, s.clock,
        ).withLedger(s.ledger).also { it.backupVault = s.backupVault; it.sweepNet = s.sweepNet; it.radios = holder.radios; it.paper = holder.paper }
        val vm = session.scoped(Route.Send, "send") { SendViewModel(services, session.settings) }
        if (state == "empty") return
        val payMailState = state?.startsWith("paymail") == true || state == "host-rejected" || state == "sent-unconfirmed"
        vm.setInput(when {
            state == "error" -> "not an address"
            payMailState -> "alice@example.test"
            else -> s.addresses.receiveAddress(ids[3])!!.address
        })
        vm.setAmount("0.01")
        if (state == "paymail-max") vm.sendMax()
        val quote = Quote(
            listOf(QuoteOutput(s.addresses.receiveAddress(ids[3])!!.address, 1_000_000, s.seals.address(s.addresses.receiveAddress(ids[3])!!.address))),
            113, null,
        )
        val payMailQuote = quote.copy(payMail = "alice@example.test")
        val scriptOutput = QuoteOutput("", 400_000, null, "6a0b68656c6c6f20776f726c64")
        val refusals = mapOf(
            "paymail-dns-needs-tor" to PayMailProblem.DNS_NEEDS_TOR, "paymail-dns-failed" to PayMailProblem.DNS_LOOKUP_FAILED,
            "paymail-dns-refused" to PayMailProblem.DNS_TARGET_REFUSED, "paymail-no-destination" to PayMailProblem.NO_P2P_DESTINATION,
            "paymail-no-receive" to PayMailProblem.NO_RECEIVE_ROUTE, "paymail-sum" to PayMailProblem.WRONG_SUM,
            "paymail-dust" to PayMailProblem.DUST_OUTPUT, "paymail-outputs" to PayMailProblem.TOO_MANY_OUTPUTS,
            "paymail-template" to PayMailProblem.BAD_TEMPLATE, "paymail-redirect" to PayMailProblem.TOO_MANY_REDIRECTS,
            "paymail-big" to PayMailProblem.TOO_BIG, "paymail-slow" to PayMailProblem.TOO_SLOW,
            "paymail-declined" to PayMailProblem.HOST_DECLINED, "paymail-not-paymail" to PayMailProblem.NOT_PAYMAIL,
            "paymail-unreachable" to PayMailProblem.UNREACHABLE, "paymail-bad-answer" to PayMailProblem.BAD_ANSWER,
            "paymail-not-plain" to PayMailProblem.NOT_PLAIN_ADDRESS,
            "paymail-onion-not-answering" to PayMailProblem.ONION_NOT_ANSWERING, "paymail-onion-needs-tor" to PayMailProblem.ONION_NEEDS_TOR,
        )
        refusals[state]?.let { planner.prepared = Prepared.PayMailRefused(it) }
        val unlocking = setOf("sending", "wrong-pin", "passphrase", "stale", "refused", "rejected", "not-sent", "maybe", "sent",
            "host-rejected", "sent-unconfirmed", "bridge-accepted", "bridge-peers", "bridge-charges", "bridge-failed", "bridge-mismatch")
        when (state) {
            "paymail", "paymail-level3" -> planner.prepared = Prepared.Ready(payMailQuote)
            "paymail-basic", "paymail-basic-ticked" -> planner.prepared = Prepared.Ready(payMailQuote.copy(hostNotTold = true))
            "paymail-script", "paymail-script-confirm" ->
                planner.prepared = Prepared.Ready(payMailQuote.copy(outputs = listOf(scriptOutput) + quote.outputs.map { it.copy(sats = 600_000) }))
            "paymail-onion" -> planner.prepared = Prepared.Ready(payMailQuote.copy(hostOnion = true))
            "paymail-dns" -> planner.prepared = Prepared.Ready(payMailQuote.copy(hostDns = "cloud.example.test"))
            "paymail-tor" -> planner.prepared = Prepared.PayMailTorRefused
            "host-rejected" -> planner.result = SendResult.HostRejected("note required")
            "sent-unconfirmed" -> planner.result = SendResult.Sent("ab".repeat(32), judged = true, hostConfirmed = false)
            "insufficient" -> planner.prepared = Prepared.Insufficient(1_000_000, 5_000_000)
            "dust" -> planner.prepared = Prepared.Dust(546)
            "one-source", "one-source-ticked", "one-source-untick" -> planner.prepared = Prepared.Ready(quote.copy(oneSourceOnly = true))
            "coin-spent" -> planner.prepared = Prepared.CoinSpent
            "cannot-check" -> planner.prepared = Prepared.CannotCheck
            "dust-to-fee" -> planner.prepared = Prepared.Ready(quote.copy(fee = 430, dustToFee = 317))
            "checking" -> planner.hangPrepare = true
            "wrong-pin" -> planner.result = SendResult.WrongSecret
            "stale" -> planner.result = SendResult.Stale
            "refused" -> planner.result = SendResult.Refused
            "rejected" -> planner.result = SendResult.Rejected("bad-txns-inputs-missingorspent")
            "not-sent" -> planner.result = SendResult.NotSent("no operator took the transaction")
            "maybe" -> planner.result = SendResult.MayHaveGoneOut("an operator's answer was lost")
            "sent" -> planner.result = SendResult.Sent("ab".repeat(32), judged = true)
            "bridge-accepted" -> planner.result = SendResult.Sent("ab".repeat(32), judged = true, bridge = BridgeBroadcast.Accepted(null))
            "bridge-peers" -> planner.result = SendResult.Sent("ab".repeat(32), judged = true, bridge = BridgeBroadcast.Accepted(7))
            "bridge-charges" -> planner.result = SendResult.Sent("ab".repeat(32), judged = true, bridge = BridgeBroadcast.Charges)
            "bridge-failed" -> planner.result = SendResult.Sent("ab".repeat(32), judged = true, bridge = BridgeBroadcast.Failed(BridgeWhy.TIMEOUT))
            "bridge-mismatch" -> planner.result = SendResult.Sent("ab".repeat(32), judged = true, bridge = BridgeBroadcast.Failed(BridgeWhy.TXID_MISMATCH, 200))
            "sending" -> planner.hangSend = true
        }
        if (state in unlocking) planner.prepared = Prepared.Ready(if (payMailState) payMailQuote else quote)
        if (state?.startsWith("paper-") == true) {
            return paperState(holder, vm, planner, if (state == "paper-one-source") quote.copy(oneSourceOnly = true) else if (payMailState) payMailQuote else quote, state)
        }
        if (state?.startsWith("level3") == true) return levelThreeState(vm, planner, quote, state)
        if (state == "request" || state == "paymail-level3") {
            planner.prepared = Prepared.Ready(if (state == "request") quote else payMailQuote)
            vm.send(); vm.confirm()
            return
        }
        if (state == "checking") {
            Thread { vm.send() }.apply { isDaemon = true }.start()
            return
        }
        if (state != null) vm.send()
        if (state == "one-source-ticked") vm.setOneSourceTick(true)
        if (state == "paymail-basic-ticked") vm.setHostNotToldTick(true)
        if (state == "one-source-untick") vm.confirm()
        if (state == "unlock" || state == "passphrase" || state == "paymail-script-confirm" || state in unlocking) vm.confirm()
        if (state in unlocking) {
            vm.setPassword(if (state == "wrong-pin") "wrong" else password)
            if (state == "passphrase") return
            if (state == "sending") Thread { vm.unlock() }.apply { isDaemon = true }.start() else vm.unlock()
        }
    }

    /** Level 3 spending: the review, the request loop, scanning the signer's answer and each way it ends, over the scripted planner. */
    private fun levelThreeState(vm: SendViewModel, planner: GallerySend, quote: Quote, state: String) {
        val request = AnimatedQr.frames(ByteArray(3100) { (it * 7 + 3).toByte() })
        val answer = AnimatedQr.frames(ByteArray(1700) { (it * 5 + 1).toByte() })
        val other = AnimatedQr.frames(ByteArray(1700) { (it * 3 + 2).toByte() })
        planner.frames = request
        val big = SkippedCoin("5b67b275274f9f8199191e47e685f0bc6e10a377f96a5e9831a13581a88ec572", 0, 2_000_000, SkipReason.PARENT_TOO_BIG, 9_120)
        val held = SkippedCoin("a4a7e5e143df6f14c21ec895a6ae3a0d29a652af18d870385699a1a0e9020b19", 1, 300_000, SkipReason.PARENT_NOT_HELD)
        planner.prepared = when (state) {
            "level3-parents" -> Prepared.SignerParents(listOf(big, held))
            "level3-too-big" -> Prepared.RequestTooBig(74, 60)
            "level3-skipped" -> Prepared.Ready(quote.copy(skipped = listOf(big, held)))
            "level3-one-source", "level3-one-source-ticked" -> Prepared.Ready(quote.copy(oneSourceOnly = true))
            else -> Prepared.Ready(quote)
        }
        vm.send()
        if (state in setOf("level3-review", "level3-skipped", "level3-parents", "level3-too-big", "level3-one-source")) return
        if (state == "level3-one-source-ticked") vm.setOneSourceTick(true)
        vm.confirm()
        when (state) {
            "level3-scan" -> vm.startScanning()
            "level3-progress" -> { vm.startScanning(); answer.take(2).forEach { vm.answerFrame(it) } }
            "level3-bad-answer" -> {
                planner.answer = SendResult.BadAnswer(SignerProblem.SIGNATURE_INVALID)
                vm.startScanning(); answer.forEach { vm.answerFrame(it) }
            }
            "level3-frame-bad" -> { vm.startScanning(); vm.answerFrame(answer[0]); vm.answerFrame(other[1]) }
            "level3-checking" -> {
                planner.hangSend = true
                vm.startScanning()
                Thread { answer.forEach { vm.answerFrame(it) } }.apply { isDaemon = true }.start()
            }
            "level3-sent" -> {
                planner.answer = SendResult.Sent("ab".repeat(32), judged = true)
                vm.startScanning(); answer.forEach { vm.answerFrame(it) }
            }
        }
    }

    /** Level 2 spending: the three steps and their ends, over the scripted signer. The typed words are not shown by the fields (they are fresh). */
    private fun paperState(holder: GalleryHolder, vm: SendViewModel, planner: GallerySend, quote: Quote, state: String) {
        planner.prepared = Prepared.Ready(quote)
        val paper = holder.paper
        vm.send()
        holder.backend.setRoute(RouteState.NONE)
        fun type(n: Int) { (0 until n).forEach { vm.setPaperWord(it, "word".toCharArray()) } }
        when (state) {
            "paper-radios" -> { holder.radios.set(wifi = true, bluetooth = true); vm.radioTick() }
            "paper-words" -> { vm.paperNext(); type(7) }
            "paper-mismatch" -> { paper.signResult = PaperSignResult.NotThisWallet; vm.paperNext(); type(vm.paperWordCount); vm.signPaper() }
            "paper-aborted" -> { paper.signResult = PaperSignResult.Aborted; vm.paperNext(); type(vm.paperWordCount); vm.signPaper() }
            "paper-signing" -> {
                paper.hang = true
                vm.paperNext(); type(vm.paperWordCount)
                Thread { vm.signPaper() }.apply { isDaemon = true }.start()
            }
            "paper-signed", "paper-signed-ready", "paper-sent" -> {
                vm.paperNext(); type(vm.paperWordCount); vm.signPaper()
                if (state != "paper-signed") holder.backend.setRoute(RouteState.TOR)
                if (state == "paper-sent") vm.broadcastPaper()
            }
        }
    }

    /** The states of the scan: figures, notes and the gap guard, set on the fixtures before the screen reads them. */
    private fun scanState(holder: GalleryHolder, route: String, state: String?) {
        val b = holder.backend
        val hour = 3_600_000L
        val gap = Keygen.GAP_LIMIT
        when (state) {
            "big", "big-present" -> b.balanceOverride = Balance(999_999_999_999, 12_345_678)
            "scan-reported" -> b.balanceOverride = Balance(250_000_000, 1_200_000)
            "scan-immature" -> b.balanceOverride = Balance(250_000_000, 0, 5_000_000_000)
            "scan-no-headers" -> holder.ledger.current = LedgerStatus(Notice.NO_HEADERS, 3 * hour, false)
            "scan-clock" -> holder.ledger.current = LedgerStatus(Notice.CLOCK_BEHIND, 5 * hour, false)
            "scan-clock-set" -> holder.ledger.current = LedgerStatus(Notice.CLOCK_FAR_BEHIND, null, false)
            "scan-checkpoint" -> holder.ledger.current = LedgerStatus(Notice.CHECKPOINT_MISSING, null, false)
            "scan-incomplete" -> holder.ledger.current = LedgerStatus(Notice.INCOMPLETE, 40 * 60_000L, false)
            "scan-bad-source" -> holder.ledger.current = LedgerStatus(Notice.NONE, 60_000L, false, badSources = 2)
            "scan-rebuilt" -> holder.ledger.current = LedgerStatus(Notice.NONE, null, true)
            "sent-not-seen" -> holder.ledger.current = LedgerStatus(Notice.NONE, 60_000L, false, sentNotSeen = 1)
            "may-have-gone-out" -> holder.ledger.current = LedgerStatus(Notice.NONE, 60_000L, false, mayHaveGoneOut = 1)
            "offline-age" -> { holder.services.net.goOffline(); holder.ledger.current = LedgerStatus(Notice.NONE, 3 * hour, false) }
            "offline-never" -> holder.services.net.goOffline()
            "without-tor" -> holder.services.net.setWithoutTor(true)
            "single-source" -> holder.services.net.settings.setMinSources(1)
            "gap-warn" -> b.gapOverride = GapStatus(gap - 4, 4, gap, warn = true)
            "gap-stopped" -> b.gapOverride = GapStatus(gap, 0, gap, stopped = true)
            "waiting" -> b.gapOverride = GapStatus(0, gap, gap, waiting = true)
            "gap-used" -> b.gapOverride = GapStatus(3, gap - 3, gap, mayHaveBeenUsed = true)
            "states" -> b.rowStates = { i -> ProofState.values()[i % 3] }
            "unavailable" -> b.historyUnavailable = true
        }
        if (route == "network" && state == "offline") holder.services.net.goOffline()
        if (route == "history" && state == "states") b.balanceOverride = Balance(250_000_000, 1_200_000, 5_000_000_000)
    }

    private fun bootState(session: AppSession, holder: GalleryHolder, state: String?) {
        if (state == "tor-starting") return session.boot.torStarting(true)
        val cause = when (state) {
            "storage" -> StartFailureCause.STORAGE_UNREADABLE
            "damaged" -> StartFailureCause.DATA_DAMAGED
            "tor" -> StartFailureCause.TOR_UNAVAILABLE
            else -> return
        }
        holder.backend.startOverride = StartResult.Failed(cause)
        session.boot.start()
    }

    /** The Save as PDF states: the note, the cloud warning, saved, and a write that failed. */
    private fun drivePdf(vm: PdfSaveViewModel, state: String?) {
        vm.begin()
        if (state == "pdf-note") return
        vm.continueFromNote()
        vm.locationChosen(if (state == "pdf-cloud") "com.google.android.apps.docs.storage" else "com.android.externalstorage.documents")
        when (state) {
            "pdf-done" -> vm.written(true)
            "pdf-failed" -> vm.written(false)
        }
    }

    private val filePassword = "orbit lemon river seat tiger mouse"

    /** A real backup file of the three sample wallets (scrypt at logN 18), made when asked. */
    private fun sampleFile(holder: GalleryHolder, damaged: Boolean = false): ByteArray {
        val src = FakeBackupFiles(holder.seals, System::currentTimeMillis)
        val got = src.collect("", src.candidates().map { it.id }) as CollectOutcome.Done
        val files = BackupSheets.attachments(got.wallets, includeWords = true, paper = Paper.A4, date = "2026-12-01")
        var plain = BackupFormat.encode(BackupPayload("2026-12-01", got.wallets.map { it.wallet }, files))
        if (damaged) plain = String(plain, Charsets.UTF_8).replaceFirst("\"data\": \"JVBERi", "\"data\": \"!VBERi").toByteArray()
        return Age.encrypt(plain, BackupPassword.bytes(filePassword))
    }

    /**
     * Level 2 records of public test words: 12 words with no 25th word, 24 with one, an old record with no word shape, and (with
     * [damaged]) one whose word count is not valid. The 25th word itself is never written.
     */
    private fun level2File(holder: GalleryHolder, damaged: Boolean = false, onlyOld: Boolean = false): ByteArray {
        val w12 = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
        val w24 = "legal winner thank year wave sausage worth useful legal winner thank year wave sausage worth useful legal winner thank year wave sausage worth title"
        fun record(name: String, words: String, pass: String, shape: PaperShape?) = Keygen.account(words, pass).let {
            BackupWallet(name, 2, BackupKind.WATCH, null, 0, false, it.xpub(), holder.seals.wallet(it.pubKey).code, "2026-11-30", shape)
        }
        val wallets = if (onlyOld) listOf(record("Paper (old file)", w12, "", null)) else listOf(
            record("Paper 12", w12, "", PaperShape(12, false)),
            record("Paper 24 with 25th word", w24, "river", PaperShape(24, true)),
            record("Paper (old file)", w12, "", null),
        ) + if (damaged) listOf(record("Paper (bad count)", w12, "", PaperShape(15, false))) else emptyList()
        var plain = BackupFormat.encode(BackupPayload("2026-12-01", wallets))
        if (damaged) plain = String(plain, Charsets.UTF_8).replace("\"word_count\": 15", "\"word_count\": 13").toByteArray()
        return Age.encrypt(plain, BackupPassword.bytes(filePassword))
    }

    private fun background(work: () -> Unit) = Thread(work).apply { isDaemon = true }.start()

    private fun driveBackupFile(session: AppSession, s: Services, state: String?) {
        val never = java.util.concurrent.CountDownLatch(1)
        val other = BackupPayload(
            "2026-12-01",
            listOf(BackupWallet("Everyday", 1, BackupKind.WORDS, "zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo wrong".toCharArray(), 12, false, null, null, "2026-11-30")),
        )
        val vm = session.scoped(Route.BackupFile, "backupfile") {
            when (state) {
                "working" -> BackupExportViewModel(s) { _, _ -> never.await(); ByteArray(0) }
                "memory" -> BackupExportViewModel(s) { _, _ -> throw AgeException(AgeError.NOT_ENOUGH_MEMORY) }
                "mismatch" -> BackupExportViewModel(s) { _, w -> Age.encrypt(BackupFormat.encode(other), w) }
                "export-failed" -> BackupExportViewModel(s) { _, _ -> throw IllegalStateException("gallery") }
                "fresh-uptodate" -> BackupExportViewModel(s, freshness = MemoryBackupFreshnessStore(LastBackup(
                    BackupFreshness.bookHash(emptyList()), BackupFreshness.notesHash(emptyList()),
                    BackupFreshness.frozenHash(emptyList()), 880_123, s.clock())))
                "fresh-changed" -> BackupExportViewModel(s, freshness = MemoryBackupFreshnessStore(LastBackup(
                    BackupFreshness.bookHash(listOf(BackupPayee("address", "1GalleryOldPayeeValue", "Old payee", null))),
                    BackupFreshness.notesHash(emptyList()), BackupFreshness.frozenHash(emptyList()), 880_050, s.clock())))
                else -> BackupExportViewModel(s)
            }
        }
        if (state == null) return
        if (state == "fresh-uptodate" || state == "fresh-changed") return
        if (state == "pin-wrong") return vm.unlock("wrong")
        vm.unlock(password)
        if (state == "select") return
        if (state == "select-words") return vm.setIncludeWords(true)
        vm.continueFromSelect()
        when (state) {
            "password" -> return
            "password-weak" -> return vm.submitTyped("aaaaaaaaaaaa", "aaaaaaaaaaaa")
            "phrase" -> return vm.usePhrase()
            "phrase-confirm" -> { vm.usePhrase(); return vm.phraseWritten() }
        }
        // the rest make the real file, which takes seconds: not on the main thread
        background {
            vm.submitTyped(filePassword, filePassword)
            when (state) {
                "cloud" -> vm.locationChosen("com.google.android.apps.docs.storage")
                "done", "failed", "mismatch" -> {
                    vm.locationChosen("com.android.externalstorage.documents")
                    vm.check(if (state == "failed") null else vm.fileBytes())
                }
                "tool-location", "tool-cloud", "tool-working", "tool-done", "tool-skipped", "tool-write-failed", "tool-mismatch", "tool-missing" -> {
                    val local = "com.android.externalstorage.documents"
                    vm.locationChosen(local)
                    vm.check(vm.fileBytes())
                    when (state) {
                        "tool-cloud" -> vm.toolLocationChosen("com.google.android.apps.docs.storage")
                        "tool-skipped" -> vm.toolSkipped()
                        "tool-location" -> Unit
                        else -> {
                            vm.toolLocationChosen(local)
                            when (state) {
                                "tool-done" -> vm.toolFinished(ToolSaveResult.SAVED)
                                "tool-write-failed" -> vm.toolFinished(ToolSaveResult.WRITE_FAILED)
                                "tool-mismatch" -> vm.toolFinished(ToolSaveResult.MISMATCH)
                                "tool-missing" -> vm.toolFinished(ToolSaveResult.MISSING)
                            }
                        }
                    }
                }
            }
        }
    }

    /** The relay bridge section of the Network screen: each state comes from the real view model over a scripted probe. */
    private fun driveBridge(session: AppSession, state: String?) {
        val probe: BridgeProbe = when (state) {
            "bridge-headers" -> BridgeProbe.Headers(944_321)
            "bridge-broadcast-only" -> BridgeProbe.BroadcastOnly
            "bridge-unreachable" -> BridgeProbe.Failed(BridgeWhy.UNREACHABLE)
            "bridge-timeout" -> BridgeProbe.Failed(BridgeWhy.TIMEOUT)
            "bridge-no-route" -> BridgeProbe.Failed(BridgeWhy.NO_ROUTE)
            "bridge-bad-answer" -> BridgeProbe.Failed(BridgeWhy.BAD_ANSWER)
            "bridge-refused" -> BridgeProbe.Failed(BridgeWhy.REFUSED, 503)
            else -> BridgeProbe.Failed(BridgeWhy.NO_ROUTE)
        }
        val vm = BridgeViewModel(NetworkSettings(store = MemoryNetworkStore())) {
            if (state == "bridge-testing") Thread.sleep(600_000)
            probe
        }
        session.bridge = vm
        val onion = Endpoint.onionFor(ByteArray(32) { (it * 5 + 1).toByte() })
        val typed = mapOf(
            "bridge-typed" to "https://bridge.example.org", "bridge-problem-http" to "http://bridge.example.org",
            "bridge-problem-private" to "https://192.168.1.5", "bridge-problem-onion" to "http://abcdefghijklmnop.onion",
            "bridge-onion" to "http://$onion",
        )
        typed[state]?.let { vm.edit(it) }
        when {
            state == null || !state.startsWith("bridge-") || state == "bridge-typed" -> {}
            state.startsWith("bridge-problem") -> vm.add()
            state == "bridge-set" || state == "bridge-onion" -> vm.add()
            else -> {
                vm.edit("https://bridge.example.org"); vm.add()
                if (state == "bridge-testing") Thread { vm.test() }.apply { isDaemon = true }.start() else vm.test()
            }
        }
    }

    private fun driveTestBackup(session: AppSession, s: Services, state: String?, holder: GalleryHolder) {
        val never = java.util.concurrent.CountDownLatch(1)
        val vm = session.scoped(Route.TestBackup, "testbackup") {
            if (state == "working") BackupOpenViewModel(s, keepRecords = false) { _, _ -> never.await(); ByteArray(0) }
            else BackupOpenViewModel(s, keepRecords = false)
        }
        when (state) {
            null -> Unit
            "unreadable" -> vm.fileChosen(null)
            "error" -> { vm.fileChosen("this is not an age file".toByteArray()); vm.open(filePassword) }
            else -> background {
                vm.fileChosen(if (state == "result-level2") level2File(holder, damaged = true) else sampleFile(holder, damaged = state == "result-damaged"))
                when (state) {
                    "wrong" -> vm.open("not the password at all")
                    "working", "result", "result-damaged", "result-level2" -> vm.open(filePassword)
                }
            }
        }
    }

    private fun driveSetup(session: AppSession, s: Services, state: String?, holder: GalleryHolder) {
        val vm = session.setup
        val words = s.words as SampleWordList
        fun fill(n: Int, seed: Int) = (0 until n).forEach { vm.setWord(it, words.wordAt(seed + it * 13)) }
        fun toWords() { vm.chooseNew(); vm.nextFromOptions(); vm.nextFromPassphrase() }
        when (state) {
            "choose" -> Unit
            "new" -> vm.chooseNew()
            "new-level3" -> { vm.chooseNew(); vm.setLevel(ColdLevel.THREE) }
            "dice-only" -> { vm.chooseNew(); vm.setDiceOnly(true); vm.setDice(rolls.take(60)) }
            "dice-few" -> { vm.chooseNew(); vm.setDiceOnly(true); vm.setDice(rolls.take(60)); vm.nextFromOptions() }
            "dice-info" -> { vm.chooseNew(); vm.openDiceInfo() }
            "passphrase" -> { vm.chooseNew(); vm.nextFromOptions() }
            "words" -> toWords()
            "words-dice" -> { vm.chooseNew(); vm.setDiceOnly(true); vm.setDice(rolls); vm.nextFromOptions(); vm.nextFromPassphrase() }
            "gate", "password", "password-fingerprint" -> {
                toWords()
                vm.nextFromWords()
                val shown = vm.state.shownWords
                val n = if (state == "gate") 6 else shown.size
                shown.take(n).forEachIndexed { i, w -> vm.setWord(i, w) }
                if (state != "gate") vm.submitGate()
                if (state == "password-fingerprint") vm.setUseFingerprint(true)
            }
            "restore", "restore-seal", "restore-seal-passphrase" -> {
                vm.setWordCount(12); vm.chooseRestore()
                fill(if (state == "restore") 7 else 12, 5)
                if (state == "restore-seal-passphrase") { vm.setUsePassphrase(true); vm.setPassphrase("river"); vm.setPassphraseConfirm("river") }
                if (state != "restore") vm.submitRestoreWords()
            }
            "watch" -> vm.chooseWatch()
            "watch-scan" -> { vm.chooseWatch(); vm.scanXpub(true) }
            "signer" -> vm.chooseSigner()
            "level2", "level2-radios", "level2-words", "level2-covered", "level2-gate", "level2-lock" -> {
                if (state == "level2-radios" || state == "level2-lock") holder.radios.set(wifi = true, bluetooth = true)
                vm.chooseNew(); vm.setLevel(ColdLevel.TWO)
                if (state == "level2-radios") vm.nextFromOptions()
                if (state == "level2" || state == "level2-radios") { vm.radioTick(); return }
                if (state == "level2-lock") holder.radios.set(wifi = false, bluetooth = false)
                vm.nextFromOptions(); vm.nextFromPassphrase()
                if (state == "level2-gate" || state == "level2-lock") {
                    vm.nextFromWords()
                    val shown = vm.state.shownWords
                    shown.take(if (state == "level2-gate") 6 else shown.size).forEachIndexed { i, w -> vm.setWord(i, w) }
                    if (state == "level2-lock") { vm.submitGate(); holder.radios.set(wifi = true) }
                }
                if (state == "level2-covered") holder.radios.set(wifi = true)
                vm.radioTick()
            }
            "level2-restore", "level2-restore-covered" -> {
                holder.radios.set(wifi = true)
                vm.setWordCount(12); vm.chooseRestore(); vm.setLevel(ColdLevel.TWO)
                if (state == "level2-restore-covered") fill(12, 5)
                vm.radioTick()
            }
            "restore-incomplete" -> {
                vm.setWordCount(12); vm.chooseRestore(); fill(12, 5)
                vm.submitRestoreWords(); vm.confirmRestoreSeal()
                (s.ledger as GalleryLedger).current = LedgerStatus(Notice.INCOMPLETE, null, false)
                vm.runRestoreScan()
            }
            "restore-single", "restore-single-two" -> {
                s.net.settings.setMinSources(1)
                vm.setWordCount(12); vm.chooseRestore(); fill(12, 5)
                vm.submitRestoreWords(); vm.confirmRestoreSeal()
                (s.ledger as GalleryLedger).current = LedgerStatus(Notice.NONE, null, false, restoreSources = if (state == "restore-single") 1 else 2)
                vm.runRestoreScan()
            }
            "file" -> vm.chooseFile()
            "file-level2", "file-noshape" -> {
                vm.chooseFile()
                background {
                    vm.opener.fileChosen(level2File(holder, damaged = state == "file-level2", onlyOld = state == "file-noshape"))
                    vm.opener.open(filePassword)
                    if (state == "file-noshape") vm.restoreChosen()
                }
            }
            "file-password","file-list", "file-words", "file-passphrase", "file-seal" -> {
                vm.chooseFile()
                background {
                    vm.opener.fileChosen(sampleFile(holder))
                    if (state != "file-password") vm.opener.open(filePassword)
                    if (state == "file-words" || state == "file-passphrase" || state == "file-seal") {
                        val keep = if (state == "file-words") "Everyday" else "Travel"
                        vm.opener.state.views.filter { it.name != keep }.forEach { v -> vm.opener.toggle(v.index) }
                        vm.restoreChosen()
                        if (state == "file-seal") {
                            vm.setPassphrase("river"); vm.setPassphraseConfirm("river"); vm.submitFilePassphrase()
                        }
                    }
                }
            }
        }
    }
}
