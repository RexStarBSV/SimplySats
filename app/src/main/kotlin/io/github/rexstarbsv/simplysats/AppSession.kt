// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import io.github.rexstarbsv.simplysats.core.backup.PickerGuard
import io.github.rexstarbsv.simplysats.core.backup.PrintGuard
import io.github.rexstarbsv.simplysats.core.check.CheckerPrefill
import io.github.rexstarbsv.simplysats.core.data.current
import io.github.rexstarbsv.simplysats.core.print.PrintStamp
import io.github.rexstarbsv.simplysats.core.vm.InkanCheckerViewModel
import io.github.rexstarbsv.simplysats.core.bridge.BridgeProbe
import io.github.rexstarbsv.simplysats.core.bridge.BridgeWhy
import io.github.rexstarbsv.simplysats.core.electrum.ServerCheckResult
import io.github.rexstarbsv.simplysats.core.electrum.ServerWhy
import io.github.rexstarbsv.simplysats.core.model.AddressBookStore
import io.github.rexstarbsv.simplysats.core.model.FiatRateStore
import io.github.rexstarbsv.simplysats.core.model.BackupFreshnessStore
import io.github.rexstarbsv.simplysats.core.model.FeeRateStore
import io.github.rexstarbsv.simplysats.core.model.MemoryBackupFreshnessStore
import io.github.rexstarbsv.simplysats.core.model.FrozenCoinsStore
import io.github.rexstarbsv.simplysats.core.model.MemoryAddressBookStore
import io.github.rexstarbsv.simplysats.core.model.MemoryFeeRateStore
import io.github.rexstarbsv.simplysats.core.model.MemoryFrozenCoinsStore
import io.github.rexstarbsv.simplysats.core.model.MemoryTxNoteStore
import io.github.rexstarbsv.simplysats.core.model.TxNoteStore
import io.github.rexstarbsv.simplysats.core.model.AnyAmountStore
import io.github.rexstarbsv.simplysats.core.model.HapticsStore
import io.github.rexstarbsv.simplysats.core.model.IdleTimeoutStore
import io.github.rexstarbsv.simplysats.core.model.MemoryIdleTimeoutStore
import io.github.rexstarbsv.simplysats.app.ScreenGuard
import io.github.rexstarbsv.simplysats.core.lock.IdleLock
import io.github.rexstarbsv.simplysats.core.vm.Busy
import io.github.rexstarbsv.simplysats.core.model.MemoryAnyAmountStore
import io.github.rexstarbsv.simplysats.core.model.LanguageStore
import io.github.rexstarbsv.simplysats.core.model.MemoryFiatRateStore
import io.github.rexstarbsv.simplysats.core.model.MemoryHapticsStore
import io.github.rexstarbsv.simplysats.core.model.MemoryLanguageStore
import io.github.rexstarbsv.simplysats.core.net.NetworkSettings
import io.github.rexstarbsv.simplysats.core.print.SheetTexts
import io.github.rexstarbsv.simplysats.core.vm.AddressBookViewModel
import io.github.rexstarbsv.simplysats.core.vm.FrozenCoinsViewModel
import io.github.rexstarbsv.simplysats.core.vm.BridgeViewModel
import io.github.rexstarbsv.simplysats.core.vm.ServersViewModel
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.vm.Wipeable
import io.github.rexstarbsv.simplysats.core.nav.AccessPolicy
import io.github.rexstarbsv.simplysats.core.nav.Navigator
import io.github.rexstarbsv.simplysats.core.nav.Route
import io.github.rexstarbsv.simplysats.core.tor.TorProblem
import io.github.rexstarbsv.simplysats.core.tor.TorStatus
import io.github.rexstarbsv.simplysats.core.vm.BootViewModel
import io.github.rexstarbsv.simplysats.core.vm.FreshMove
import io.github.rexstarbsv.simplysats.core.vm.HomeViewModel
import io.github.rexstarbsv.simplysats.core.vm.LockScreenViewModel
import io.github.rexstarbsv.simplysats.core.vm.SettingsViewModel
import io.github.rexstarbsv.simplysats.core.vm.SetupViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The screens' state over one set of [Services]. The app builds it over the real vault ([AppHolder]); the debug
 * gallery builds its own over fakes. Nothing here knows which.
 */
class AppSession(
    val services: Services,
    /** Where Tor is. The app passes the real service's state; the gallery's fakes have a route that is always up. */
    val tor: StateFlow<TorStatus> = MutableStateFlow(TorStatus.READY),
    /** Where the Language choice is kept: the app's preferences, or memory for the gallery and the tests. */
    languages: LanguageStore = MemoryLanguageStore(),
    /** Where the user's own fiat rate is kept: sealed in the vault, or memory for the gallery and the tests. */
    fiat: FiatRateStore = MemoryFiatRateStore(),
    /** Why the Tor start failed, when it did and the phone can tell; null otherwise. */
    val torProblem: StateFlow<TorProblem?> = MutableStateFlow(null),
    /** Where the vibration on/off choice is kept: the app's preferences, or memory for the gallery and the tests. */
    haptics: HapticsStore = MemoryHapticsStore(),
    /** Where the address book and the transaction notes are kept: sealed in the vault, or memory for the gallery and the tests. */
    val addressBookStore: AddressBookStore = MemoryAddressBookStore(),
    val txNoteStore: TxNoteStore = MemoryTxNoteStore(),
    /** Where the frozen coins are kept: sealed per wallet in the vault, or memory for the gallery and the tests. */
    val frozenStore: FrozenCoinsStore = MemoryFrozenCoinsStore(),
    /** Where the app-wide default fee choice is kept: the app's preferences, or memory for the gallery and the tests. */
    feeRate: FeeRateStore = MemoryFeeRateStore(),
    /** Where the last-backup marker is kept: the app's preferences, or memory for the gallery and the tests. */
    val backupFreshness: BackupFreshnessStore = MemoryBackupFreshnessStore(),
    /** Where the "Receive any amount" choice is kept: the app's preferences, or memory for the gallery and the tests. */
    anyAmount: AnyAmountStore = MemoryAnyAmountStore(),
    /** Where the idle lock time is kept: the app's preferences, or memory for the gallery and the tests. */
    idleStore: IdleTimeoutStore = MemoryIdleTimeoutStore(),
    /** Where the theme choice is kept: the app's preferences, or memory for the gallery and the tests. */
    themeStore: io.github.rexstarbsv.simplysats.core.model.ThemeStore = io.github.rexstarbsv.simplysats.core.model.MemoryThemeStore(),
    /** A clock that only moves forward, for the idle timer. */
    idleClock: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    val policy = AccessPolicy(services.wallets, services.lock)
    val nav = Navigator(policy)
    val settings = SettingsViewModel(services, languages, fiat, haptics, feeRate, anyAmount, idleStore, themeStore)

    /** The texts of the printed sheet and the PDF in the language of the screen (see the paper rule); the screens keep it current. */
    var sheetTexts: () -> SheetTexts = { SheetTexts.ENGLISH }
    val addressBook = AddressBookViewModel(addressBookStore, txNoteStore)
    /** Freeze and unfreeze coins, per wallet. The screen that drives it is slice 2; the store and the spend-time exclusion are live now. */
    val frozenCoins = FrozenCoinsViewModel(frozenStore)
    val setup = SetupViewModel(services, addressBookStore, txNoteStore, frozenStore)
    val boot = BootViewModel(services, nav, policy)
    val lockScreen = LockScreenViewModel(services, nav, policy, background = { work -> Thread { work() }.apply { isDaemon = true }.start() }) { secret ->
        // opening the sealed rate costs one more key derivation: off the screen's thread, and dropped if the app locks first
        Thread { settings.fiat.unlockWith(secret) }.apply { isDaemon = true }.start()
    }
    private val homeLazy = lazy { HomeViewModel(services, settings) }
    val home by homeLazy

    /** "Add your own relay bridge" on the Network screen. The app sets the real one; the gallery's fakes keep this inert one. */
    var bridge: BridgeViewModel = BridgeViewModel(NetworkSettings()) { BridgeProbe.Failed(BridgeWhy.NO_ROUTE) }

    /** "Minimum independent sources" and "Your own servers" on the Network screen; inert here until the app sets the real one. */
    var servers: ServersViewModel = ServersViewModel(NetworkSettings()) { ServerCheckResult.Failed(ServerWhy.NO_ROUTE) }

    /**
     * "Change cold level" to fresh words: the wallet whose coins move to the new level 3 wallet once it is paired. Never
     * saved; cleared when Setup is left without finishing ([abandonSetup]) and when the app locks.
     */
    val move = FreshMove()

    /** Setup is left without being finished: what it held, and any pending fresh-words move, is dropped. */
    fun abandonSetup(leftScreen: Boolean = false) {
        move.clear()
        setup.abandon(leftScreen)
    }

    /** Asks for one scan pass of the current wallet (the app runs it off the main thread); the gallery's fakes have none. */
    var syncRequest: () -> Unit = {}

    /** Online or not, the non-Tor switch and the "Go online?" question. Owned here, never saved. */
    val net get() = services.net

    /** The user asked for a refresh: offline, they are asked to go online first and the pass runs after they agree. */
    fun refreshNow() {
        if (net.ensure(::refreshNow)) syncRequest()
    }

    /** A pass that nobody asked for (the screen opened): only when already online, never a question. */
    fun syncIfOnline() {
        if (net.mode.online) syncRequest()
    }

    /** Whether a send, a broadcast or a backup write is running on a screen: the idle lock waits until it ends. */
    fun busy(): Boolean = scoped.values.any { (it as? Busy)?.busy == true } || setup.state.saving

    /** The idle timer. Reset by a real touch or key press only, never by what is drawn on the screen. */
    val idle = IdleLock(idleClock, { settings.state.idleTimeout.millis }, ::busy, { ScreenGuard.idleHeld })

    /** Called about once a second while the app is in front: locks it when it has sat unlocked and untouched for the chosen time. */
    fun idleTick() {
        val lock = services.lock
        val unlocked = lock.isSet && lock.isUnlocked && nav.top != Route.Boot
        if (idle.tick(unlocked)) {
            onBackground()
            if (!services.lock.isUnlocked) idle.input()
        }
    }

    /** Whatever is held in memory only for spending (the coin selection secrets) is wiped here, when the app locks. */
    var onLock: () -> Unit = {}

    private val scoped = HashMap<Pair<Route, String>, Any>()

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> scoped(route: Route, name: String, create: () -> T): T =
        scoped.getOrPut(route to name, create) as T

    /** The Inkan Checker's state, kept while its screen is on the stack. */
    fun checker(): InkanCheckerViewModel = scoped(Route.InkanChecker, "inkanchecker") {
        InkanCheckerViewModel { services.wallets.current()?.let { PrintStamp.forWallet(it.seal, it.hasPassphrase) } }
    }

    /** Whether a seal screen may offer to open the checker: not during setup or unlock, where the route is closed, nor while a second wallet is being set up or a level is being changed. */
    fun canOpenChecker(): Boolean = nav.allows(Route.InkanChecker) && checkerMayLeave(nav.top)

    /** Opens the Inkan Checker filled in with [p]. False, and nothing filled in, when the checker is closed. */
    fun openChecker(p: CheckerPrefill): Boolean {
        if (!canOpenChecker()) return false
        checker().prefill(p)
        return nav.navigate(Route.InkanChecker)
    }

    fun prune(stack: List<Route>) {
        scoped.entries.filter { it.key.first !in stack }.forEach { (it.value as? Wipeable)?.wipe() }
        scoped.keys.retainAll { it.first in stack }
    }

    /** Held while the system file picker is open. Never longer than [PickerGuard.MAX_MS]. */
    val picker = PickerGuard(System::currentTimeMillis)

    /** Held while the system print dialog is open. Never longer than [PrintGuard.MAX_MS]. */
    val printJob = PrintGuard(System::currentTimeMillis)

    /** A secret print outlived its guard and the app locked: the reminder to destroy the test prints is still owed. */
    var printReminderDue = false

    /** The screen is back. If the picker or a print dialog was left open for too long the app locks now, as it would have. */
    fun onForeground() {
        if (picker.expired() || printJob.expired()) onBackground()
    }

    /**
     * The phone's screen went off. The picker and print guards only say that another app's window on top is not leaving;
     * a phone that goes dark is, so they end here and the app locks.
     */
    fun onScreenOff() {
        picker.end()
        printJob.cut()
        onBackground()
    }

    /**
     * The app left the screen: let go of anything shown or typed, words included, in every state (also on a first run,
     * where no lock exists yet and the first wallet's words may be on screen), then lock the screen when a lock is set.
     */
    fun onBackground() {
        // the system file picker is another app on top of this one: for a short while that is not leaving
        if (picker.holding() || printJob.holding()) return
        if (homeLazy.isInitialized()) home.stopFigures()
        printJob.expire()
        if (printJob.takeReminder()) printReminderDue = true
        picker.end()
        net.dismissPrompt()
        scoped.values.forEach { (it as? Wipeable)?.wipe() }
        scoped.clear()
        io.github.rexstarbsv.simplysats.core.print.QrFalseFinder.clear()
        setup.wipe()
        abandonSetup(leftScreen = true)
        val lock = services.lock
        if (!lock.isSet || nav.top == Route.Boot) return
        lock.relock()
        settings.fiat.lock()
        onLock()
        lockScreen.locked()
        nav.replaceAll(Route.Unlock)
    }
}

/** Setup and Change level keep words in memory and a screen that holds the screen on; leaving them for the checker would end both. */
internal fun checkerMayLeave(top: Route): Boolean = top != Route.Setup && top != Route.ChangeLevel
