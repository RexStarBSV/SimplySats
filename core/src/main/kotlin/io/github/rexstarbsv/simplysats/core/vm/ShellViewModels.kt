// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vm

import io.github.rexstarbsv.simplysats.core.data.LedgerStatus
import io.github.rexstarbsv.simplysats.core.signer.Level3
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.data.StorageProblem
import io.github.rexstarbsv.simplysats.core.data.UnlockResult
import io.github.rexstarbsv.simplysats.core.data.UnreadableKind
import io.github.rexstarbsv.simplysats.core.data.UnreadableWallet
import io.github.rexstarbsv.simplysats.core.data.current
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.lock.LockRules
import io.github.rexstarbsv.simplysats.core.lock.SessionLock
import io.github.rexstarbsv.simplysats.core.model.AddressEntry
import io.github.rexstarbsv.simplysats.core.model.AmountUnit
import io.github.rexstarbsv.simplysats.core.model.FeeRate
import io.github.rexstarbsv.simplysats.core.model.FeeRateStore
import io.github.rexstarbsv.simplysats.core.model.MemoryFeeRateStore
import io.github.rexstarbsv.simplysats.core.model.Amounts
import io.github.rexstarbsv.simplysats.core.model.Balance
import io.github.rexstarbsv.simplysats.core.model.FiatLine
import io.github.rexstarbsv.simplysats.core.model.FiatRateStore
import io.github.rexstarbsv.simplysats.core.model.GapStatus
import io.github.rexstarbsv.simplysats.core.model.LanguageChoice
import io.github.rexstarbsv.simplysats.core.model.AnyAmountStore
import io.github.rexstarbsv.simplysats.core.model.HapticsStore
import io.github.rexstarbsv.simplysats.core.model.IdleTimeout
import io.github.rexstarbsv.simplysats.core.model.IdleTimeoutStore
import io.github.rexstarbsv.simplysats.core.model.MemoryIdleTimeoutStore
import io.github.rexstarbsv.simplysats.core.model.MemoryAnyAmountStore
import io.github.rexstarbsv.simplysats.core.model.LanguageStore
import io.github.rexstarbsv.simplysats.core.model.MemoryFiatRateStore
import io.github.rexstarbsv.simplysats.core.model.MemoryHapticsStore
import io.github.rexstarbsv.simplysats.core.model.MemoryLanguageStore
import io.github.rexstarbsv.simplysats.core.model.PaymentInput
import io.github.rexstarbsv.simplysats.core.model.Protection
import io.github.rexstarbsv.simplysats.core.model.RouteState
import io.github.rexstarbsv.simplysats.core.model.StartFailureCause
import io.github.rexstarbsv.simplysats.core.model.StartResult
import io.github.rexstarbsv.simplysats.core.model.ThemeMode
import io.github.rexstarbsv.simplysats.core.model.WalletInfo
import io.github.rexstarbsv.simplysats.core.net.NetworkMode
import io.github.rexstarbsv.simplysats.core.nav.AccessPolicy
import io.github.rexstarbsv.simplysats.core.nav.Navigator
import io.github.rexstarbsv.simplysats.core.nav.Route
import io.github.rexstarbsv.simplysats.core.tor.TorStatus
import io.github.rexstarbsv.simplysats.core.vault.Vault
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/** [torStarting] is the panel for a private route that is still coming up: a message, not an error. */
data class BootState(
    val failed: StartFailureCause? = null,
    val torStarting: Boolean = false,
    /** With [StartFailureCause.DATA_DAMAGED]: what cannot be opened, and so may be erased to restore from the words. */
    val unreadable: UnreadableKind = UnreadableKind.NONE,
    val eraseError: UnlockError? = null,
    val waitSeconds: Int = 0,
    /** A full reset could not delete the app's shared keys: said once, with a way on. */
    val sharedKeysLeft: Boolean = false,
    /** How far the start check has got through the wallets; [openingTotal] is 0 until it knows. */
    val openingDone: Int = 0,
    val openingTotal: Int = 0,
    /** The screen asks for the quiet "Opening your wallets" line when the check outlasts the animation. */
    val showOpening: Boolean = false,
)

class BootViewModel(private val s: Services, private val nav: Navigator, private val policy: AccessPolicy) :
    Store<BootState>(BootState()) {
    fun start() {
        if (check()) proceed()
    }

    /** The person read that a shared key could not be deleted, and goes on. */
    fun continueAfterReset() {
        update { it.copy(sharedKeysLeft = false) }
        nav.replaceAll(policy.landing())
    }

    private val flight = Any()
    private var inFlight: java.util.concurrent.FutureTask<Boolean>? = null
    private var finished: Boolean? = null

    /**
     * Looks at the stored data. False, with the cause shown on the boot panel, when the app cannot start. Safe off the main
     * thread. Never two at once: a call made while a check runs waits for that check's answer, and [checkOnce] after a
     * finished check answers the same without looking again (a rotation must not count as a second start).
     */
    fun check(): Boolean = run(force = true)

    /** As [check], but a check that already finished and has not been left by [proceed] is not repeated. */
    fun checkOnce(): Boolean = run(force = false)

    private fun run(force: Boolean): Boolean {
        val task: java.util.concurrent.FutureTask<Boolean>
        var mine = false
        synchronized(flight) {
            if (force) finished = null
            finished?.let { return it }
            val running = inFlight
            if (running != null) task = running
            else {
                task = java.util.concurrent.FutureTask { doCheck() }
                inFlight = task
                mine = true
            }
        }
        if (mine) {
            task.run()
            synchronized(flight) {
                inFlight = null
                if (!task.isCancelled) runCatching { task.get() }.getOrNull()?.let { finished = it }
            }
        }
        try {
            return task.get()
        } catch (e: java.util.concurrent.ExecutionException) {
            throw e.cause ?: e
        }
    }

    /** The screen's call when the check has outlasted the animation: from here the opening line may show. */
    fun showOpening() = update { it.copy(showOpening = true) }

    private fun doCheck(): Boolean {
        update { it.copy(openingDone = 0, openingTotal = 0, showOpening = false) }
        s.wallets.startProgress { done, total -> update { it.copy(openingDone = done, openingTotal = total) } }
        try {
            return when (val r = s.wallets.start()) {
                is StartResult.Failed -> {
                    update { it.copy(failed = r.cause, unreadable = if (r.cause == StartFailureCause.DATA_DAMAGED) s.wallets.unreadable() else UnreadableKind.NONE, eraseError = null) }
                    false
                }
                StartResult.FirstRun, StartResult.Ready -> { update { it.copy(failed = null, unreadable = UnreadableKind.NONE, eraseError = null) }; true }
            }
        } finally {
            s.wallets.startProgress(null)
        }
    }

    /**
     * Erases what cannot be opened, after the user confirmed in words, so the wallets can be restored from the paper.
     * A lost lock needs no secret (none can be checked); damaged wallets under a lock that reads need the typed one.
     * A vault that reads fine is refused, so this is never a way round the PIN.
     */
    fun eraseUnreadable(secret: String?) {
        when (val r = s.wallets.eraseUnreadable(secret)) {
            UnlockResult.Ok -> if (check()) proceed()
            UnlockResult.Wrong -> update { it.copy(eraseError = UnlockError.WRONG) }
            is UnlockResult.Throttled -> update { it.copy(eraseError = UnlockError.THROTTLED, waitSeconds = r.waitSeconds) }
            is UnlockResult.CannotOpen -> update { it.copy(eraseError = UnlockError.STORAGE) }
            UnlockResult.NotVerified -> update { it.copy(eraseError = UnlockError.STORAGE) }
        }
    }

    /** Shows or clears the "private route is starting" panel. */
    fun torStarting(on: Boolean) = update { it.copy(torStarting = on, failed = if (on) null else it.failed) }

    /**
     * The panel follows the real Tor: shown while it starts, gone once it is ready or has given up. A Tor that
     * could not start is not a boot failure: the wallet opens with no route and says so in its footer.
     */
    fun torStatus(status: TorStatus) = torStarting(status == TorStatus.STARTING)

    /** Leaves the boot panel for the first screen. The app holds it until the start-up animation has played. */
    fun proceed() {
        synchronized(flight) { finished = null }
        if (s.wallets.takeResetKeysLeft()) update { it.copy(sharedKeysLeft = true) } else nav.replaceAll(policy.landing())
    }
}

enum class ProtectionError { WRONG, THROTTLED, UNAVAILABLE }

enum class LockScreenError { WRONG, THROTTLED, FINGERPRINT_OFF, STORAGE }

data class LockScreenState(
    val error: LockScreenError? = null,
    val waitSeconds: Int = 0,
    val fingerprintOffered: Boolean = false,
    /** Set with [LockScreenError.STORAGE]: why the stored data cannot be opened. It is never a wrong PIN. */
    val problem: StorageProblem? = null,
    /**
     * The typed PIN or password was right but is shorter than the lock rule (a lock made by an older version). The screen
     * asks for a new one before going on; the wallet data is untouched.
     */
    val mustChange: Boolean = false,
    val changeError: SetupError? = null,
    /** The new PIN or password is being set: a second press does nothing until this ends. */
    val changing: Boolean = false,
    /** The secret was accepted and the wallets are being opened: no further secret is taken until this ends. */
    val opening: Boolean = false,
)

/** The lock screen. A typed PIN or password always opens it; the fingerprint only where [AppLock.fingerprintUsable]. */
class LockScreenViewModel(
    private val s: Services,
    private val nav: Navigator,
    private val policy: AccessPolicy,
    /** Runs the opening of the wallets after a fingerprint, away from the thread that got the answer. Inline by default. */
    private val background: (() -> Unit) -> Unit = { it() },
    /** Told the typed secret once it was accepted, so the sealed fiat rate can be opened. Never kept. */
    private val onSecretAccepted: (String) -> Unit = {},
) : Store<LockScreenState>(LockScreenState(fingerprintOffered = s.lock.fingerprintUsable)) {
    val kind get() = s.lock.kind

    private var pendingOld: String? = null

    /** Bumped whenever the app locks again; work that began before that must not open the app when it ends. */
    private val generation = java.util.concurrent.atomic.AtomicInteger()

    /**
     * Run when the screen shows. A change form that is waiting stays (a rotation must not drop it), and so does the old
     * secret held for it.
     */
    fun refresh() = update { it.copy(fingerprintOffered = s.lock.fingerprintUsable) }

    /** The app locked again (it left the screen). An unfinished change is dropped, the old secret forgotten, and work still running is cancelled. */
    fun locked() {
        generation.incrementAndGet()
        pendingOld = null
        update { LockScreenState(fingerprintOffered = s.lock.fingerprintUsable) }
    }

    /** Opens the app unless it locked again while the work ran; then the lock is shut once more. */
    private fun openIf(started: Int, mine: Int) {
        if (generation.get() != started) return relockUnlessNewer(mine)
        update { it.copy(opening = true) }
        warm()
        // a lock that came while the wallets were being opened wins
        if (generation.get() != started) return relockUnlessNewer(mine)
        open()
    }

    /**
     * An opening that ends after the app locked shuts the lock again, unless the user has meanwhile been accepted anew
     * ([mine] is the count of acceptances when this opening began): that newer session is not this one's to close.
     */
    private fun relockUnlessNewer(mine: Int) {
        if (s.lock.acceptances == mine) {
            s.lock.relock()
            update { it.copy(opening = false) }
        }
    }

    /**
     * The new PIN or password asked for after an unlock with a secret shorter than the rule. On success the app opens as
     * usual under the new secret; the old one stops working. Nothing else is touched.
     */
    fun submitChange(kind: LockKind, new: String, confirm: String) {
        if (state.changing) return
        val old = pendingOld ?: return
        val started = generation.get()
        LockRules.check(kind, new)?.let { return update { st -> st.copy(changeError = it.toSetupError()) } }
        if (new != confirm) return update { it.copy(changeError = SetupError.PASSWORD_MISMATCH) }
        update { it.copy(changing = true, changeError = null) }
        val r = try { s.lock.change(old, kind, new) } finally { update { it.copy(changing = false) } }
        when (r) {
            is VaultOutcome.Done -> {
                pendingOld = null
                val mine = s.lock.acceptances
                if (generation.get() == started) onSecretAccepted(new)
                openIf(started, mine)
            }
            is VaultOutcome.Invalid -> update { it.copy(changeError = r.error.toSetupError()) }
            is VaultOutcome.Throttled -> update { it.copy(changeError = SetupError.LOCK_THROTTLED, waitSeconds = r.waitSeconds) }
            else -> update { it.copy(changeError = SetupError.SAVE_FAILED) }
        }
    }

    /** Leaves the change undone: the app locks again, and the old PIN or password keeps working only to get back here. */
    fun cancelChange() {
        s.lock.relock()
        locked()
    }

    fun submit(secret: String) {
        if (state.opening) return
        val started = generation.get()
        when (val r = s.lock.verify(secret)) {
            UnlockResult.Ok -> when {
                generation.get() != started -> relockUnlessNewer(s.lock.acceptances)
                s.lock.mustChange -> {
                    // the old secret is kept in memory only until the change is made or cancelled
                    pendingOld = secret
                    update { it.copy(error = null, mustChange = true, changeError = null, fingerprintOffered = false) }
                }
                else -> { val mine = s.lock.acceptances; onSecretAccepted(secret); openIf(started, mine) }
            }
            UnlockResult.Wrong -> update { it.copy(error = LockScreenError.WRONG, fingerprintOffered = s.lock.fingerprintUsable) }
            is UnlockResult.Throttled -> update { it.copy(error = LockScreenError.THROTTLED, waitSeconds = r.waitSeconds) }
            is UnlockResult.CannotOpen -> update { it.copy(error = LockScreenError.STORAGE, problem = r.problem) }
            UnlockResult.NotVerified -> update { it.copy(error = LockScreenError.STORAGE) }
        }
    }

    /** A lost lock is offered for erase only after it was seen on two separate starts ([UnreadableKind.LOCK_RETRY] before). */
    val unreadableKind: UnreadableKind get() = s.wallets.unreadable()

    /** After the user confirmed in words. A lost lock needs no secret. Leaves for the start screen when it worked. */
    fun eraseUnreadable() {
        if (s.wallets.eraseUnreadable(null) == UnlockResult.Ok) {
            update { LockScreenState() }
            nav.replaceAll(Route.Boot)
        }
    }

    /** The phone's fingerprint check passed. Refused unless the fingerprint may be used now. */
    fun fingerprintPassed() {
        if (state.opening) return
        val started = generation.get()
        if (s.lock.fingerprintAccepted()) { val mine = s.lock.acceptances; background { openIf(started, mine) } } else update { it.copy(error = LockScreenError.FINGERPRINT_OFF, fingerprintOffered = false) }
    }

    /** A fingerprint try failed. After the fifth, the fingerprint is off until the PIN or password is typed. */
    fun fingerprintFailed() {
        val off = s.lock.fingerprintRejected()
        update { it.copy(fingerprintOffered = !off && s.lock.fingerprintUsable, error = if (off) LockScreenError.FINGERPRINT_OFF else it.error) }
    }

    /** The phone cannot use the fingerprint key any more (a new fingerprint was enrolled, say): the same as five failed tries. */
    fun fingerprintUnavailable() {
        repeat(SessionLock.MAX_FINGERPRINT_FAILS) { fingerprintFailed() }
    }

    /**
     * Reads the wallet that Home shows, so that Home finds its figures in memory. The others are read after Home is on
     * screen ([HomeViewModel.loadFigures]); the unlock does not wait for them, whatever their number.
     */
    private fun warm() {
        runCatching {
            s.wallets.wallets()
            s.wallets.currentId()?.let { s.wallets.balance(it) }
        }
    }

    private fun open() {
        update { LockScreenState(fingerprintOffered = s.lock.fingerprintUsable) }
        nav.replaceAll(policy.landing())
    }
}

data class SettingsState(
    val unit: AmountUnit = AmountUnit.BSV,
    val protection: Protection = Protection.PASSWORD,
    val theme: ThemeMode = ThemeMode.DARK,
    val language: LanguageChoice = LanguageChoice.SYSTEM,
    val haptics: Boolean = true,
    /** How long the app may sit unlocked without a touch or key press before it locks itself. */
    val idleTimeout: IdleTimeout = IdleTimeout.DEFAULT,
    /** The "Receive any amount" box of the request window; remembered between requests. */
    val anyAmount: Boolean = false,
    /** The app-wide default network fee rate; a payment may override it for itself only. */
    val feeRate: FeeRate = FeeRate.DEFAULT,
    val protectionError: ProtectionError? = null,
    val waitSeconds: Int = 0,
)

class SettingsViewModel(
    private val s: Services,
    /** Where the Language choice is kept; it is read at the start, so a restart shows the stored choice. */
    private val languages: LanguageStore = MemoryLanguageStore(),
    /** Where the user's own fiat rate is kept; nothing is fetched. */
    fiatStore: FiatRateStore = MemoryFiatRateStore(),
    /** Where the vibration on/off choice is kept. */
    private val hapticsStore: HapticsStore = MemoryHapticsStore(),
    /** Where the app-wide default fee choice is kept. */
    private val feeRateStore: FeeRateStore = MemoryFeeRateStore(),
    /** Where the "Receive any amount" choice is kept. */
    private val anyAmountStore: AnyAmountStore = MemoryAnyAmountStore(),
    /** Where the idle lock time is kept. */
    private val idleStore: IdleTimeoutStore = MemoryIdleTimeoutStore(),
    /** Where the theme choice is kept; Dark when nothing was chosen. */
    private val themeStore: io.github.rexstarbsv.simplysats.core.model.ThemeStore = io.github.rexstarbsv.simplysats.core.model.MemoryThemeStore(),
) : Store<SettingsState>(
    SettingsState(
        protection = if (s.lock.fingerprintOn) Protection.PASSWORD_FINGERPRINT else Protection.PASSWORD,
        language = languages.load(),
        haptics = hapticsStore.load(),
        feeRate = feeRateStore.load(),
        anyAmount = anyAmountStore.load(),
        idleTimeout = idleStore.load(),
        theme = themeStore.load(),
    ),
) {
    /** The user's own fiat rate: typed here, shown beside amounts, dated the day it was entered. */
    val fiat = FiatViewModel(fiatStore) { Instant.ofEpochMilli(s.clock()).atZone(ZoneId.systemDefault()).toLocalDate() }

    /** The PIN or password is always set: there is no "off". Fingerprint is offered only where the phone has secure hardware. */
    val protectionChoices: List<Protection>
        get() = if (s.lock.hasSecureHardware) listOf(Protection.PASSWORD, Protection.PASSWORD_FINGERPRINT)
        else listOf(Protection.PASSWORD)

    fun setUnit(u: AmountUnit) = update { it.copy(unit = u) }
    fun setTheme(t: ThemeMode) {
        themeStore.save(t)
        update { it.copy(theme = t) }
    }
    fun setFeeRate(r: FeeRate) {
        feeRateStore.save(r)
        update { it.copy(feeRate = r) }
    }
    fun setHaptics(on: Boolean) {
        hapticsStore.save(on)
        update { it.copy(haptics = on) }
    }
    fun setIdleTimeout(t: IdleTimeout) {
        idleStore.save(t)
        update { it.copy(idleTimeout = t) }
    }
    fun setAnyAmount(on: Boolean) {
        anyAmountStore.save(on)
        update { it.copy(anyAmount = on) }
    }
    fun setLanguage(l: LanguageChoice) {
        languages.save(l)
        update { it.copy(language = l) }
    }

    /** Turning the fingerprint add-on on or off needs the typed PIN or password. */
    fun setProtection(p: Protection, secret: String) {
        if (p !in protectionChoices) return
        when (val r = s.lock.setFingerprint(secret, p == Protection.PASSWORD_FINGERPRINT)) {
            is VaultOutcome.Done -> update { it.copy(protection = p, protectionError = null) }
            VaultOutcome.WrongSecret -> update { it.copy(protectionError = ProtectionError.WRONG) }
            is VaultOutcome.Throttled -> update { it.copy(protectionError = ProtectionError.THROTTLED, waitSeconds = r.waitSeconds) }
            else -> update { it.copy(protectionError = ProtectionError.UNAVAILABLE) }
        }
    }
}

/** A wallet's line in the wallet list. */
sealed interface WalletFigure {
    data class Known(val sats: Long, val line: FiatLine) : WalletFigure
    data object Unavailable : WalletFigure
}

data class HomeState(
    /** Counts the wallets whose figure was read in the background, so that an open list redraws. */
    val figuresTick: Int = 0,
    /** The proven balance of each wallet that has been read (null: its history cannot be read now). A wallet not in the map is still loading. */
    val figures: Map<String, Long?> = emptyMap(),
    val wallets: List<WalletInfo> = emptyList(),
    val current: WalletInfo? = null,
    /** The scan's figures; null when the wallet's saved history cannot be read now (see [historyUnavailable]). */
    val balance: Balance? = Balance(0, 0),
    val hidden: Boolean = false,
    val address: AddressEntry? = null,
    val route: RouteState = RouteState.NONE,
    /** Online or not, and by which route. Offline is the state at every start. */
    val network: NetworkMode = NetworkMode.OFFLINE,
    /** The minimum of independent sources is 1: Home shows the "Single source" badge. */
    val singleSource: Boolean = false,
    val syncing: Boolean = false,
    val menuOpen: Boolean = false,
    val pickerOpen: Boolean = false,
    val actionsOpen: Boolean = false,
    val requestOpen: Boolean = false,
    val presentOpen: Boolean = false,
    val requestSats: Long? = null,
    val requestText: String = "",
    /** A request with no amount is showing ("Receive any amount"): the plain address code under "Pay me". */
    val requestAny: Boolean = false,
    val requestComma: Boolean = false,
    /** Why the typed request amount was not taken, or why Done refused it. */
    val requestProblem: io.github.rexstarbsv.simplysats.core.model.AmountProblem? = null,
    val guardBlocked: Boolean = false,
    /** The gap guard's numbers for the address on screen: the warning at 15, the stop at 20, the "may be used" note. */
    val gap: GapStatus? = null,
    /** The addresses given out and not yet proven paid, listed when "New address" stops. */
    val outstanding: List<AddressEntry> = emptyList(),
    /** What the last scan says besides the figures (cannot verify, check the clock, ...). */
    val ledger: LedgerStatus? = null,
    /** Wallets that cannot be opened on this phone. They are listed, never hidden. */
    val damaged: List<UnreadableWallet> = emptyList(),
    val damagedOpen: Boolean = false,
    val damagedError: UnlockError? = null,
    val damagedProblem: StorageProblem? = null,
    val damagedWait: Int = 0,
    /** The camera of the press-and-hold scan strip is open. */
    val scanOpen: Boolean = false,
    /** What the last scan was not (said plainly), until the user closes the note. */
    val scanRejected: ScanReject? = null,
    /** A wallet picked in the picker that waits for the typed PIN or password before it becomes current. */
    val pickId: String? = null,
    val pickError: UnlockError? = null,
    val pickWait: Int = 0,
    val pickProblem: StorageProblem? = null,
    /** Go online was refused because the saved network choices cannot be read now. */
    val goOnlineRefused: Boolean = false,
    /** With [goOnlineRefused]: the saved server choices were reset, so Servers must be opened and saved first. */
    val goOnlineReset: Boolean = false,
) {
    /** A request is showing, with an amount or as "Pay me" with none. */
    val requesting: Boolean get() = requestSats != null || requestAny

    /** The saved history cannot be read: no figure is shown or computed from it, and receiving waits too. */
    val historyUnavailable: Boolean get() = balance == null

    /** The banner of a wallet whose coins are moving to a fresh level 3 wallet. */
    val moveBanner: MoveBannerState get() = moveBannerState(current, balance, ledger)

    /** The app chose not to connect: balance and addresses come from the stored state. */
    val isOffline: Boolean get() = network == NetworkMode.OFFLINE

    /** Online but with no route (Tor gave up, or is not up). */
    val offline: Boolean get() = network.online && route == RouteState.NONE
}

class HomeViewModel(private val s: Services, private val settings: SettingsViewModel) : Store<HomeState>(HomeState()) {
    init { refresh() }

    private val figureGen = java.util.concurrent.atomic.AtomicInteger()
    private var figureThread: Thread? = null
    private var figureThreadGen = -1

    /** Whether a wallet's figure has been read into [HomeState.figures]. A row whose figure has not says it is loading; it never shows 0. */
    fun walletLoaded(id: String): Boolean = id in state.figures || id == s.wallets.currentId()

    /**
     * Reads the saved history of every wallet whose figure is not loaded yet, one at a time on a thread of its own, with
     * the Keystore root asked once per small group. Each wallet that is done refreshes the list. [stopFigures] ends it
     * (the app locked or left the screen); the read in progress finishes, nothing more is started. A wallet whose
     * history cannot be read now counts as loaded: its row says unavailable, and it is asked again by the Retry of the
     * screen or by the next read of that wallet, not by this loop. Never runs on the calling thread.
     */
    fun loadFigures(all: Boolean = false) {
        val gen = figureGen.get()
        synchronized(this) {
            if (figureThread?.isAlive == true && figureThreadGen == gen) return
            figureThreadGen = gen
            figureThread = Thread { runFigures(gen, all) }.apply { isDaemon = true; start() }
        }
    }

    /** Stops the background reading of the other wallets' figures. */
    fun stopFigures() { figureGen.incrementAndGet() }

    private companion object { const val FIGURE_GROUP = 8 }

    private fun runFigures(gen: Int, all: Boolean) {
        try {
            // a few wallets per batch, so the Keystore root is held only a short while
            for (group in s.wallets.wallets().filter { all || it.id !in state.figures }.chunked(FIGURE_GROUP)) {
                if (figureGen.get() != gen) return
                s.wallets.batched {
                    for (w in group) {
                        if (figureGen.get() != gen) return@batched
                        // one wallet that cannot be read leaves its row unavailable and the loop goes on
                        val proven = try { s.wallets.balance(w.id)?.proven } catch (e: Exception) { null }
                        update { it.copy(figures = it.figures + (w.id to proven), figuresTick = it.figuresTick + 1) }
                    }
                }
            }
        } catch (e: Exception) {
            // a read that fails leaves its wallet as it was; the list shows it as unavailable
        }
    }

    /** The fiat figure beside the balance, at the user's own rate; null with no rate. */
    fun fiatBalance(locale: Locale): FiatLine? = state.balance?.let { settings.fiat.line(it.proven, locale) }

    /**
     * The proven balance of a wallet in the wallet list, shown only beside its fiat figure; null when its history cannot be
     * read now, and also while it has not been read yet ([walletLoaded] tells which). The wallet Home shows is read live
     * (it was opened at unlock); every other wallet comes from what the background loader put in the state, so asking
     * never opens a saved history and is safe from a screen.
     */
    fun walletProven(id: String): Long? =
        if (id == s.wallets.currentId()) s.wallets.balance(id)?.proven else state.figures[id]

    /** The fiat figure beside a wallet's balance in the wallet list; null with no rate, while the balance is hidden, and when the history cannot be read. */
    fun fiatWallet(id: String, locale: Locale): FiatLine? =
        if (state.hidden || settings.fiat.state.rate == null) null else walletProven(id)?.let { settings.fiat.line(it, locale) }

    /** A wallet's line in the wallet list: the balance beside its figure, [WalletFigure.Unavailable] when the history cannot be read, null for nothing. */
    fun walletFigure(id: String, locale: Locale): WalletFigure? {
        if (state.hidden) return null
        val sats = walletProven(id) ?: return WalletFigure.Unavailable
        return fiatWallet(id, locale)?.let { WalletFigure.Known(sats, it) }
    }

    /** The fiat figure beside the amount a request asks for; null with no rate or no amount. */
    fun fiatRequest(locale: Locale): FiatLine? = state.requestSats?.let { settings.fiat.line(it, locale) }

    /** Only the scan's status, for the progress line to move while a pass runs: cheap, reads memory. */
    fun refreshLedger() {
        val w = state.current?.takeIf { it.backupPassed } ?: return
        update { it.copy(ledger = s.ledger.status(w.id)) }
    }

    /** The progress line's clock tick: takes the scan's status while a pass runs (or has just ended); true while one runs. Idle ticks change nothing. */
    fun refreshLedgerIfActive(): Boolean {
        val w = state.current?.takeIf { it.backupPassed } ?: return false
        val status = s.ledger.status(w.id)
        if (status.running || state.ledger?.running == true) update { it.copy(ledger = status) }
        return status.running
    }

    /** The user accepts that coins the last pass listed and did not read are left out (their amount was on the screen). */
    fun acknowledgeUnread() { state.current?.let { s.ledger.acknowledgeUnread(it.id) }; refreshLedger() }

    /** "Check again" on Home: the restore check of this wallet runs once more (the caller then starts a pass). */
    fun checkAgain() { state.current?.let { s.addresses.checkAgain(it.id) } }

    /** "Cancel" on the progress line: the pass stops incomplete, blames nobody, loses nothing proven. */
    fun cancelScan() { state.current?.let { s.ledger.cancel(it.id) } }

    /** What the progress line shows now. */
    fun scanUi(nowMillis: Long): ScanUi = scanUi(state.ledger, nowMillis)

    fun refresh() {
        val w = s.wallets.current()
        val bal = if (w == null) Balance(0, 0) else s.wallets.balance(w.id)
        update {
            it.copy(
                wallets = s.wallets.wallets(),
                current = w,
                balance = bal,
                figures = if (w == null) it.figures else it.figures + (w.id to bal?.proven),
                address = w?.let { x -> s.addresses.receiveAddress(x.id) },
                gap = w?.takeIf { x -> x.backupPassed }?.let { x -> s.addresses.gap(x.id) },
                outstanding = w?.takeIf { x -> x.backupPassed }?.let { x -> s.addresses.gap(x.id).takeIf { g -> g.stopped }?.let { s.addresses.outstanding(x.id) } }.orEmpty(),
                ledger = w?.takeIf { x -> x.backupPassed }?.let { x -> s.ledger.status(x.id) },
                route = s.wallets.route(),
                network = s.net.mode,
                singleSource = s.net.state.singleSource,
                damaged = s.wallets.damaged(),
            )
        }
    }

    /** Retry after "Balance unavailable": the saved history is asked again at once, and the screen takes what it finds. */
    fun retryHistory() {
        state.current?.let { s.ledger.retryHistory(it.id) }
        refresh()
    }

    fun openDamaged() = update { it.copy(damagedOpen = true, damagedError = null, damagedProblem = null) }
    fun closeDamaged() = update { it.copy(damagedOpen = false, damagedError = null, damagedProblem = null) }

    /** Removes one wallet that cannot be opened. Takes the typed PIN or password, like every erase. */
    fun eraseDamaged(id: String, secret: String) {
        when (val r = s.wallets.eraseDamaged(id, secret)) {
            UnlockResult.Ok -> { update { it.copy(damagedError = null, damagedProblem = null) }; refresh() }
            UnlockResult.Wrong -> update { it.copy(damagedError = UnlockError.WRONG) }
            is UnlockResult.Throttled -> update { it.copy(damagedError = UnlockError.THROTTLED, damagedWait = r.waitSeconds) }
            is UnlockResult.CannotOpen -> {
                update { it.copy(damagedError = UnlockError.STORAGE, damagedProblem = r.problem) }
                // the list was read again: a wallet that opens is no longer in it
                if (r.problem == StorageProblem.CHANGED_NOW) refresh()
            }
            UnlockResult.NotVerified -> update { it.copy(damagedError = UnlockError.STORAGE) }
        }
    }

    val qrPayload: String?
        get() = state.address?.let { PaymentInput.buildUri(it.address, state.requestSats) }

    fun toggleHidden() = update { it.copy(hidden = !it.hidden) }
    fun openMenu() = update { it.copy(menuOpen = true) }
    fun closeMenu() = update { it.copy(menuOpen = false) }
    fun openPicker() { update { it.copy(pickerOpen = true) }; loadFigures(all = true) }
    fun closePicker() = update { it.copy(pickerOpen = false) }
    fun openScan() = update { it.copy(scanOpen = true, scanRejected = null) }
    fun closeScan() = update { it.copy(scanOpen = false) }
    fun showScanRejected(why: ScanReject?) = update { it.copy(scanOpen = false, scanRejected = why) }
    fun dismissScanRejected() = update { it.copy(scanRejected = null) }

    fun openActions() { if (!state.historyUnavailable) update { it.copy(actionsOpen = true) } }
    fun closeActions() = update { it.copy(actionsOpen = false) }
    fun openRequest() { if (!state.historyUnavailable) update { it.copy(actionsOpen = false, requestOpen = true) } }
    fun clearRequest() = update { it.copy(requestOpen = false, presentOpen = false, requestSats = null, requestText = "", requestComma = false, requestProblem = null, requestAny = false) }
    fun closeRequest() = update { it.copy(requestOpen = false) }
    // Done on the request dialog: go straight to the full-screen payer view when an amount is set, so the
    // requester cannot leave the amount sitting on Home (balance, seals, route all visible) by forgetting to open it.
    fun confirmRequest() {
        val any = settings.state.anyAmount
        update {
            if (any) it.copy(requestOpen = false, presentOpen = true, requestAny = true, requestSats = null, requestText = "", requestComma = false, requestProblem = null)
            else if (it.requestSats != null) it.copy(requestOpen = false, presentOpen = true, requestProblem = null)
            else if (it.requestText.isNotBlank()) it.copy(requestProblem = io.github.rexstarbsv.simplysats.core.model.AmountProblem.NOT_AN_AMOUNT)
            else it.copy(requestOpen = false)
        }
    }

    /** The "Receive any amount" box: ticked clears the amount; unticked brings the amount field back. The choice is remembered. */
    fun setAnyAmount(on: Boolean) {
        settings.setAnyAmount(on)
        update { it.copy(requestAny = false, requestSats = null, requestText = "", requestComma = false, requestProblem = null) }
    }
    // The full-screen "show to payer" view: the amount and the QR only, no balance, name, seal or route.
    fun openPresent() { if (state.requesting) update { it.copy(requestOpen = false, presentOpen = true) } }
    fun closePresent() = update { it.copy(presentOpen = false) }

    /** The unit the request text was typed in; when the menu's unit changes, the text is converted to it exactly, or cleared. */
    private var requestUnit: AmountUnit? = null

    fun unitChanged(unit: AmountUnit) {
        val was = requestUnit
        requestUnit = unit
        if (was == null || was == unit || state.requestText.isEmpty()) return
        val sats = state.requestSats
        update {
            if (sats != null) it.copy(requestText = Amounts.formatPlain(sats, unit), requestComma = false, requestProblem = null)
            else it.copy(requestText = "", requestSats = null, requestComma = false, requestProblem = null)
        }
    }

    fun setRequestText(text: String) {
        requestUnit = settings.state.unit
        val edit = io.github.rexstarbsv.simplysats.core.model.AmountInput.edit(state.requestText, text, settings.state.unit)
        val sats = Amounts.parse(edit.text, settings.state.unit)
        update { it.copy(requestText = edit.text, requestComma = Amounts.hasComma(edit.text), requestProblem = edit.problem, requestSats = sats?.takeIf { v -> v > 0 }) }
    }

    /** A tap in the picker: the current wallet closes the picker, another one asks the typed PIN or password first. */
    fun selectWallet(id: String) {
        if (id == s.wallets.currentId()) return update { it.copy(pickerOpen = false, pickId = null, pickError = null) }
        update { it.copy(pickId = id, pickError = null) }
    }

    fun cancelPick() = update { it.copy(pickId = null, pickError = null) }

    fun confirmPick(secret: String) {
        val id = state.pickId ?: return
        when (val r = s.wallets.selectChecked(id, secret)) {
            UnlockResult.Ok -> {
                update { it.copy(pickerOpen = false, pickId = null, pickError = null, requestSats = null, requestText = "", requestComma = false, requestProblem = null, requestAny = false, requestOpen = false, presentOpen = false) }
                refresh()
            }
            is UnlockResult.Throttled -> update { it.copy(pickError = UnlockError.THROTTLED, pickWait = r.waitSeconds) }
            is UnlockResult.CannotOpen -> update { it.copy(pickError = UnlockError.STORAGE, pickProblem = r.problem) }
            UnlockResult.NotVerified -> update { it.copy(pickError = UnlockError.STORAGE) }
            UnlockResult.Wrong -> update { it.copy(pickError = UnlockError.WRONG) }
        }
    }

    fun newAddress() {
        val w = state.current ?: return
        if (state.historyUnavailable) return update { it.copy(actionsOpen = false) }
        val next = s.addresses.nextAddress(w.id)
        update { it.copy(actionsOpen = false, guardBlocked = next == null) }
        refresh()
    }

    fun dismissGuard() = update { it.copy(guardBlocked = false) }

    /** Opens the list of outstanding addresses (also what "New address" shows when it stops). */
    fun showGuard() { if (!state.historyUnavailable) update { it.copy(guardBlocked = true) } }

    fun setSyncing(on: Boolean) = update { it.copy(syncing = on) }

    fun retry() {
        noRoute.restart()
        s.wallets.retryRoute()
        refresh()
    }

    private val noRoute = io.github.rexstarbsv.simplysats.core.net.NoRouteWindow()

    /** Called about once a second by Home: after no route for the whole window the app returns to Offline with Go online. */
    fun tickNoRoute(nowMs: Long) {
        if (state.syncing) return
        val live = s.net.mode.online && s.wallets.route() == io.github.rexstarbsv.simplysats.core.model.RouteState.NONE
        if (noRoute.tick(live, nowMs)) goOffline()
    }

    /** The Go online control. Needs no question: the control is the question. */
    fun goOnline() {
        val refused = !s.net.goOnline()
        update { it.copy(goOnlineRefused = refused, goOnlineReset = refused && s.net.choicesReset) }
        refresh()
    }

    fun goOffline() {
        s.net.goOffline()
        refresh()
    }
}

enum class MoreRow { SWITCH_WALLET, ADD_WALLET, BACKUP, PRINT, BACKUP_FILE, TEST_BACKUP, ADDRESSES, ADDRESS_BOOK, COINS, XPUB, SWEEP, IMPORT, INKAN_CHECKER, GUIDE, HELP, DISCLAIMER, NETWORK, SIGNER, CHANGE_LEVEL, ABOUT, ERASE }

data class MoreState(
    val title: String = "",
    val renaming: Boolean = false,
    val renameError: UnlockError? = null,
    val renameWait: Int = 0,
    val renameProblem: StorageProblem? = null,
)

class MoreViewModel(private val s: Services) : Store<MoreState>(MoreState(s.wallets.current()?.title.orEmpty())) {
    fun rows(): List<MoreRow> {
        val level3 = Level3.enabled && s.wallets.current()?.level?.number == 3
        return buildList {
            add(MoreRow.SWITCH_WALLET); add(MoreRow.ADD_WALLET)
            add(MoreRow.BACKUP); add(MoreRow.PRINT); add(MoreRow.BACKUP_FILE); add(MoreRow.TEST_BACKUP); add(MoreRow.ADDRESSES); add(MoreRow.ADDRESS_BOOK); add(MoreRow.COINS); add(MoreRow.XPUB); add(MoreRow.SWEEP); add(MoreRow.IMPORT); add(MoreRow.INKAN_CHECKER)
            add(MoreRow.GUIDE); add(MoreRow.HELP); add(MoreRow.DISCLAIMER); add(MoreRow.NETWORK)
            if (level3) add(MoreRow.SIGNER)
            if (ChangeLevelViewModel(s).available()) add(MoreRow.CHANGE_LEVEL)
            add(MoreRow.ABOUT); add(MoreRow.ERASE)
        }
    }

    fun startRename() = update { it.copy(renaming = true) }
    fun cancelRename() = update { it.copy(renaming = false, renameError = null) }

    fun rename(title: String, secret: String) {
        val id = s.wallets.currentId() ?: return
        when (val r = s.wallets.renameChecked(id, title, secret)) {
            UnlockResult.Ok -> update { it.copy(title = s.wallets.current()?.title.orEmpty(), renaming = false, renameError = null) }
            is UnlockResult.Throttled -> update { it.copy(renameError = UnlockError.THROTTLED, renameWait = r.waitSeconds) }
            is UnlockResult.CannotOpen -> update { it.copy(renameError = UnlockError.STORAGE, renameProblem = r.problem) }
            UnlockResult.NotVerified -> update { it.copy(renameError = UnlockError.STORAGE) }
            UnlockResult.Wrong -> update { it.copy(renameError = UnlockError.WRONG) }
        }
    }
}

enum class EraseError { PHRASE, PASSWORD, THROTTLED, STORAGE }

data class EraseState(
    val phrase: String = "",
    val password: String = "",
    val error: EraseError? = null,
    val waitSeconds: Int = 0,
    val erased: Boolean = false,
    val problem: StorageProblem? = null,
    /** Keys the erase could not delete. The wallet's files are gone; these are named so the person can retry. */
    val keysLeft: List<Vault.KeyRole> = emptyList(),
) {
    override fun toString(): String = "EraseState(error=$error, erased=$erased, keysLeft=${keysLeft.size})"
}

/** Erase needs the typed phrase and the typed PIN or password, always. The fingerprint is never enough. */
class EraseViewModel(private val s: Services, val expectedPhrase: String) : Store<EraseState>(EraseState()), Wipeable {
    val needsPassword: Boolean get() = true

    fun setPhrase(t: String) = update { it.copy(phrase = t, error = null) }
    fun setPassword(t: String) = update { it.copy(password = t, error = null) }

    fun confirm() {
        val st = state
        if (st.phrase.trim() != expectedPhrase) return update { it.copy(error = EraseError.PHRASE, password = "") }
        val id = s.wallets.currentId() ?: return
        when (val r = s.wallets.erase(id, st.password)) {
            UnlockResult.Ok -> {
                io.github.rexstarbsv.simplysats.core.print.QrFalseFinder.clear()
                val left = s.wallets.undeletedKeys()
                update { it.copy(erased = left.isEmpty(), keysLeft = left, password = "") }
            }
            UnlockResult.Wrong -> update { it.copy(error = EraseError.PASSWORD, password = "") }
            is UnlockResult.Throttled -> update { it.copy(error = EraseError.THROTTLED, waitSeconds = r.waitSeconds, password = "") }
            is UnlockResult.CannotOpen -> update { it.copy(error = EraseError.STORAGE, problem = r.problem, password = "") }
            UnlockResult.NotVerified -> update { it.copy(error = EraseError.STORAGE, password = "") }
        }
    }

    /** Tries again only the keys still left. The screen is left when none is. */
    fun retryKeys() {
        val left = s.wallets.retryKeyDeletes()
        if (left.isEmpty()) s.wallets.forgetUndeletedKeys()
        update { it.copy(erased = left.isEmpty(), keysLeft = left) }
    }

    /** The person leaves with some keys still in the phone's secure storage. */
    fun finish() {
        s.wallets.forgetUndeletedKeys()
        update { it.copy(erased = true, keysLeft = emptyList()) }
    }

    /** The screen went off or the app left: what was typed goes. An erase already done, and the keys it left, are kept. */
    override fun wipe() = update { it.copy(phrase = "", password = "", error = null) }
}
