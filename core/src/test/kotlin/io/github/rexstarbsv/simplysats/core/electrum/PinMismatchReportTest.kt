// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.electrum

import io.github.rexstarbsv.simplysats.core.txFromHex
import io.github.rexstarbsv.simplysats.core.Broadcaster
import io.github.rexstarbsv.simplysats.core.ExtendedFormat
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.Json
import io.github.rexstarbsv.simplysats.core.Transport
import io.github.rexstarbsv.simplysats.core.Tx
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A certificate that is not an endpoint's pin is said even when another endpoint of the same operator serves. */
class PinMismatchReportTest {

    private val badPin = listOf("00".repeat(32))

    @Test
    fun `a lookup flags the operator whose first endpoint showed another key, although its second one answered`() {
        val rig = Rig(World().seal(), operatorCount = 2)
        val two = Operator("two", listOf(Endpoint("bad.invalid", 50002, pins = badPin), Endpoint("op0.invalid", 50002)))
        val spreader = Spreader(listOf(two, rig.operators[1]), Sample.SECRET, SpreadConfig(), Random(5))
        val net = object : ElectrumTransport {
            override fun open(endpoint: Endpoint, circuit: Circuit): ElectrumConnection =
                if (endpoint.host == "bad.invalid") throw Transport.PinMismatch("lookup") else rig.net.open(endpoint, circuit)
        }
        val engine = LookupEngine(net, spreader, EngineConfig(), { rig.clock.ms }, { rig.clock.ms += it }, Random(6), null)
        val address = Sample.receive(40).first { spreader.primary(it).id == "two" }
        val report = engine.lookup(listOf(address), Purpose.ROUTINE)
        assertIs<OperatorAnswer.Answered>(report.answers.getValue(address).single())
        assertTrue("two" in report.flagged, "the mismatch was kept quiet")
    }

    @Test
    fun `a broadcast says which operator showed another key although the send went on`() {
        val raw = "01000000021111111111111111111111111111111111111111111111111111111111111111000000000100ffffffff222222" +
            "22222222222222222222222222222222222222222222222222222222220300000003515253feffffff02e803000000000000" +
            "1976a914abababababababababababababababababababab88ac000000000001000007006a047465737420a10700"
        val tx = txFromHex(raw)
        val txid = tx.txidHex()
        val ops = listOf(
            Operator("opA", listOf(Endpoint("bad.invalid", 50002, pins = badPin), Endpoint("opA.invalid", 50002))),
            Operator("opB", listOf(Endpoint("opB.invalid", 50002))),
        )
        val net = object : ElectrumTransport {
            override fun open(endpoint: Endpoint, circuit: Circuit): ElectrumConnection {
                if (endpoint.host == "bad.invalid") throw Transport.PinMismatch("lookup")
                return object : ElectrumConnection {
                    override fun exchange(request: ByteArray, timeoutMs: Long, maxResponseBytes: Int): ByteArray {
                        val req = Json.parse(request) as Map<*, *>
                        val result = if (req["method"] == "server.version") """["FakeX 1.0","1.4"]""" else "\"$txid\""
                        return """{"jsonrpc":"2.0","id":${req["id"]},"result":$result}""".toByteArray()
                    }
                    override fun close() {}
                }
            }
        }
        val sent = Broadcaster(net, ops, Random(1), ElectrumClient.Limits()) { _, _ -> }
            .send(tx, listOf(ExtendedFormat.Coin(5000, Hex.decode("76a914" + "cd".repeat(20) + "88ac")), ExtendedFormat.Coin(2_100_000_000_000_000, Hex.decode("51"))))
        assertEquals(setOf("opA", "opB"), sent.via.toSet())
        assertEquals(setOf("opA"), sent.pinMismatch)
    }
}
