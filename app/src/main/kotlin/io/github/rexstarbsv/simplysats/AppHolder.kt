// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import android.app.Application
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import io.github.rexstarbsv.simplysats.app.AndroidAppLock
import io.github.rexstarbsv.simplysats.app.AndroidBackupFreshnessStore
import io.github.rexstarbsv.simplysats.app.AndroidAnyAmountStore
import io.github.rexstarbsv.simplysats.app.AndroidFeeRateStore
import io.github.rexstarbsv.simplysats.app.AndroidHapticsStore
import io.github.rexstarbsv.simplysats.app.AndroidIdleTimeoutStore
import io.github.rexstarbsv.simplysats.app.AndroidLanguageStore
import io.github.rexstarbsv.simplysats.app.AndroidKeystoreKeys
import io.github.rexstarbsv.simplysats.app.AndroidRadioGuard
import io.github.rexstarbsv.simplysats.app.FileVaultFiles
import io.github.rexstarbsv.simplysats.app.FingerprintGate
import io.github.rexstarbsv.simplysats.app.readCopyVerdict
import io.github.rexstarbsv.simplysats.app.TorService
import io.github.rexstarbsv.simplysats.app.TorService.Companion.toStatus
import io.github.rexstarbsv.simplysats.app.UnlockThrottle
import io.github.rexstarbsv.simplysats.core.Bip32
import io.github.rexstarbsv.simplysats.core.Broadcaster
import io.github.rexstarbsv.simplysats.app.WalletLog
import io.github.rexstarbsv.simplysats.core.Chain
import io.github.rexstarbsv.simplysats.core.HeaderFeed
import io.github.rexstarbsv.simplysats.core.HeaderSourceSpecs
import io.github.rexstarbsv.simplysats.core.bridge.RelayBridge
import io.github.rexstarbsv.simplysats.core.net.FileNetworkStore
import io.github.rexstarbsv.simplysats.core.vault.DeviceSeal
import io.github.rexstarbsv.simplysats.core.vm.BridgeViewModel
import io.github.rexstarbsv.simplysats.core.signer.Level3
import io.github.rexstarbsv.simplysats.core.send.AccountOpener
import io.github.rexstarbsv.simplysats.core.send.SelectionSecrets
import io.github.rexstarbsv.simplysats.core.paymail.PayMailClient
import io.github.rexstarbsv.simplysats.core.send.WalletSpender
import io.github.rexstarbsv.simplysats.core.Transport
import io.github.rexstarbsv.simplysats.core.electrum.EngineConfig
import io.github.rexstarbsv.simplysats.core.electrum.LookupEngine
import io.github.rexstarbsv.simplysats.core.electrum.ServerCheck
import io.github.rexstarbsv.simplysats.core.electrum.Spreader
import io.github.rexstarbsv.simplysats.core.electrum.TorElectrumTransport
import io.github.rexstarbsv.simplysats.core.send.MinSourcesCheck
import io.github.rexstarbsv.simplysats.core.vm.ServersViewModel
import io.github.rexstarbsv.simplysats.core.ledger.HeaderService
import io.github.rexstarbsv.simplysats.core.ledger.HeaderStart
import io.github.rexstarbsv.simplysats.core.ledger.LedgerHub
import io.github.rexstarbsv.simplysats.core.ledger.LedgerNetwork
import io.github.rexstarbsv.simplysats.core.ledger.LedgerStore
import io.github.rexstarbsv.simplysats.core.ledger.WalletLedger
import io.github.rexstarbsv.simplysats.core.tor.TorProblem
import io.github.rexstarbsv.simplysats.core.tor.TorStatus
import java.security.SecureRandom
import kotlinx.coroutines.withContext
import io.github.rexstarbsv.simplysats.core.net.ModeRouteNetwork
import io.github.rexstarbsv.simplysats.core.net.NetworkMode
import io.github.rexstarbsv.simplysats.core.net.NetworkSession
import io.github.rexstarbsv.simplysats.core.net.NetworkSettings
import io.github.rexstarbsv.simplysats.core.net.TorControl
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import io.github.rexstarbsv.simplysats.core.tor.RouteOnlyNetwork
import io.github.rexstarbsv.simplysats.core.tor.TorRouteNetwork
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import io.github.rexstarbsv.simplysats.core.data.Bip39WordList
import io.github.rexstarbsv.simplysats.core.data.InkanSealProvider
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.sweep.LedgerSweepNetwork
import io.github.rexstarbsv.simplysats.core.vault.KeyProbe
import io.github.rexstarbsv.simplysats.core.vault.ProbedKeys
import io.github.rexstarbsv.simplysats.core.vault.Vault
import io.github.rexstarbsv.simplysats.core.vault.VaultKeys
import io.github.rexstarbsv.simplysats.core.vault.VaultAppLock
import io.github.rexstarbsv.simplysats.core.vault.VaultBackup
import io.github.rexstarbsv.simplysats.core.vault.VaultAddressBook
import io.github.rexstarbsv.simplysats.core.vault.VaultFiat
import io.github.rexstarbsv.simplysats.core.vault.VaultFrozenCoins
import io.github.rexstarbsv.simplysats.core.vault.VaultTxNotes
import io.github.rexstarbsv.simplysats.core.vault.VaultSecrets
import io.github.rexstarbsv.simplysats.core.vault.VaultWallets
import java.io.File

/**
 * Holds the app's state across configuration changes, on the real vault. Wallets, the backup gate, the words, erase
 * and the opt-in print secrets are real, and so are the scan, the route and the send.
 */
class AppHolder(app: Application) : AndroidViewModel(app) {
    // First of all: the level 3 switch comes from the build, before anything that reads it exists.
    private val level3 = run { Level3.enabled = BuildConfig.LEVEL3_ENABLED }
    private val seals = InkanSealProvider()
    private val sdk = Build.VERSION.SDK_INT

    val fingerprint = FingerprintGate(app)

    /** Level 2: flight mode, Wi-Fi, Bluetooth and NFC, read with no permission. */
    private val radios = AndroidRadioGuard(app)
    private val vaultFiles = FileVaultFiles(File(app.filesDir, "vault"))
    /** In a debug build only, each Keystore call and the PIN check are timed in the log, and a call on the main thread is marked. */
    private val keystoreKeys: VaultKeys = AndroidKeystoreKeys(app).let { real ->
        if (!BuildConfig.DEBUG) real
        else {
            KeyProbe.sink = { line -> android.util.Log.d("SimplySatsProbe", line) }
            ProbedKeys(real) { android.os.Looper.myLooper() === android.os.Looper.getMainLooper() }
        }
    }
    private val deviceSeal = DeviceSeal(keystoreKeys)
    private val vault = Vault(
        vaultFiles, keystoreKeys, sdk,
        UnlockThrottle.throttle(app, vaultFiles, deviceSeal),
        log = { WalletLog.warn("Vault", it) },
    )
    private val lock = AndroidAppLock(VaultAppLock(vault, hasSecureHardware = fingerprint.available()), fingerprint)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Stopping Tor outlives [scope], which is cancelled when the app closes: a stop must still run then. */
    private val closing = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The one bundled Tor. It is NOT started with the app: only "Go online" starts it, and offline or the switch stops it. */
    val tor = TorService.get(app)
    private val torStatus = MutableStateFlow(tor.status())
    private val torProblem = MutableStateFlow<TorProblem?>(null)

    @Volatile
    private var torStart: Job? = null

    private val torControl = object : TorControl {
        override fun start() { torStart = scope.launch { tor.start() } }
        override fun stop() { closing.launch { tor.stop() } }
        override fun awaitStarted() { runBlocking { torStart?.join() } }
    }

    /**
     * The network state: offline at every start, over Tor, held in memory only (never in a preference, a file or saved
     * state). What continues after "Go online?" runs off the main thread.
     */
    val net = NetworkSession(NetworkSettings(store = FileNetworkStore(vaultFiles, deviceSeal)), startOnline = false, tor = torControl, runner = { block -> scope.launch(Dispatchers.IO) { block() } })

    /** Every request over HTTP or lines goes out here, through Tor's proxy, by the egress policy; offline it never connects. */
    val transport = Transport(tor = { net.torProxy(tor::proxy) }, allowances = net::allowances, gate = net)

    /** The user's network choices: the no-Tor switch (per session) and the relay bridge (off until added). */
    val network: NetworkSettings get() = net.settings

    private val bridgeExtra = network.broadcastExtra(transport)

    /** The one more header source, when the user's bridge serves headers. */
    private fun bridgeFeeds(): List<HeaderFeed> =
        network.bridge?.takeIf { network.bridgeServesHeaders }?.let { listOf(RelayBridge(transport, it).headerFeed()) }.orEmpty()

    private fun probeBridge() {
        val ep = network.bridge ?: return
        val r = try { RelayBridge(transport, ep).probe() } catch (e: RuntimeException) { return }
        network.noteProbe(ep, r)
        WalletLog.info("bridge", "probe: ${r.javaClass.simpleName}")
    }

    /** Address lookups over Tor, one circuit per bucket. */
    val electrum = TorElectrumTransport(tor = { net.torProxy(tor::proxy) }, allowances = net::allowances, gate = net)

    private fun startTor() { if (net.mode == NetworkMode.ONLINE_TOR) torControl.start() }

    /** The scan: its state files live beside the vault, under the same private folder and the same backup exclusions. */
    private val ledgerStore = LedgerStore(vaultFiles, deviceSeal)
    /** The frozen coins: one sealed list per wallet, beside the scan state, under the same seal and the same backup exclusions and erase. */
    private val frozenCoins = VaultFrozenCoins(vaultFiles, deviceSeal)
    private val chain = Chain.MAINNET

    /** A spreader over the operators in use now (the built-in ones and the user's own servers), read at every plan. */
    private fun spreader(secret: ByteArray) = Spreader({ network.operators() }, secret, minSources = { network.minSources })

    /** The header feeds of the header chain: the defaults the header settings ship with, over the one transport. */
    private val headerService = HeaderService(chain, vaultFiles, {
        HeaderSourceSpecs.parse(HeaderSourceSpecs.defaultsFor("mainnet")).specs.map { HeaderSourceSpecs.feed(transport, it) } + bridgeFeeds()
    })

    init { scope.launch(Dispatchers.IO) { headerService.warmUp() } }

    private val hub: LedgerHub = LedgerHub(
        wallets = { wallets.wallets() }, xpubOf = { id -> wallets.xpubOf(id) }, seals = seals, store = ledgerStore,
        walletOf = { id -> wallets.walletInfo(id) },
    ) { id, xpub ->
        WalletLedger(id, xpub, chain, ledgerStore, headerService, { secret, version ->
            LookupEngine(
                electrum, spreader(secret), EngineConfig(withUnspent = false),
                System::currentTimeMillis, { Thread.sleep(it) }, SecureRandom(), null, version,
            )
        })
    }

    private val wallets: VaultWallets = VaultWallets(vault, seals, LedgerNetwork(ModeRouteNetwork(TorRouteNetwork(RouteOnlyNetwork, tor::status, ::startTor), net), hub), sdk, afterStart = hub::prune)

    init {
        // debug build only: a wallet other than the current one must never have its saved history opened on the main thread
        if (BuildConfig.DEBUG) hub.loadGuard = { id ->
            if (android.os.Looper.myLooper() === android.os.Looper.getMainLooper() && id != wallets.currentId()) {
                throw io.github.rexstarbsv.simplysats.core.ledger.LoadGuardViolation("a wallet's saved history was opened on the main thread")
            }
        }
    }

    /** The coin selection secrets: in memory only, wiped when the app locks. */
    private val selectionSecrets = SelectionSecrets()

    /** Sending: proven coins, a second operator, the frozen review, signing and the broadcast through the ElectrumX sources. */
    private val broadcaster = Broadcaster(electrum, network.operators()).also {
        it.extra = bridgeExtra
        it.live = { network.operators() }
        it.minSources = { network.minSources }
    }
    private val spender = WalletSpender(
        infoOf = { id -> wallets.wallets().firstOrNull { it.id == id } },
        ledgerOf = { id -> hub.ledger(id) },
        xpubOf = { id -> wallets.xpubOf(id) },
        accounts = object : AccountOpener {
            override fun <T> open(walletId: String, secret: String, passphrase: String, block: (Bip32) -> T) =
                vault.withAccount(walletId, secret, passphrase, block)
        },
        broadcast = broadcaster::send, seals = seals, addressVersion = chain.addressVersion, secrets = selectionSecrets,
        spendCheck = MinSourcesCheck { network.minSources },
        payMail = PayMailClient(transport, addressVersion = chain.addressVersion),
        radios = radios,
        // Level 3: the signer a wallet was enrolled with, and the parent transactions the last pass proved the coins with.
        signerOf = { id -> if (Level3.enabled) vault.signerOf(id) else null },
        parentOf = { id, txid -> hub.ledger(id)?.heldProof(txid)?.tx?.serialize() },
        unreadable = hub::unreadable,
        frozenOf = frozenCoins::load,
        // The session, so a lock during Argon2id stops the spend and takes the selection secret
        // back out of memory (review finding 3, 2026-12-15).
        sessionLocked = { lock.isSet && !lock.isUnlocked },
    )

    private var sweepNetwork: LedgerSweepNetwork? = null

    val services = Services(
        wallets = wallets, gate = wallets, backup = wallets, addresses = hub, history = hub,
        send = spender, lock = lock, words = Bip39WordList(), seals = seals,
        secrets = VaultSecrets(vault), clock = System::currentTimeMillis,
    ).withLedger(hub).also {
        it.backupVault = VaultBackup(vault, seals, { id -> hub.receiveAddress(id)?.address }, { id -> hub.gap(id).let { it.waiting || it.scanWait } })
        it.radios = radios
        it.paper = spender
        it.net = net
        it.copy = readCopyVerdict(app, BuildConfig.APPLICATION_ID)
        // The sweeps get their own engine and spreader secret per sweep, and circuits of their own kind.
        it.sweepNet = LedgerSweepNetwork(chain, headerService, { secret, version ->
            LookupEngine(
                electrum, spreader(secret), EngineConfig(withUnspent = false),
                System::currentTimeMillis, { ms -> Thread.sleep(ms) }, SecureRandom(), null, version,
            )
        }, extra = { bridgeExtra }, onBridge = { WalletLog.info("bridge", "sweep: ${it.javaClass.simpleName}") }, minSources = { network.minSources }).also { n -> sweepNetwork = n }
    }
    val session = AppSession(services, torStatus.asStateFlow(), AndroidLanguageStore(app), VaultFiat(vault), torProblem.asStateFlow(), AndroidHapticsStore(app), VaultAddressBook(vaultFiles, deviceSeal), VaultTxNotes(vaultFiles, deviceSeal), frozenCoins, AndroidFeeRateStore(app), AndroidBackupFreshnessStore(app), AndroidAnyAmountStore(app), AndroidIdleTimeoutStore(app), themeStore = io.github.rexstarbsv.simplysats.app.AndroidThemeStore(app)).also {
        it.onLock = selectionSecrets::wipe
        it.bridge = BridgeViewModel(network) { ep -> RelayBridge(transport, ep).probe() }
        it.servers = ServersViewModel(network) { ep ->
            ServerCheck(electrum, { (headerService.start() as? HeaderStart.Ready)?.store }).test(ep)
        }
    }

    private var syncing = false

    /** One scan pass of the current wallet, off the main thread: balance, addresses and history follow it. */
    fun sync() {
        val id = services.wallets.currentId() ?: return
        if (!net.mode.online) return
        if (syncing || !services.wallets.wallets().any { it.id == id && it.backupPassed }) return
        syncing = true
        scope.launch {
            session.home.setSyncing(true)
            try {
                withContext(Dispatchers.IO) {
                    // a retry after a failed Tor start starts Tor again first, and waits for it
                    if (net.mode == NetworkMode.ONLINE_TOR) { services.wallets.retryRoute(); torControl.awaitStarted() }
                    hub.refresh(id)
                }
            } finally {
                syncing = false
                session.home.setSyncing(false)
                session.home.refresh()
            }
        }
    }

    init {
        session.syncRequest = ::sync
        scope.launch {
            tor.state.collect {
                torStatus.value = it.toStatus()
                torProblem.value = (it as? TorService.State.Unavailable)?.problem
                if (it.toStatus() == TorStatus.READY && net.mode == NetworkMode.ONLINE_TOR) {
                    scope.launch(Dispatchers.IO) { probeBridge() }
                    sync()
                }
            }
        }
        // going online without Tor has no Tor to wait for: the pass starts at once. Only the move into that mode does it: any
        // other change (the minimum of sources, say) while in it starts nothing.
        var last = net.mode
        net.subscribe {
            val now = net.mode
            val entered = now == NetworkMode.ONLINE_DIRECT && last != NetworkMode.ONLINE_DIRECT
            last = now
            if (entered) {
                scope.launch(Dispatchers.IO) { probeBridge() }
                scope.launch { sync() }
            }
        }
        // A Tor left running by an earlier holder of this process is stopped: every launch is offline.
        if (tor.status() != TorStatus.STOPPED) torControl.stop()
    }

    /**
     * The app is closed (the last activity finished, or its task removed): going offline makes the gate refuse every next
     * request and cuts every open socket, a pass under way is cancelled, and Tor is stopped (spec 7.1, rule 10).
     */
    override fun onCleared() {
        net.goOffline()
        hub.cancelAll()
        sweepNetwork?.cancelled = true
        if (tor.status() != TorStatus.STOPPED) torControl.stop()
        scope.cancel()
    }
}
