// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.sweep

import io.github.rexstarbsv.simplysats.core.Base58
import io.github.rexstarbsv.simplysats.core.Chain
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.LedgerRig
import io.github.rexstarbsv.simplysats.core.Secp256k1
import io.github.rexstarbsv.simplysats.core.TestEnv
import io.github.rexstarbsv.simplysats.core.Tx
import io.github.rexstarbsv.simplysats.core.TxBuilder
import io.github.rexstarbsv.simplysats.core.data.AddressBook
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.model.AddressEntry
import io.github.rexstarbsv.simplysats.core.model.ProofState
import io.github.rexstarbsv.simplysats.core.model.Seal
import io.github.rexstarbsv.simplysats.core.payment
import io.github.rexstarbsv.simplysats.core.vm.ImportViewModel
import io.github.rexstarbsv.simplysats.core.vm.SweepViewModel
import java.math.BigInteger

/**
 * A wallet ledger and fake ElectrumX operators over a regtest chain, a sweep network on them (regtest address and key
 * versions), and the fixture services with the ledger's current receive address in place of the fixture's.
 */
class SweepRig(val r: LedgerRig = LedgerRig()) : AutoCloseable {
    val chain = Chain.REGTEST
    val env = TestEnv(seeded = 1)
    val wallet = r.ledger("w1")
    val net = LedgerSweepNetwork(chain, r.service, r.engine(), { r.now })
    private var tag = 7_000

    private val book = object : AddressBook by env.backend {
        override fun receiveAddress(walletId: String): AddressEntry {
            val index = wallet.snapshot().receive.index
            val address = wallet.address(0, index)
            return AddressEntry(io.github.rexstarbsv.simplysats.core.model.Chain.RECEIVE, index.toInt(), address, ProofState.UNUSED, 0,
                Seal("address", "ab".repeat(32)), false)
        }
    }

    val services: Services = Services(env.backend, env.backend, env.backend, book, env.backend, env.backend, env.lock,
        env.services.words, env.seals, secrets = env.backend, clock = env.services.clock).also { it.sweepNet = net }

    fun sweepVm() = SweepViewModel(services)
    fun importVm() = ImportViewModel(services)

    /** A made-up private key and its test network WIF. */
    fun wif(key: BigInteger, compressed: Boolean): String =
        Base58.encodeCheck(byteArrayOf(0xEF.toByte()) + be32(key) + if (compressed) byteArrayOf(1) else ByteArray(0))

    fun be32(k: BigInteger) = ByteArray(32).also { val b = k.toByteArray(); System.arraycopy(b, maxOf(0, b.size - 32), it, 32 - minOf(32, b.size), minOf(32, b.size)) }

    fun key(seed: Long): BigInteger = BigInteger(1, java.security.MessageDigest.getInstance("SHA-256").digest("sweep-key-$seed".toByteArray()))

    fun script(pub: ByteArray) = TxBuilder.p2pkhScript(pub)
    fun pubs(key: BigInteger, compressed: Boolean) = if (compressed) listOf(Secp256k1.pubKey(key)) else listOf(Secp256k1.mulG(key).getEncoded(false), Secp256k1.pubKey(key))

    /** A payment of [sats] to [script], mined in the next block when [mine]. */
    fun pay(script: ByteArray, sats: Long, mine: Boolean = true): Tx {
        val tx = payment(tag++, listOf(script to sats))
        r.rig.add(tx)
        if (mine) r.chain.mine(listOf(tx))
        return tx
    }

    /** Several payments in one block. */
    fun payAll(vararg to: Pair<ByteArray, Long>): List<Tx> {
        val txs = to.map { (s, v) -> payment(tag++, listOf(s to v)).also { r.rig.add(it) } }
        r.chain.mine(txs)
        return txs
    }

    /** The transaction the servers were sent, if any (the one that is not a funding transaction). */
    fun sent(): Tx? = r.rig.knownTxs().lastOrNull { tx -> tx.inputs.any { it.script.size > 40 } }

    fun hex(t: Tx) = Hex.encode(t.serialize())

    override fun close() { r.close() }
}
