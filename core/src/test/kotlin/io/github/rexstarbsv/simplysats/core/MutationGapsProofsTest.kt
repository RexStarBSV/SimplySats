// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.WatchOnlyScan.Complete
import io.github.rexstarbsv.simplysats.core.WatchOnlyScan.State
import io.github.rexstarbsv.simplysats.core.electrum.Reply
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** Tests written for survivors of the hand-written mutants in tools/mutants (the id is in the name). */
class MutationGapsProofsTest {

    private val account = Bip32.fromSeed(ByteArray(32) { (it * 13 + 1).toByte() })
        .derivePath(listOf(44 + Bip32.HARDENED, Bip32.HARDENED, Bip32.HARDENED))
    private val xpub = account.xpub()
    private val version = Address.P2PKH_TESTNET

    private fun script(chain: Long, index: Long) = TxBuilder.p2pkhScript(account.child(chain).child(index).pubKey)
    private val other = byteArrayOf(0x76, 0xa9.toByte(), 0x14) + ByteArray(20) { 9 } + byteArrayOf(0x88.toByte(), 0xac.toByte())

    private fun rig(block: (TestChain, ChainRig) -> Unit) {
        val chain = TestChain(Chain.REGTEST.startStore())
        ChainRig(chain).use { block(chain, it) }
    }

    @Test
    fun `PROOF21 a proof that does not fold, served for a coin below the pack, leaves it unproven`() = rig { chain, fake ->
        val early = payment(40, listOf(script(0, 2) to 7_000L))
        val filler = payment(41, listOf(other to 1L))
        fake.add(early, filler)
        val height = chain.mine(listOf(early, filler))
        repeat(2_100 - height) { chain.mine(emptyList()) }
        val pack = HeaderStore(2_051, chain.store.headersFrom(2_051))
        val ladder = listOf(0, 1_000, 2_000).map { chain.store.header(it)!!.hash() }
        val bent = fake.merkleJson(early.txidHex()) { it[0] = "11".repeat(32) }
        fake.lie = { m, p, _ ->
            when {
                m == ChainRig.HEADERS -> Reply.Error(2)
                m == ChainRig.MERKLE && p[0] == early.txidHex() -> Reply.Result(bent)
                else -> null
            }
        }
        HeaderFeedFake { chain.store.header(it) }.use { headers ->
            val scan = WatchOnlyScan(fake.source(), pack, xpub, version, older = OlderHeaders(ladder, pack) to headers.headers)
            val r = assertIs<Complete>(scan.pass())
            assertEquals(State.UNPROVEN, r.coins.single().state)
            assertEquals(0L, r.confirmedSats)
        }
        fake.lie = { m, _, _ -> if (m == ChainRig.HEADERS) Reply.Error(2) else null }
        HeaderFeedFake { chain.store.header(it) }.use { headers ->
            val scan = WatchOnlyScan(fake.source(), pack, xpub, version, older = OlderHeaders(ladder, pack) to headers.headers)
            assertEquals(State.CONFIRMED, assertIs<Complete>(scan.pass()).coins.single().state)
        }
    }

    @Test
    fun `PROOF22 a 64-byte transaction that spends a held coin is never proven by a path, a longer one is`() = rig { chain, fake ->
        val fundSmall = payment(50, listOf(script(0, 2) to 40_000L))
        val fundBig = payment(51, listOf(script(0, 3) to 40_000L))
        val tiny = spending(listOf(fundSmall.txidHex() to 0), listOf(byteArrayOf(0x51, 0x51, 0x51) to 1L))
        val long = spending(listOf(fundBig.txidHex() to 0), listOf(other to 1L))
        assertEquals(64, tiny.serialize().size)
        assertEquals(true, long.serialize().size > 64)
        fake.add(fundSmall, fundBig, tiny, long)
        chain.mine(listOf(fundSmall, fundBig))
        chain.mine(listOf(tiny, long))
        val held = setOf("${fundSmall.txidHex()}:0", "${fundBig.txidHex()}:0")
        val scan = WatchOnlyScan(fake.source(), chain.store, xpub, version, random = java.util.Random(5), proveSpendsOf = { held })
        val r = assertIs<Complete>(scan.pass())
        assertEquals(State.CONFIRMED, r.transactions.single { it.txid == long.txidHex() }.state)
        assertEquals(State.UNPROVEN, r.transactions.single { it.txid == tiny.txidHex() }.state)
    }
}
