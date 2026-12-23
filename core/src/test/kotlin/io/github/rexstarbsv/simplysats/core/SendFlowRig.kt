// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.InkanSealProvider
import io.github.rexstarbsv.simplysats.core.electrum.Operator
import io.github.rexstarbsv.simplysats.core.data.Prepared
import io.github.rexstarbsv.simplysats.core.data.SealProvider
import io.github.rexstarbsv.simplysats.core.model.Seal
import io.github.rexstarbsv.simplysats.core.ledger.WalletLedger
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.model.FrozenCoins
import io.github.rexstarbsv.simplysats.core.model.MemoryFrozenCoinsStore
import io.github.rexstarbsv.simplysats.core.model.Quote
import io.github.rexstarbsv.simplysats.core.model.WalletInfo
import io.github.rexstarbsv.simplysats.core.paymail.PayMailHost
import io.github.rexstarbsv.simplysats.core.paymail.PayMailName
import io.github.rexstarbsv.simplysats.core.paymail.PayMailOffer
import io.github.rexstarbsv.simplysats.core.radio.FakeRadios
import io.github.rexstarbsv.simplysats.core.send.AccountOpener
import io.github.rexstarbsv.simplysats.core.send.Frozen
import io.github.rexstarbsv.simplysats.core.send.SecondOperatorCheck
import io.github.rexstarbsv.simplysats.core.send.SelectionSecrets
import io.github.rexstarbsv.simplysats.core.send.SpendCheck
import io.github.rexstarbsv.simplysats.core.send.WalletSpender
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import java.util.Random
import kotlin.test.assertIs

const val PIN = "4281639075"

/** The seal provider takes mainnet addresses only; a regtest wallet's testnet addresses are sealed as their mainnet twins. */
internal object TestnetSeals : SealProvider by InkanSealProvider() {
    private val inner = InkanSealProvider()
    override fun address(address: String): Seal {
        val script = Address.scriptForP2pkhAddress(address, Address.P2PKH_TESTNET)!!
        return inner.address(Address.addressOfP2pkhScript(script, Address.P2PKH_MAINNET)!!)
    }
}

/** Seals for mainnet-shaped and test-network addresses alike, for rigs whose payment address and change address differ in shape. */
internal object AnyNetSeals : SealProvider by InkanSealProvider() {
    private val inner = InkanSealProvider()
    override fun address(address: String): Seal = try { inner.address(address) } catch (e: Exception) { TestnetSeals.address(address) }
}

/**
 * A level 1 wallet that sends over fakes: a regtest chain, three fake ElectrumX operators, the real ledger,
 * the real second-operator check, the real broadcaster (so the phone's own check runs) and the real signing, with the
 * account opened by [PIN] instead of the vault. [events] records the order of the steps that matter.
 */
internal class SendFlowRig(
    seed: Long = 5, operators: Int = 3,
    /** The wallet's account, when it is not the rig's fixed one (a level 2 wallet made from known words). */
    account: Bip32? = null,
    level: ColdLevel = ColdLevel.ONE,
    val radios: FakeRadios = FakeRadios(),
    /** A rig behind the screens' view models pays a mainnet-shaped address (the send field accepts only those). */
    val addressVersion: Int = Address.P2PKH_TESTNET,
    sealProvider: SealProvider = TestnetSeals,
    /** A level 3 wallet enrolled with this signer: the spender builds requests, and its parents come from the last pass's proofs. */
    val signer: io.github.rexstarbsv.simplysats.core.signer.SignerEnrolment? = null,
    /** The saved minimum of independent sources (2, or 1) and the operators in use now, as the app reads them from the settings. */
    val minSources: () -> Int = { 2 },
    val liveOperators: (() -> List<Operator>)? = null,
) : AutoCloseable {
    val chain = TestChain(Chain.REGTEST.startStore())
    val rig = ChainRig(chain, operators, seed = seed, liveOperators = liveOperators, minSources = minSources)
    val lr = if (account == null) LedgerRig(chain = chain, rig = rig) else LedgerRig(chain = chain, rig = rig, account = account)
    val ledger: WalletLedger = lr.ledger()
    val seals: SealProvider = sealProvider
    val secrets = SelectionSecrets()
    val events = java.util.Collections.synchronizedList(ArrayList<String>())

    /** Runs inside every second-operator check (a test acts while the spender is mid-spend). */
    var onCheck: () -> Unit = {}

    /** Every transaction the broadcaster handed over, in order. */
    val sentTxs = ArrayList<Tx>()
    var info = WalletInfo("w1", "W", if (signer != null) ColdLevel.THREE else level, seals.wallet(lr.account.pubKey), signer != null, true, 24, false, signer = signer != null)

    /** Raw parents a test holds back or replaces: a coin whose txid is here uses these bytes (null: not held). */
    val parentOverride = HashMap<String, ByteArray?>()
    val outside: String = Address.p2pkh(Bip32.fromSeed(ByteArray(32) { 9 }).pubKey, addressVersion)
    val broadcaster = Broadcaster(rig.net, rig.operators, Random(3)).also { b ->
        b.live = liveOperators
        b.minSources = minSources
    }
    var builder: (Bip32, Frozen) -> SpendBuilder.Plan = { a, f -> WalletSpender.signFrozen(a, f) }

    val accounts = object : AccountOpener {
        override fun <T> open(walletId: String, secret: String, passphrase: String, block: (Bip32) -> T): VaultOutcome<T> {
            events += "unlock"
            return if (secret == PIN) VaultOutcome.Done(block(lr.account)) else VaultOutcome.WrongSecret
        }
    }

    /** The PayMail host a test sets; the spender asks it through [payMailRef]. */
    var payMail: PayMailHost? = null

    private val payMailRef = object : PayMailHost {
        override fun offer(name: PayMailName, sats: Long, direct: Boolean) = payMail!!.offer(name, sats, direct)
        override fun submit(offer: PayMailOffer, txid: String, rawHex: String, beefHex: String?) = payMail!!.submit(offer, txid, rawHex, beefHex)
    }

    /** The frozen coins the spender reads at every plan and before every signing; empty by default so existing tests are unchanged. */
    val frozenStore = MemoryFrozenCoinsStore()

    /** When true, the frozen record reads as [FrozenCoins.Unreadable], so a spend must fail closed. */
    var frozenUnreadable = false

    val spender = WalletSpender(
        { info }, { ledger }, { lr.xpub }, accounts, { tx, coins -> events += "broadcast"; sentTxs += tx; broadcaster.send(tx, coins) },
        seals, addressVersion, secrets, SpendCheck { e, c, h -> events += "check"; onCheck(); SecondOperatorCheck.run(e, c, allowOne = minSources() == 1, held = h) }, { lr.now },
        { a, f -> builder(a, f) }, payMailRef, radios,
        { signer }, { _, txid -> if (txid in parentOverride) parentOverride[txid] else ledger.heldProof(txid)?.tx?.serialize() },
        frozenOf = { if (frozenUnreadable) FrozenCoins.Unreadable else frozenStore.load(it) },
    )

    /** A coin of [sats] at receive [index]: paid, mined, and seen by a pass, so it is proven. */
    fun fund(index: Long, sats: Long): Tx = lr.pay(0, index, sats, mine = true).also { ledger.refresh() }

    fun prepare(sats: Long?, address: String = outside): Prepared = spender.prepare("w1", address, sats)

    fun ready(sats: Long?, address: String = outside): Quote = assertIs<Prepared.Ready>(prepare(sats, address)).quote

    fun mineSent() {
        chain.mine(sentTxs.filter { rig.heightOf(it.txidHex()) == 0 })
        ledger.refresh()
    }

    /** The routine operator that reported an address, and its second one. */
    fun routineHost(address: String) = ledger.checkEngine().spreader.ranked(address)[0].endpoints[0].host
    fun secondHost(address: String) = ledger.checkEngine().spreader.ranked(address)[1].endpoints[0].host

    override fun close() = lr.close()
}
