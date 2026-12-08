// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.FakeBackend
import io.github.rexstarbsv.simplysats.core.data.SampleWordList
import io.github.rexstarbsv.simplysats.core.data.Bip39WordList
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.data.WalletNetwork
import io.github.rexstarbsv.simplysats.core.model.AmountUnit
import io.github.rexstarbsv.simplysats.core.model.Balance
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.model.RouteState
import io.github.rexstarbsv.simplysats.core.vm.SendOutcome
import io.github.rexstarbsv.simplysats.core.vm.SendPhase
import io.github.rexstarbsv.simplysats.core.vm.SendViewModel
import io.github.rexstarbsv.simplysats.core.vm.SettingsViewModel
import io.github.rexstarbsv.simplysats.core.vm.SpendReport
import io.github.rexstarbsv.simplysats.core.vault.VaultWallets
import java.security.SecureRandom

/** A route that a test moves by hand: down while the radios are off, up when they come back. */
internal class SwitchNetwork : WalletNetwork {
    @Volatile var route = RouteState.NONE
    override fun balance(id: String) = Balance(0, 0)
    override fun route() = route
    override fun retryRoute() {}
}

/**
 * A level 2 wallet made from words that exist, in this class, only as XOR-masked bytes (and, for the instant of
 * making them, as garbage): the patterns a heap search looks for must not sit in the heap in the form it searches for.
 * The wallet record is public (an xpub); the rig's chain knows public keys only.
 */
internal class PaperVmRig(val wordCount: Int = 24, val withPassphrase: Boolean = true) : AutoCloseable {
    /** What a memory check looks for, by name, masked with [MASK]. */
    val patterns = ArrayList<Pair<String, ByteArray>>()
    private val phraseMasked: ByteArray
    private val passMasked: ByteArray
    val xpub: String

    init {
        val entropy = ByteArray(if (wordCount == 24) 32 else 16).also { SecureRandom().nextBytes(it) }
        val phrase = Bip39.entropyToMnemonic(entropy)
        val pass = if (withPassphrase) "pw-" + Hex.encode(ByteArray(6).also { SecureRandom().nextBytes(it) }) else ""
        val seed = Bip39.seed(phrase, pass)
        val master = Bip32.fromSeed(seed)
        val account = Keygen.account(phrase, pass)
        xpub = account.xpub()
        phraseMasked = mask(phrase.toByteArray())
        passMasked = mask(pass.toByteArray())
        add("the phrase", phrase.toByteArray())
        add("the phrase as UTF-16", phrase.toByteArray(Charsets.UTF_16BE))
        add("the first three words", phrase.split(" ").take(3).joinToString(" ").toByteArray())
        add("the last three words", phrase.split(" ").takeLast(3).joinToString(" ").toByteArray())
        if (pass.isNotEmpty()) {
            add("the 25th word", pass.toByteArray())
            add("the 25th word as UTF-16", pass.toByteArray(Charsets.UTF_16BE))
        }
        add("the seed", seed)
        add("the entropy", entropy)
        add("the master private key", key32(master))
        add("the account private key", key32(account))
        add("the account xprv", account.xprv().toByteArray())
        for (chain in 0L..1L) for (i in 0L..5L) add("the private key at $chain/$i", key32(Keygen.signingKey(account, chain, i)))
        seed.fill(0)
        entropy.fill(0)
    }

    private fun key32(n: Bip32): ByteArray {
        val b = n.privKey!!.toByteArray()
        return ByteArray(32).also { b.takeLast(32).toByteArray().copyInto(it, 32 - minOf(32, b.size)) }
    }

    private fun add(name: String, plain: ByteArray) {
        patterns += name to mask(plain)
        plain.fill(0)
    }

    private fun mask(b: ByteArray) = ByteArray(b.size) { (b[it].toInt() xor MASK).toByte() }

    /** The typed words as char arrays, made from the masked bytes at the moment they are typed. */
    fun wordArrays(): List<CharArray> {
        val out = ArrayList<CharArray>()
        var start = 0
        for (i in 0..phraseMasked.size) {
            if (i == phraseMasked.size || (phraseMasked[i].toInt() xor MASK) == ' '.code) {
                out += CharArray(i - start) { (phraseMasked[start + it].toInt() xor MASK).toChar() }
                start = i + 1
            }
        }
        return out
    }

    fun passChars(): CharArray = CharArray(passMasked.size) { (passMasked[it].toInt() xor MASK).toChar() }

    // ---- the wallet around it ------------------------------------------------------------------------------------

    val radios = io.github.rexstarbsv.simplysats.core.radio.FakeRadios()
    val net = SwitchNetwork()
    val flow = SendFlowRig(
        account = ExtendedFormat.parseXpub(xpub), level = ColdLevel.TWO, radios = radios,
        addressVersion = Address.P2PKH_MAINNET, sealProvider = AnyNetSeals,
    )
    val vault = VaultRig()
    val wallets = VaultWallets(vault.vault, vault.seals, net, 34)
    val fixtures = FakeBackend(vault.seals, SampleWordList(), { vault.now }, 0, null) { wallets.wallets() }
    val services = Services(
        wallets, wallets, wallets, wallets.addressBook(fixtures), fixtures, flow.spender,
        vault.lock, Bip39WordList(), vault.seals,
    ) { vault.now }.also { it.radios = radios; it.paper = flow.spender }
    val reports = ArrayList<String>()
    val vm: SendViewModel

    init {
        check(vault.lock.setSecret(io.github.rexstarbsv.simplysats.core.lock.LockKind.PIN, PIN) == null)
        check(vault.vault.addLevelTwo("w1", xpub, wordCount, withPassphrase, "Paper") is io.github.rexstarbsv.simplysats.core.vault.VaultOutcome.Done)
        wallets.start()
        radios.set(flightMode = true, wifi = false, bluetooth = false)
        vm = SendViewModel(services, SettingsViewModel(services), object : SpendReport {
            override fun started(walletId: String) { reports += "started" }
            override fun finished(walletId: String, outcome: SendOutcome, detail: String) { reports += "finished:$outcome" }
            override fun stopped(walletId: String) { reports += "stopped" }
        })
        if (vm.state.unit == AmountUnit.BSV) vm.toggleUnit()
    }

    /** Funds the wallet and goes through the online review to the "turn the radios off" step. Network is up. */
    fun review(sats: Long = 100_000) {
        flow.fund(0, 1_000_000)
        flow.fund(1, 500_000)
        net.route = RouteState.TOR
        vm.setInput(flow.outside)
        vm.setAmount(sats.toString())
        vm.send()
        check(vm.state.phase == SendPhase.PAPER) { "review ended at ${vm.state.phase} with ${vm.state.error}" }
        net.route = RouteState.NONE
    }

    fun typeWords(from: Int = 0) {
        wordArrays().forEachIndexed { i, w -> if (i >= from) vm.setPaperWord(i, w) }
        if (withPassphrase) vm.setPaperPassphrase(passChars())
    }

    override fun close() = flow.close()

    companion object {
        const val MASK = 0x5A
    }
}

/** Searches a heap dump (or any file) for masked patterns, without the patterns in the clear anywhere. */
internal object HeapSearch {
    fun find(file: java.io.File, patterns: List<Pair<String, ByteArray>>, mask: Int = PaperVmRig.MASK): List<String> {
        val found = LinkedHashSet<String>()
        val longest = patterns.maxOf { it.second.size }
        val chunk = ByteArray(8 * 1024 * 1024 + longest)
        java.io.FileInputStream(file).use { input ->
            var carry = 0
            while (true) {
                val n = input.read(chunk, carry, chunk.size - carry)
                if (n < 0) break
                val end = carry + n
                for ((name, p) in patterns) {
                    if (name in found) continue
                    val first = (p[0].toInt() xor mask).toByte()
                    var i = 0
                    while (i <= end - p.size) {
                        if (chunk[i] == first) {
                            var j = 1
                            while (j < p.size && chunk[i + j] == (p[j].toInt() xor mask).toByte()) j++
                            if (j == p.size) { found += name; break }
                        }
                        i++
                    }
                }
                carry = minOf(longest - 1, end)
                System.arraycopy(chunk, end - carry, chunk, 0, carry)
            }
        }
        return found.toList()
    }
}
