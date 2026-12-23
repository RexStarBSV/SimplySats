// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.sweep

import io.github.rexstarbsv.simplysats.core.Bip32
import io.github.rexstarbsv.simplysats.core.Bip39
import io.github.rexstarbsv.simplysats.core.ChainRig
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.ImportKeys
import io.github.rexstarbsv.simplysats.core.ImportKeys.PathKind
import io.github.rexstarbsv.simplysats.core.ledger.CoinState
import io.github.rexstarbsv.simplysats.core.vm.ImportPhase
import io.github.rexstarbsv.simplysats.core.vm.ImportViewModel
import io.github.rexstarbsv.simplysats.core.vm.SweepError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The SimplyCash import through the view model, over the regtest chain and the fake operators. */
class ImportSweepTest {
    /** The words of G3b IMP-01: the two derivations give different accounts under m/44'/145'/0'. */
    private val words = "glimpse basket south private later black flush you rocket arm stool castle"
    private val xprvDepth3 = "xprv9xjNPQ1baEa7ckYe4mVnca8tPhp7nHZh3M5fT5EuvbQyb6UjmE7PQYF8KZDGEpxeS9tNpHx4GQQoG6eGDjb48aPPyMp557pwHL5KFTJ5uLZ"

    private fun rig(block: (SweepRig) -> Unit) = SweepRig().use(block)

    private fun scriptOf(account: Bip32, chain: Long, index: Long) = io.github.rexstarbsv.simplysats.core.TxBuilder.p2pkhScript(account.child(chain).child(index).pubKey)

    private fun account(input: String, standard: Boolean) = ImportKeys.account(ImportKeys.parse(input), standard)

    private fun ImportViewModel.scanned(box: String, path: String = "", pass: String = ""): ImportViewModel {
        setBox(box); setPath(path); setPassphrase(pass); read(); scan()
        return this
    }

    @Test
    fun `both derivations and the handle key are scanned, found coins are swept in one transaction, and a restore finds them`() = rig { s ->
        val std = account("$words:m/44'/145'/0':", true)
        val old = account("$words:m/44'/145'/0':", false)
        assertTrue(std.xpub() != old.xpub())
        val handle = std.child(2).child(0)
        s.payAll(scriptOf(std, 0, 3) to 50_000L, scriptOf(old, 1, 5) to 30_000L,
            io.github.rexstarbsv.simplysats.core.TxBuilder.p2pkhScript(handle.pubKey) to 20_000L)
        val index0 = s.wallet.snapshot().receive.index

        val vm = s.importVm()
        vm.setBox(words); vm.read()
        assertEquals(ImportPhase.CONFIRM, vm.state.phase)
        assertEquals(words, vm.state.readAs)
        assertEquals(ImportKeys.DEFAULT_PATH, vm.state.path)
        assertTrue(vm.canScan)
        vm.scan()
        assertEquals(io.github.rexstarbsv.simplysats.core.sweep.SweepBuilder.Mode.KEEP_APART, vm.state.mode, "Keep apart is the default")
        vm.setMode(io.github.rexstarbsv.simplysats.core.sweep.SweepBuilder.Mode.ONE_PAYMENT)
        val st = vm.state
        assertEquals(ImportPhase.RESULT, st.phase)
        assertEquals(100_000L, st.provenSats)
        fun found(kind: PathKind, standard: Boolean) = st.branches.single { it.path == kind && it.standard == standard && !it.trimmedPassphrase }.foundSats
        assertEquals(50_000L, found(PathKind.DEFAULT, true))
        assertEquals(30_000L, found(PathKind.DEFAULT, false))
        assertEquals(20_000L, found(PathKind.HANDLE, true))
        assertTrue(st.branches.all { it.read })
        assertFalse(st.incomplete)
        assertEquals(30, st.gap)
        assertEquals(s.wallet.address(0, index0), st.receiveAddress)
        assertNull(st.error)

        assertFalse(vm.state.showNextStep)
        vm.confirm()
        assertEquals(ImportPhase.DONE, vm.state.phase)
        assertTrue(vm.state.showNextStep)
        assertFalse(vm.keysHeld)
        assertEquals("", vm.state.box)
        val tx = s.sent()!!
        assertEquals(3, tx.inputs.size)
        assertEquals(1, tx.outputs.size)
        assertEquals(100_000L - st.feeSats, tx.outputs[0].value)
        assertEquals(index0, s.wallet.snapshot().receive.index)
        // the scan rode circuits of the sweep kind
        val asked = s.r.rig.requests.filter { it.method == ChainRig.HISTORY }
        assertTrue(asked.isNotEmpty() && asked.all { it.circuit.traffic == io.github.rexstarbsv.simplysats.core.electrum.Traffic.SWEEP })
        s.r.chain.mine(listOf(tx))
        val restored = s.r.ledger("w2").restore()
        assertEquals(tx.outputs[0].value, restored.proven)
        assertEquals(setOf(0L to index0), restored.state.coins.filter { it.state == CoinState.PROVEN }.map { it.chain to it.index }.toSet())
    }

    @Test
    fun `the old derivation is scanned only where it gives other keys`() = rig { s ->
        // words with no zero byte in any parent: both derivations are one key, scanned once
        val plain = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
        val seed = Bip39.seed(plain, "")
        val root = Bip32.fromSeed(seed)
        val steps = ImportKeys.pathSteps("m/44'/145'/0'")
        val same = ImportKeys.derive(root, steps, true).xpub() == ImportKeys.derive(root, steps, false).xpub()
        assertTrue(same, "this phrase has no leading zero byte")
        val vm = s.importVm().scanned(plain)
        assertEquals(setOf(PathKind.DEFAULT to true, PathKind.HANDLE to true, PathKind.COMMON to true), vm.state.branches.map { it.path to it.standard }.toSet())
        assertEquals(0L, vm.state.provenSats)
        assertTrue(vm.state.branches.all { it.read })
    }

    @Test
    fun `the gap is 30 on each chain, and scan deeper reaches further`() = rig { s ->
        val std = account(words, true)
        // 30 unused addresses are asked past the last used one on each chain: index 29 is reached, 30 on the other chain is not
        s.payAll(scriptOf(std, 0, 29) to 40_000L, scriptOf(std, 1, 30) to 25_000L, scriptOf(std, 1, 99) to 9_000L)
        val vm = s.importVm().scanned(words)
        assertEquals(40_000L, vm.state.provenSats)
        assertTrue(vm.state.canScanDeeper)
        vm.scanDeeper()
        assertEquals(60, vm.state.gap)
        assertEquals(65_000L, vm.state.provenSats)
        vm.scanDeeper()
        assertEquals(100, vm.state.gap)
        assertEquals(74_000L, vm.state.provenSats)
        assertFalse(vm.state.canScanDeeper)
        vm.scanDeeper()
        assertEquals(100, vm.state.gap)
    }

    @Test
    fun `outputs of 1 satoshi or less are reported, never spent and never used as fee`() = rig { s ->
        val std = account(words, true)
        s.payAll(scriptOf(std, 0, 0) to 1L, scriptOf(std, 0, 1) to 40_000L, scriptOf(std, 1, 0) to 1L)
        val vm = s.importVm().scanned(words)
        assertEquals(40_000L, vm.state.provenSats)
        assertEquals(2L, vm.state.branches.sumOf { it.leftCoins }.toLong())
        assertEquals(2L, vm.state.leftSats)
        vm.confirm()
        val tx = s.sent()!!
        assertEquals(1, tx.inputs.size)
        assertEquals(40_000L - vm.state.feeSats, tx.outputs.single().value)
        // 1 satoshi alone: nothing to sweep
        val alone = account("$words:m/44'/145'/7':", true)
        s.pay(scriptOf(alone, 0, 0), 1L)
        val vm2 = s.importVm().scanned("$words:m/44'/145'/7':")
        assertEquals(0L, vm2.state.provenSats)
        assertEquals(1L, vm2.state.leftSats, "the one on the typed path; no other path is scanned")
        assertFalse(vm2.canSweep)
    }

    @Test
    fun `a passphrase with spaces at an end is scanned as typed and trimmed, labelled`() = rig { s ->
        val spaced = ImportKeys.parse("$words:m/44'/145'/0': pw ")
        val trimmed = ImportKeys.parse("$words:m/44'/145'/0':pw")
        s.pay(scriptOf(ImportKeys.account(trimmed, true), 0, 2), 33_000L)
        val vm = s.importVm()
        vm.setBox("$words:m/44'/145'/0': pw "); vm.read()
        assertTrue(vm.state.alsoTrimmed)
        assertTrue(vm.state.hasPassphrase)
        vm.scan()
        assertEquals(33_000L, vm.state.provenSats)
        val labelled = vm.state.branches.filter { it.trimmedPassphrase }
        assertTrue(labelled.isNotEmpty())
        assertEquals(33_000L, labelled.single { it.path == PathKind.DEFAULT && it.standard }.foundSats)
        assertEquals(0L, vm.state.branches.filter { !it.trimmedPassphrase }.sumOf { it.foundSats })
        assertEquals(" pw ", (spaced as ImportKeys.Recovery.Words).passphrase)
    }

    @Test
    fun `a custom path, words with separate fields, and four-letter prefixes`() = rig { s ->
        val custom = account("$words:m/44'/145'/5':", true)
        s.pay(scriptOf(custom, 0, 0), 22_000L)
        val vm = s.importVm()
        vm.setBox(words.split(" ").joinToString(" ") { it.take(4) }); vm.setPath("m/44’/145’/5’"); vm.setPassphrase("")
        vm.read()
        assertEquals(words, vm.state.readAs)
        assertTrue(vm.state.completed)
        assertEquals("m/44'/145'/5'", vm.state.path)
        vm.scan()
        assertEquals(22_000L, vm.state.provenSats)
        assertEquals(22_000L, vm.state.branches.single { it.path == PathKind.CUSTOM && it.standard }.foundSats)
    }

    @Test
    fun `an account key is used as it is, with the depth warning, and its handle key is scanned too`() = rig { s ->
        val node = ImportKeys.parse(xprvDepth3) as ImportKeys.Recovery.AccountKey
        s.payAll(scriptOf(node.node, 0, 4) to 18_000L, io.github.rexstarbsv.simplysats.core.TxBuilder.p2pkhScript(node.node.child(2).child(0).pubKey) to 7_000L)
        val vm = s.importVm()
        vm.setBox(xprvDepth3); vm.read()
        assertTrue(vm.state.isKey)
        assertFalse(vm.state.depthWarning)
        vm.scan()
        assertEquals(25_000L, vm.state.provenSats)
        assertEquals(setOf(PathKind.KEY, PathKind.HANDLE), vm.state.branches.map { it.path }.toSet())
        // a key at another depth shows the warning and must be accepted first
        val master = Bip32.fromSeed(ByteArray(32) { (it + 1).toByte() }).xprv()
        val vm2 = s.importVm()
        vm2.setBox(master); vm2.read()
        assertTrue(vm2.state.depthWarning)
        assertFalse(vm2.canScan)
        vm2.scan()
        assertEquals(ImportPhase.CONFIRM, vm2.state.phase)
        vm2.acknowledge()
        assertTrue(vm2.canScan)
        // the path m is the other thing that has to be accepted
        val vm3 = s.importVm()
        vm3.setBox("$words:m:"); vm3.read()
        assertTrue(vm3.state.pathMWarning)
        assertFalse(vm3.canScan)
    }

    @Test
    fun `nothing found keeps the path and the passphrase in view and says both derivations were checked`() = rig { s ->
        val vm = s.importVm().scanned("$words:m/44'/145'/0':some pass")
        assertEquals(ImportPhase.RESULT, vm.state.phase)
        assertEquals(0L, vm.state.provenSats)
        assertTrue(vm.state.branches.all { it.read })
        assertEquals("m/44'/145'/0'", vm.state.path)
        assertTrue(vm.state.hasPassphrase)
        assertNull(vm.state.error)
        assertFalse(vm.canSweep)
        // for these words and no passphrase the two derivations differ, and both were scanned
        val plain = s.importVm().scanned("$words:m/44'/145'/0':")
        assertTrue(plain.state.branches.any { !it.standard } && plain.state.branches.any { it.standard })
        assertFalse(plain.state.hasPassphrase)
    }

    @Test
    fun `a source that cannot be read leaves the result incomplete, never a guess`() = rig { s ->
        val std = account(words, true)
        s.pay(scriptOf(std, 0, 0), 12_000L)
        s.r.rig.lie = { m, _, _ -> if (m == ChainRig.HISTORY) io.github.rexstarbsv.simplysats.core.electrum.Reply.Disconnect else null }
        val vm = s.importVm().scanned(words)
        assertTrue(vm.state.incomplete)
        assertEquals(SweepError.INCOMPLETE, vm.state.error)
        assertEquals(0L, vm.state.provenSats)
    }

    @Test
    fun `a handle coin found by a scan that ended incomplete is signed with the handle key`() = rig { s ->
        val node = ImportKeys.parse(xprvDepth3) as ImportKeys.Recovery.AccountKey
        val handle = node.node.child(2).child(0)
        s.pay(io.github.rexstarbsv.simplysats.core.TxBuilder.p2pkhScript(handle.pubKey), 40_000L)
        val real = s.net
        s.services.sweepNet = object : SweepNetwork by real {
            override fun open(): SweepSession {
                val inner = real.open()
                return object : SweepSession by inner {
                    override fun scanKeys(pubKeys: List<ByteArray>): ScanOutcome = when (val o = inner.scanKeys(pubKeys)) {
                        is ScanOutcome.Done -> ScanOutcome.Unavailable(io.github.rexstarbsv.simplysats.core.ledger.Notice.INCOMPLETE, o.known, o.coins)
                        else -> o
                    }
                }
            }
        }
        val vm = s.importVm()
        vm.setBox(xprvDepth3); vm.read(); vm.scan()
        assertTrue(vm.state.incomplete)
        assertEquals(40_000L, vm.state.provenSats)
        vm.confirm()
        val tx = s.sent()!!
        assertTrue(Hex.encode(tx.inputs.single().script).contains(Hex.encode(handle.pubKey)), "the input was signed with another key")
    }

    @Test
    fun `nothing of the old words reaches the disk, the logs, a request or a saved state`() = rig { s ->
        val pass = "very-secret-pass"
        val box = "$words:m/44'/145'/0':$pass"
        val std = account(box, true)
        s.pay(scriptOf(std, 0, 1), 60_000L)
        val seen = ArrayList<String>()
        val vm = s.importVm()
        vm.subscribe { seen += vm.state.toString() }
        vm.setBox(box); vm.read(); vm.scan(); vm.confirm()
        assertEquals(ImportPhase.DONE, vm.state.phase)
        val seedHex = Hex.encode(Bip39.seed(words, pass))
        val secrets = listOf("glimpse", "castle", pass, seedHex, Hex.encode(std.privKey!!.toByteArray()), std.xprv())
        // disk: every file the whole flow wrote
        for ((name, bytes) in s.r.files.map) {
            val text = String(bytes, Charsets.ISO_8859_1)
            for (secret in secrets) assertFalse(text.contains(secret), "$name holds a secret")
        }
        // the network: every request
        val sent = s.r.rig.requests.joinToString(" ") { it.method + it.params }
        for (secret in secrets) assertFalse(sent.contains(secret))
        // logs and saved state: what the states and the messages print
        for (line in seen) for (secret in secrets) assertFalse(line.contains(secret), line)
        assertFalse(vm.state.toString().contains("glimpse"))
        assertFalse((ImportKeys.parse(box).toString()).contains("glimpse"))
        // leaving the screen forgets it all
        val vm2 = s.importVm()
        vm2.setBox(box); vm2.read()
        vm2.wipe()
        assertEquals(io.github.rexstarbsv.simplysats.core.vm.ImportState(), vm2.state)
        vm2.scan()
        assertEquals(ImportPhase.INPUT, vm2.state.phase)
    }

    @Test
    fun `a lost answer keeps the keys for a retry, and a refusal moves nothing`() = rig { s ->
        val std = account(words, true)
        s.pay(scriptOf(std, 0, 0), 70_000L)
        val vm = s.importVm().scanned(words)
        s.r.rig.swallowBroadcast = true
        s.r.rig.lie = { m, _, _ -> if (m == "blockchain.transaction.broadcast") io.github.rexstarbsv.simplysats.core.electrum.Reply.Error(1) else null }
        vm.confirm()
        assertEquals(ImportPhase.RESULT, vm.state.phase)
        assertEquals(SweepError.REJECTED, vm.state.error)
        assertTrue(vm.keysHeld)
        s.r.rig.lie = { m, _, _ -> if (m == "blockchain.transaction.broadcast") io.github.rexstarbsv.simplysats.core.electrum.Reply.Disconnect else null }
        vm.confirm()
        assertEquals(ImportPhase.UNSEEN, vm.state.phase)
        assertTrue(vm.keysHeld)
        s.r.rig.swallowBroadcast = false
        s.r.rig.lie = { _, _, _ -> null }
        vm.retry()
        assertEquals(ImportPhase.DONE, vm.state.phase)
        assertFalse(vm.keysHeld)
        assertTrue(s.r.rig.knownTxs().any { it.txidHex() == vm.state.txid })
    }
}
