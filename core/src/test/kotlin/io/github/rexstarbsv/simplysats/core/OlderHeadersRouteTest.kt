// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.WatchOnlyScan.Complete
import io.github.rexstarbsv.simplysats.core.WatchOnlyScan.State
import io.github.rexstarbsv.simplysats.core.electrum.Reply
import io.github.rexstarbsv.simplysats.core.ledger.HeaderService
import io.github.rexstarbsv.simplysats.core.ledger.HeaderStart
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A segment of older headers is asked of the operator that served the proof, on that proof's own circuit; no circuit carries
 * the segments of two buckets; the header feeds are asked only when that fails, and each fetch on a group of its own; and a
 * segment taken is kept, so a restart does not ask for it again.
 */
class OlderHeadersRouteTest {

    private val account = Bip32.fromSeed(ByteArray(32) { (it * 13 + 1).toByte() })
        .derivePath(listOf(44 + Bip32.HARDENED, Bip32.HARDENED, Bip32.HARDENED))
    private val xpub = account.xpub()
    private val version = Address.P2PKH_TESTNET
    private fun script(chain: Long, index: Long) = TxBuilder.p2pkhScript(account.child(chain).child(index).pubKey)

    private class World(val chain: TestChain, val fake: ChainRig, val pack: HeaderStore, val ladder: List<ByteArray>,
                        val early: Tx, val late: Tx)

    /** Two coins on different operators, one in the first segment (1 to 1,000) and one in the second (1,001 to 2,000), a pack from 2,051. */
    private fun world(): World {
        val chain = TestChain(Chain.REGTEST.startStore())
        val fake = ChainRig(chain)
        val ids = (0L..19L).toList()
        val a = ids.first()
        val b = ids.first { fake.spreader.primary(Address.p2pkh(account.child(0).child(it).pubKey, version)).id !=
            fake.spreader.primary(Address.p2pkh(account.child(0).child(a).pubKey, version)).id }
        val early = payment(41, listOf(script(0, a) to 7_000L))
        val late = payment(42, listOf(script(0, b) to 9_000L))
        fake.add(early, late)
        chain.mine(listOf(early))
        while (chain.store.tipHeight < 1_499) chain.mine(emptyList())
        chain.mine(listOf(late))
        while (chain.store.tipHeight < 2_100) chain.mine(emptyList())
        val pack = HeaderStore(2_051, chain.store.headersFrom(2_051))
        val ladder = listOf(0, 1_000, 2_000).map { chain.store.header(it)!!.hash() }
        return World(chain, fake, pack, ladder, early, late)
    }

    private fun service(files: MemoryFiles, w: World) =
        HeaderService(Chain.REGTEST, files, { emptyList() }, { HeaderStore(2_051, w.chain.store.headersFrom(2_051)) }, { w.ladder })

    private fun segmentRequests(w: World) = w.fake.requests.filter { it.method == ChainRig.HEADERS }

    @Test
    fun `a segment is asked of the operator that served the proof, on its circuit, and no circuit carries two buckets' segments`() {
        val w = world()
        HeaderFeedFake { w.chain.store.header(it) }.use { feed ->
            val scan = WatchOnlyScan(w.fake.source(), w.pack, xpub, version, older = OlderHeaders(w.ladder, w.pack) to feed.headers,
                random = java.util.Random(3))
            val r = assertIs<Complete>(scan.pass())
            assertEquals(setOf(State.CONFIRMED), r.coins.map { it.state }.toSet())
            assertEquals(emptyList(), feed.paths.toList(), "a header feed was asked although the operator served the segments")
            val asked = segmentRequests(w)
            assertEquals(listOf(1L, 1_001L), asked.map { it.params[0] as Long }.sorted())
            for (req in asked) {
                val txid = if (req.params[0] == 1L) w.early.txidHex() else w.late.txidHex()
                val proof = w.fake.requests.single { it.method == ChainRig.MERKLE && it.first == txid }
                assertEquals(proof.host, req.host)
                assertEquals(proof.circuit.token, req.circuit.token)
            }
            assertTrue(asked.map { it.circuit.token }.toSet().size == 2, "two buckets shared one circuit for their segments")
            assertTrue(asked.map { it.host }.toSet().size == 2)
        }
    }

    @Test
    fun `the header feeds are the fallback, each fetch on a group of its own`() {
        val w = world()
        w.fake.lie = { m, _, _ -> if (m == ChainRig.HEADERS) Reply.Error(2) else null }
        val tags = ArrayList<String>()
        HeaderFeedFake { w.chain.store.header(it) }.use { real ->
            val tagging = object : HeaderFeed {
                override val bytesRead: Long get() = real.headers.bytesRead
                override fun tipHeight() = real.headers.tipHeight()
                override fun batchOn(start: Int, parentHash: ByteArray, limit: Int, kind: EgressPolicy.TrafficKind) =
                    real.headers.batchOn(start, parentHash, limit, kind)
                override fun withIdentity(tag: String): HeaderFeed {
                    tags += tag
                    return this
                }
            }
            val scan = WatchOnlyScan(w.fake.source(), w.pack, xpub, version, older = OlderHeaders(w.ladder, w.pack) to tagging,
                random = java.util.Random(4))
            val r = assertIs<Complete>(scan.pass())
            assertEquals(setOf(State.CONFIRMED), r.coins.map { it.state }.toSet())
            assertEquals(2, real.paths.size)
            assertEquals(2, tags.size)
            assertEquals(2, tags.toSet().size, "one group for two fetches")
            assertTrue(tags.all { it.length == 16 })
        }
    }

    @Test
    fun `a segment taken is kept, and a restart asks for it no more`() {
        val w = world()
        val files = MemoryFiles()
        val first = assertIs<HeaderStart.Ready>(service(files, w).start())
        HeaderFeedFake { w.chain.store.header(it) }.use { feed ->
            val r = assertIs<Complete>(WatchOnlyScan(w.fake.source(), first.store, xpub, version, older = assertNotNull(first.older) to feed.headers).pass())
            assertEquals(setOf(State.CONFIRMED), r.coins.map { it.state }.toSet())
        }
        assertEquals(2, segmentRequests(w).size)
        assertTrue(files.names("headers").count { it.contains("-older-") } == 2)

        // a restart: a new service over the same files, a new scan, nothing fetched again
        val second = assertIs<HeaderStart.Ready>(service(files, w).start())
        HeaderFeedFake { w.chain.store.header(it) }.use { feed ->
            val r = assertIs<Complete>(WatchOnlyScan(w.fake.source(), second.store, xpub, version, older = assertNotNull(second.older) to feed.headers).pass())
            assertEquals(setOf(State.CONFIRMED), r.coins.map { it.state }.toSet())
            assertEquals(emptyList(), feed.paths.toList())
        }
        assertEquals(2, segmentRequests(w).size, "a segment was asked for again after a restart")
    }

    @Test
    fun `a damaged or swapped segment file is not trusted, the segment is fetched again`() {
        val w = world()
        val files = MemoryFiles()
        val first = assertIs<HeaderStart.Ready>(service(files, w).start())
        HeaderFeedFake { w.chain.store.header(it) }.use { feed ->
            assertIs<Complete>(WatchOnlyScan(w.fake.source(), first.store, xpub, version, older = assertNotNull(first.older) to feed.headers).pass())
        }
        val name = files.names("headers").first { it.endsWith("-older-1") }
        val bytes = assertNotNull(files.read("headers/$name"))
        bytes[200] = (bytes[200].toInt() xor 1).toByte()
        files.write("headers/$name", bytes)
        val second = assertIs<HeaderStart.Ready>(service(files, w).start())
        val before = segmentRequests(w).size
        HeaderFeedFake { w.chain.store.header(it) }.use { feed ->
            val r = assertIs<Complete>(WatchOnlyScan(w.fake.source(), second.store, xpub, version, older = assertNotNull(second.older) to feed.headers).pass())
            assertEquals(setOf(State.CONFIRMED), r.coins.map { it.state }.toSet())
        }
        assertEquals(before + 1, segmentRequests(w).size, "only the damaged segment was fetched again")
    }
}
