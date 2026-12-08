// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.electrum

import io.github.rexstarbsv.simplysats.core.Bip32
import io.github.rexstarbsv.simplysats.core.ExtendedFormat
import io.github.rexstarbsv.simplysats.core.Keygen
import java.util.Random

object Sample {
    const val WORDS = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
    val SECRET = ByteArray(32) { it.toByte() }
    val account: Bip32 by lazy { Keygen.account(WORDS, "") }
    val xpub: String by lazy { account.xpub() }
    val watch: Bip32 by lazy { ExtendedFormat.parseXpub(xpub) }

    fun receive(n: Int) = (0 until n).map { Keygen.address(watch, 0, it.toLong()) }
    fun change(n: Int) = (0 until n).map { Keygen.address(watch, 1, it.toLong()) }
}

/** Three operators on fake hosts, a fake clock that sleeping advances, and an engine over them. */
class Rig(
    val world: World,
    behaviors: Map<Int, Behavior> = emptyMap(),
    withChecker: Boolean = true,
    val operatorCount: Int = 3,
    engineConfig: EngineConfig = EngineConfig(),
    spreadConfig: SpreadConfig = SpreadConfig(),
) {
    val clock = FakeClock()
    val sleeps = ArrayList<Long>()
    val operators = List(operatorCount) { Operator("op$it", listOf(Endpoint("op$it.invalid", 50002))) }
    val servers = (0 until operatorCount).associate { "op$it.invalid" to FakeServer(world, behaviors[it] ?: Behavior.HONEST) }
    val net = FakeNet(clock, servers)
    val spreader = Spreader(operators, Sample.SECRET, spreadConfig, Random(11))
    val engine = LookupEngine(
        net, spreader, engineConfig, { clock.ms }, { sleeps += it; clock.ms += it }, Random(12),
        if (withChecker) TestChecker(world.roots) else null,
    )

    /** An address from the sample wallet whose routine operator is op[i]. */
    fun addressFor(i: Int, skip: Int = 0): String =
        (Sample.receive(60) + Sample.change(60)).filter { spreader.primary(it).id == "op$i" }[skip]
}
