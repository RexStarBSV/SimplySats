// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import io.github.rexstarbsv.simplysats.core.net.NetworkMode
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.rexstarbsv.simplysats.AppSession
import io.github.rexstarbsv.simplysats.R
import io.github.rexstarbsv.simplysats.core.check.CheckerPrefill
import io.github.rexstarbsv.simplysats.core.data.current
import io.github.rexstarbsv.simplysats.core.nav.Route
import io.github.rexstarbsv.simplysats.core.startup.StartupTimeline
import io.github.rexstarbsv.simplysats.core.tor.TorStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import io.github.rexstarbsv.simplysats.core.vm.AddressesViewModel
import io.github.rexstarbsv.simplysats.core.vm.CoinsViewModel
import io.github.rexstarbsv.simplysats.core.vm.PrintViewModel
import io.github.rexstarbsv.simplysats.print.startPrint
import io.github.rexstarbsv.simplysats.core.data.UnlockResult
import io.github.rexstarbsv.simplysats.core.vm.ChangeLevelViewModel
import io.github.rexstarbsv.simplysats.core.vm.MoveBannerViewModel
import io.github.rexstarbsv.simplysats.core.vm.BackupExportViewModel
import io.github.rexstarbsv.simplysats.core.vm.BackupOpenViewModel
import io.github.rexstarbsv.simplysats.core.vm.BackupViewModel
import io.github.rexstarbsv.simplysats.core.vm.EraseViewModel
import io.github.rexstarbsv.simplysats.core.vm.HistoryViewModel
import io.github.rexstarbsv.simplysats.core.vm.MoreRow
import io.github.rexstarbsv.simplysats.core.vm.MoreViewModel
import io.github.rexstarbsv.simplysats.app.SpendOutcomes
import io.github.rexstarbsv.simplysats.app.SpendOutcomesReport
import io.github.rexstarbsv.simplysats.core.vm.ScanRoute
import io.github.rexstarbsv.simplysats.core.vm.ScanRouter
import io.github.rexstarbsv.simplysats.core.vm.SendOutcome
import io.github.rexstarbsv.simplysats.core.vm.SendPhase
import io.github.rexstarbsv.simplysats.core.vm.SendViewModel
import io.github.rexstarbsv.simplysats.core.vm.SetupStep
import io.github.rexstarbsv.simplysats.core.vm.leavesSetup
import io.github.rexstarbsv.simplysats.core.vm.ImportViewModel
import io.github.rexstarbsv.simplysats.core.vm.SweepViewModel
import io.github.rexstarbsv.simplysats.core.vm.XpubViewModel

/** The screens, with what every screen shares: the non-Tor banner, the "Go online?" question and the Tor-starting panel. */
@Composable
fun AppRoot(holder: AppSession, onExit: () -> Unit, onFingerprint: () -> Unit = {}) {
    val net = holder.net
    val ns = net.observe()
    val withoutTor = ns.withoutTor
    val mode = ns.mode
    val prompt = ns.prompt
    val tor by holder.tor.collectAsState()
    val torProblem by holder.torProblem.collectAsState()
    val route = holder.nav.observe().last()
    val openChecker: ((CheckerPrefill) -> Unit)? = if (route != Route.InkanChecker && holder.canOpenChecker()) ({ p -> holder.openChecker(p) }) else null
    val networkReturns = rememberNetworkReturns()
    val torShown = rememberTimedNotice(torProblem != null, torProblem, returns = networkReturns)
    CompositionLocalProvider(LocalPickerGuard provides holder.picker, LocalHapticsOn provides holder.settings.observe().haptics, LocalFiat provides holder.settings.fiat, LocalCheckerOpener provides openChecker, LocalTorProblem provides (if (torShown) torProblem else null), LocalTorProblemRaw provides torProblem, LocalNetworkReturns provides networkReturns) {
      SealHost(locked = route == Route.Unlock) {
        val copy = holder.services.copy
        val copyBanner = !copy.clear && route != Route.Boot
        Column(Modifier.fillMaxSize()) {
            if (copyBanner) { if (copy.refuses) CopyGuardBanner(copy) else CopyNoticeBanner() }
            Column(Modifier.weight(1f).then(if (copyBanner) Modifier.consumeWindowInsets(WindowInsets.statusBars) else Modifier)) {
                if (withoutTor) NonTorBanner({ net.setWithoutTor(false) })
                val inner = if (withoutTor) Modifier.consumeWindowInsets(WindowInsets.statusBars) else Modifier
                Box(Modifier.weight(1f).then(inner)) {
                    val torPanel = mode == NetworkMode.ONLINE_TOR && tor == TorStatus.STARTING && route != Route.Boot && route != Route.Unlock
                    Box(Modifier.fillMaxSize().then(if (torPanel) Modifier.clearAndSetSemantics {}.focusProperties { canFocus = false } else Modifier)) {
                        Screens(holder, onExit, onFingerprint)
                    }
                    if (torPanel) TorStartingPanel(onStayOffline = { net.goOffline() })
                    AddressCopiedNotice(Modifier.align(Alignment.BottomCenter))
                }
            }
        }
      }
    }
    if (route != Route.Unlock && route != Route.Boot) prompt?.let { GoOnlineDialog(it.viaTor, onYes = { net.accept() }, onNo = { net.decline() }) }
}

/**
 * After a fresh-words change of level: the new level 3 wallet is paired, so the old wallet's Send opens with the new
 * wallet's receive address and everything that can be sent. The usual review and the usual unlock follow.
 */
private fun offerMove(holder: AppSession) {
    val services = holder.services
    val offer = holder.move.offer(services) ?: return
    services.wallets.select(offer.fromId)
    holder.home.refresh()
    val vm = holder.scoped(Route.Send, "send") { SendViewModel(services, holder.settings, SpendOutcomesReport) }
    vm.setInput(offer.address)
    vm.sendMax()
    holder.nav.navigate(Route.Send)
}

@Composable
private fun Screens(holder: AppSession, onExit: () -> Unit, onFingerprint: () -> Unit) {
    val stack = holder.nav.observe()
    val route = stack.last()
    val context = LocalContext.current
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
    val services = holder.services
    val nav = holder.nav
    val copy: (String) -> Unit = { AddressClipboard.copy(context, it, CopyKind.PRIVATE) }
    val copyAddress: (String) -> Unit = { AddressClipboard.copy(context, it) }
    val sheetTexts = rememberSheetTexts()
    SideEffect { holder.sheetTexts = { sheetTexts } }
    SideEffect {
        services.autoNote = { txid, kind, part, total ->
            val base = context.getString(when (kind) {
                io.github.rexstarbsv.simplysats.core.vm.NoteKind.IMPORT -> R.string.note_from_import
                io.github.rexstarbsv.simplysats.core.vm.NoteKind.IMPORT_ELECTRUM -> R.string.note_from_electrum
                io.github.rexstarbsv.simplysats.core.vm.NoteKind.IMPORT_ELECTRUM_OLD -> R.string.note_from_electrum_old
                io.github.rexstarbsv.simplysats.core.vm.NoteKind.PAPER -> R.string.note_from_paper
            })
            holder.addressBook.addNoteIfAbsent(txid, if (part > 0) context.getString(R.string.note_part, base, part, total) else base)
        }
    }

    LaunchedEffect(stack) { holder.prune(stack) }

    val erasePhrase = stringResource(R.string.erase_phrase)
    BackHandler {
        when (route) {
            Route.Boot, Route.Home, Route.Unlock -> onExit()
            Route.Setup -> if (!holder.setup.back()) {
                holder.abandonSetup()
                if (!nav.back()) onExit()
            }
            Route.Send -> {
                val vm = holder.scoped(route, "send") { SendViewModel(services, holder.settings, SpendOutcomesReport) }
                if (vm.state.phase != SendPhase.EDIT) vm.cancel() else nav.back()
            }
            Route.Erase -> {
                val vm = holder.scoped(route, "erase") { EraseViewModel(services, erasePhrase) }
                SealShare.clearAll(context)
                if (vm.state.keysLeft.isNotEmpty()) vm.finish() else nav.back()
            }
            Route.ChangeLevel -> if (!holder.scoped(route, "changelevel") { ChangeLevelViewModel(services) }.back()) nav.back()
            else -> nav.back()
        }
    }

    // said before anything is typed: the phone holds the most wallets it takes
    var limitNotice by remember { mutableStateOf(false) }
    if (limitNotice) AlertDialog(
        onDismissRequest = { limitNotice = false },
        text = { androidx.compose.material3.Text(stringResource(R.string.error_wallet_limit)) },
        confirmButton = { QuietButton(stringResource(R.string.close), { limitNotice = false }) },
    )
    val settings = holder.settings.observe()
    when (route) {
        Route.Boot -> {
            val animate = rememberAnimationsOn()
            LaunchedEffect(Unit) {
                // errors show at once; a good start waits until the animation has played, unless animations are off
                val began = System.nanoTime()
                val hold = if (animate) (StartupTimeline.TOTAL * 1000).toLong() else 0L
                // the check opens every wallet: off the main thread, so the animation plays; one at a time, and a
                // rotation that restarts this effect joins it (checkOnce) instead of counting a second start
                val ok = coroutineScope {
                    val check = async(Dispatchers.IO) { holder.boot.checkOnce() }
                    val line = launch {
                        delay(hold + OPENING_LINE_AFTER_MS - (System.nanoTime() - began) / 1_000_000)
                        if (check.isActive) holder.boot.showOpening()
                    }
                    check.await().also { line.cancel() }
                }
                if (ok) {
                    delay(hold - (System.nanoTime() - began) / 1_000_000)
                    // every start is offline: Tor is not started here, so there is nothing to wait for
                    holder.boot.proceed()
                }
            }
            BootScreen(holder, animate)
        }
        Route.Unlock -> UnlockScreen(holder.lockScreen, onFingerprint)
        Route.Setup -> {
            val st = holder.setup.observe()
            if (st.leavesSetup) {
                LaunchedEffect(Unit) {
                    val toImport = st.thenImport
                    holder.home.refresh()
                    nav.replaceAll(Route.Home)
                    holder.setup.abandon()
                    if (toImport) nav.navigate(Route.ImportCash) else offerMove(holder)
                }
            }
            SetupScreen(holder.setup, holder.picker, canLeave = stack.size > 1) {
                if (!holder.setup.back()) {
                    holder.abandonSetup()
                    nav.back()
                }
            }
        }
        Route.Home -> {
            val homeNet = holder.net.observe()
            LaunchedEffect(homeNet.mode, homeNet.singleSource) { holder.home.refresh(); holder.home.loadFigures() }
            LaunchedEffect(Unit) { if (holder.printReminderDue) nav.navigate(Route.Print) }
            LaunchedEffect(Unit) { holder.syncIfOnline() }
            // a file restore that was stopped halfway (the app was left, the lock came): said until the person closes it
            var noteClosed by remember { mutableStateOf(0) }
            val halfway = remember(noteClosed) { holder.setup.interrupted }
            halfway?.let { n ->
                AlertDialog(
                    onDismissRequest = { holder.setup.clearInterrupted(); noteClosed++ },
                    text = {
                        DialogColumn {
                            Text(if (n.saved >= n.total) stringResource(R.string.setup_file_interrupted_all) else stringResource(R.string.setup_file_interrupted, n.saved, n.total))
                        }
                    },
                    confirmButton = { QuietButton(stringResource(R.string.close), { holder.setup.clearInterrupted(); noteClosed++ }) },
                )
            }
            HomeScreen(
                holder.home, holder.settings,
                onHistory = { nav.navigate(Route.History) },
                onSend = { nav.navigate(Route.Send) },
                onMore = { nav.navigate(Route.More) },
                onAddWallet = { holder.abandonSetup(); nav.navigate(Route.Setup) },
                onCopy = copyAddress,
                onSync = holder::refreshNow,
                onScanned = { text ->
                    val router = ScanRouter(
                        { holder.scoped(Route.Send, "send") { SendViewModel(services, holder.settings, SpendOutcomesReport) } },
                        { holder.scoped(Route.Sweep, "sweep") { SweepViewModel(services) } },
                        services.sweepNet.chain.addressVersion,
                    )
                    when (val r = router.route(text)) {
                        ScanRoute.ToSend -> { nav.navigate(Route.Send); null }
                        ScanRoute.ToSweep -> { nav.navigate(Route.Sweep); null }
                        is ScanRoute.Rejected -> r.why
                    }
                },
                onReleaseHeld = {
                    services.wallets.currentId()?.let { services.ledger.releaseHeld(it) }
                    holder.home.refresh()
                },
                onEraseMoved = { nav.navigate(Route.Erase) },
                onFinishMove = { secret ->
                    val moved = services.wallets.current()
                    val r = if (moved == null) UnlockResult.Wrong else MoveBannerViewModel(services).finish(moved, secret)
                    holder.home.refresh()
                    r
                },
                onCancelMove = { secret ->
                    val moved = services.wallets.current()
                    val r = if (moved == null) UnlockResult.Wrong else MoveBannerViewModel(services).cancel(moved, secret)
                    holder.home.refresh()
                    r
                },
            )
        }
        Route.History -> {
            val vm = holder.scoped(route, "history") { HistoryViewModel(services, holder.settings) }
            HistoryScreen(vm, { nav.back() }, copy, holder.addressBook)
        }
        Route.Send -> {
            val vm = holder.scoped(route, "send") { SendViewModel(services, holder.settings, SpendOutcomesReport) }
            val st = vm.observe()
            val walletId = services.wallets.currentId().orEmpty()
            val toHistory: () -> Unit = {
                SpendOutcomes.acknowledge(walletId)
                holder.home.refresh()
                nav.popToHome()
                nav.navigate(Route.History)
            }
            LaunchedEffect(st.phase) {
                // a level 2 spend stays on its page: it says the words were typed here and offers a new wallet
                if (st.phase == SendPhase.DONE && st.outcome == SendOutcome.SENT && st.level != io.github.rexstarbsv.simplysats.core.model.ColdLevel.TWO) toHistory()
            }
            val newWallet: () -> Unit = { holder.abandonSetup(); nav.popToHome(); nav.navigate(Route.Setup) }
            SendScreen(vm, walletId, toHistory, newWallet, holder.addressBook) { if (vm.state.phase != SendPhase.EDIT) vm.cancel() else nav.back() }
        }
        Route.More -> {
            val vm = holder.scoped(route, "more") { MoreViewModel(services) }
            MoreScreen(vm, version, { nav.back() }) { row ->
                when (row) {
                    MoreRow.BACKUP -> nav.navigate(Route.Backup)
                    MoreRow.PRINT -> nav.navigate(Route.Print)
                    MoreRow.BACKUP_FILE -> nav.navigate(Route.BackupFile)
                    MoreRow.TEST_BACKUP -> nav.navigate(Route.TestBackup)
                    MoreRow.ADDRESSES -> nav.navigate(Route.Addresses)
                    MoreRow.ADDRESS_BOOK -> nav.navigate(Route.AddressBook)
                    MoreRow.COINS -> nav.navigate(Route.Coins)
                    MoreRow.XPUB -> nav.navigate(Route.Xpub)
                    MoreRow.SWEEP -> nav.navigate(Route.Sweep)
                    MoreRow.IMPORT -> nav.navigate(Route.ImportCash)
                    MoreRow.INKAN_CHECKER -> nav.navigate(Route.InkanChecker)
                    MoreRow.SWITCH_WALLET -> { nav.popToHome(); holder.home.openPicker() }
                    MoreRow.ADD_WALLET -> { holder.abandonSetup(); nav.popToHome(); nav.navigate(Route.Setup) }
                    MoreRow.GUIDE -> nav.navigate(Route.Guide)
                    MoreRow.HELP -> nav.navigate(Route.Help)
                    MoreRow.DISCLAIMER -> nav.navigate(Route.Disclaimer)
                    MoreRow.NETWORK -> nav.navigate(Route.Network)
                    MoreRow.SIGNER -> nav.navigate(Route.Signer)
                    MoreRow.CHANGE_LEVEL -> nav.navigate(Route.ChangeLevel)
                    MoreRow.ABOUT -> nav.navigate(Route.About)
                    MoreRow.ERASE -> nav.navigate(Route.Erase)
                }
            }
        }
        Route.Backup -> {
            val pdf = holder.scoped(route, "pdf") { PrintViewModel(services) { holder.sheetTexts() }.standardPdfSaver(defaultPaper()) }
            BackupScreen(holder.scoped(route, "backup") { BackupViewModel(services) }, { nav.back() }, { nav.navigate(Route.Print) }) { SaveAsPdf(pdf, holder.picker) }
        }
        Route.Print -> {
            val pdf = holder.scoped(route, "pdf") { PrintViewModel(services) { holder.sheetTexts() }.standardPdfSaver(defaultPaper()) }
            val printVm = holder.scoped(route, "print") { PrintViewModel(services) { holder.sheetTexts() } }
            LaunchedEffect(Unit) { if (holder.printReminderDue) { holder.printReminderDue = false; printVm.showReminder() } }
            PrintScreen(printVm, holder.printJob, { nav.back() }) { SaveAsPdf(pdf, holder.picker) }
        }
        Route.BackupFile -> BackupFileScreen(holder.scoped(route, "backupfile") { BackupExportViewModel(services, defaultPaper = defaultPaper(), sheetTexts = { holder.sheetTexts() }, addressBook = holder.addressBookStore, txNotes = holder.txNoteStore, frozen = holder.frozenStore, freshness = holder.backupFreshness, freshnessBackground = { w -> Thread { w() }.apply { isDaemon = true }.start() }) }, holder.picker) { nav.back() }
        Route.TestBackup ->
            TestBackupScreen(holder.scoped(route, "testbackup") { BackupOpenViewModel(services, keepRecords = false) }, holder.picker) { nav.back() }
        Route.Addresses -> {
            val vm = holder.scoped(route, "addresses") { AddressesViewModel(services) }
            AddressesScreen(vm, settings.unit, { nav.back() }) { nav.navigate(Route.Address(it.chain, it.index)) }
        }
        Route.AddressBook -> AddressBookScreen(holder.addressBook) { nav.back() }
        Route.Coins -> {
            val vm = holder.scoped(route, "coins") { CoinsViewModel(services, holder.settings, holder.frozenCoins) }
            CoinsScreen(vm) { nav.back() }
        }
        is Route.Address -> {
            val entry = remember(route) { AddressesViewModel(services).entry(route.chain, route.index) }
            val printer = remember(route) { PrintViewModel(services) { holder.sheetTexts() } }
            val job = stringResource(R.string.print_job_receive)
            val pdf = entry?.let { e -> holder.scoped(route, "pdf") { printer.receivePdfSaver(e, defaultPaper()) } }
            AddressScreen(entry, { nav.back() }, copyAddress, {
                entry?.let { e ->
                    holder.printJob.tryStart(secret = false) {
                        startPrint(context, job, printer.receiveJob(e)) { holder.printJob.finish() }
                        true
                    }
                }
            }) { pdf?.let { SaveAsPdf(it, holder.picker, receiveCard = true) } }
        }
        Route.Xpub -> XpubScreen(holder.scoped(route, "xpub") { XpubViewModel(services) }, { nav.back() }, copy)
        Route.Sweep -> {
            val vm = holder.scoped(route, "sweep") { SweepViewModel(services) }
            SweepScreen(vm, settings.unit, { nav.back() }) { nav.back() }
        }
        Route.ImportCash -> {
            val vm = holder.scoped(route, "importcash") { ImportViewModel(services) }
            ImportScreen(vm, settings.unit, holder.net.observe().mode == NetworkMode.OFFLINE, { nav.back() }) { nav.back() }
        }
        Route.InkanChecker -> {
            InkanCheckerScreen(holder.checker()) { nav.back() }
        }
        Route.Guide -> GuideScreen { nav.back() }
        Route.Help -> HelpScreen({ nav.back() }, onHome = { nav.popToHome() })
        Route.Disclaimer -> DisclaimerScreen { nav.back() }
        Route.About -> AboutScreen(version, { nav.back() }, services.copy, { nav.navigate(Route.Help) })
        Route.Network -> {
            val ns = holder.net.observe()
            var kept by remember { mutableStateOf(0) }
            // decided once, on entering the page, and never again while it is open: typing must not move the field under the finger
            val (bridgeFirst, attention) = remember {
                val b = bridgeBusy(holder.bridge.state)
                val sv = serversBusy(holder.servers.state)
                (b && !sv) to (b || sv)
            }
            NetworkScreen(
                routeName(services.wallets.route()), ns.mode, ns.withoutTor,
                onGoOnline = { holder.net.goOnline() }, onGoOffline = { holder.net.goOffline() },
                onSetWithoutTor = { holder.net.setWithoutTor(it) }, onBack = { nav.back() },
                onRetry = { services.wallets.retryRoute() },
                bridge = { BridgeSection(holder.bridge) },
                servers = { ServersSection(holder.servers) },
                bridgeFirst = bridgeFirst,
                attention = attention,
                choicesReset = kept >= 0 && holder.net.choicesReset,
                onKeepChoices = { holder.net.keepChoices(); kept++ },
            )
        }
        Route.Signer -> SignerScreen { nav.back() }
        Route.ChangeLevel -> {
            val vm = holder.scoped(route, "changelevel") { ChangeLevelViewModel(services) }
            ChangeLevelScreen(
                vm,
                onFresh = { if (services.wallets.walletRoom() <= 0) limitNotice = true else { holder.abandonSetup(); holder.move.begin(services.wallets.currentId()); nav.popToHome(); nav.navigate(Route.Setup) } },
                onDone = { holder.home.refresh(); nav.back() },
                onBack = { nav.back() },
            )
        }
        Route.Erase -> {
            val phrase = stringResource(R.string.erase_phrase)
            val vm = holder.scoped(route, "erase") { EraseViewModel(services, phrase) }
            val erased = vm.observe().erased
            LaunchedEffect(erased) {
                if (erased) {
                    SealShare.clearAll(context)
                    holder.home.refresh()
                    holder.abandonSetup()
                    holder.setup.clearInterrupted()
                    nav.replaceAll(holder.policy.landing())
                }
            }
            EraseScreen(vm, services.wallets.current()) { nav.back() }
        }
    }
}

/** How long after the start-up animation a check that is still running says what it is doing. */
private const val OPENING_LINE_AFTER_MS = 1000L
