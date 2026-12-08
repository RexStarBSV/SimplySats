// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import io.github.rexstarbsv.simplysats.core.Endpoint
import io.github.rexstarbsv.simplysats.core.electrum.ServerCheckResult
import io.github.rexstarbsv.simplysats.core.electrum.ServerWhy
import io.github.rexstarbsv.simplysats.core.net.MemoryNetworkStore
import io.github.rexstarbsv.simplysats.core.net.NetworkSettings
import io.github.rexstarbsv.simplysats.core.vm.ServersViewModel

/** The "Minimum independent sources" and "Your own servers" states of the Network screen, from the real view model over scripted answers. */
object GalleryServers {
    private val whys = mapOf(
        "offline" to ServerWhy.OFFLINE, "no-route" to ServerWhy.NO_ROUTE, "unreachable" to ServerWhy.UNREACHABLE,
        "timeout" to ServerWhy.TIMEOUT, "pin" to ServerWhy.PIN_MISMATCH, "not-electrum" to ServerWhy.NOT_ELECTRUM,
        "no-chain" to ServerWhy.NO_CHAIN, "tip" to ServerWhy.TIP_MISMATCH, "behind" to ServerWhy.BEHIND, "history" to ServerWhy.HISTORY_FAILED,
    )

    val states: List<String> = listOf(
        "min-warning", "min-one", "servers-typed", "servers-set", "servers-two", "servers-onion", "servers-pinned",
        "servers-problem-address", "servers-problem-plain", "servers-problem-pin", "servers-problem-pin-tls",
        "servers-problem-duplicate", "servers-testing", "servers-test-ok",
    ) + whys.keys.map { "servers-test-$it" } + listOf("servers-only-warning", "servers-only-needs-one", "servers-only-on", "servers-only-locked")

    private const val PIN = "70ded2ee13d587e7a371d02a85c56451987155db3f312cb827c1b09f93f2d77b"

    fun drive(session: AppSession, state: String?) {
        if (state == null || state !in states) return
        val settings = NetworkSettings(store = MemoryNetworkStore())
        val result: ServerCheckResult = whys[state.removePrefix("servers-test-")]?.let { ServerCheckResult.Failed(it) }
            ?: ServerCheckResult.Passed(944_321, 120)
        val vm = ServersViewModel(settings) {
            if (state == "servers-testing") Thread.sleep(600_000)
            result
        }
        session.servers = vm
        val onion = Endpoint.onionFor(ByteArray(32) { (it * 3 + 7).toByte() })
        fun add(address: String, pin: String = "") { vm.editAddress(address); vm.editPin(pin); vm.add() }
        fun one() = add("electrum.example.org:50002")
        fun two() { one(); add("node.example.net") }
        when (state) {
            "min-warning" -> vm.setMinSources(1)
            "min-one" -> { vm.setMinSources(1); vm.confirm() }
            "servers-typed" -> { vm.editAddress("electrum.example.org:50002"); vm.editPin(PIN) }
            "servers-set" -> one()
            "servers-two" -> two()
            "servers-onion" -> add("tcp://$onion")
            "servers-pinned" -> add("selfsigned.example.org", PIN)
            "servers-problem-address" -> add("localhost")
            "servers-problem-plain" -> add("tcp://electrum.example.org")
            "servers-problem-pin" -> add("electrum.example.org", "abcd")
            "servers-problem-pin-tls" -> add("tcp://$onion", PIN)
            "servers-problem-duplicate" -> { one(); one() }
            "servers-only-warning" -> { two(); vm.setOnlyMine(true) }
            "servers-only-needs-one" -> { one(); vm.setOnlyMine(true) }
            "servers-only-on" -> { two(); vm.setOnlyMine(true); vm.confirm() }
            "servers-only-locked" -> { one(); vm.setMinSources(1); vm.confirm(); vm.setOnlyMine(true); vm.confirm(); vm.setMinSources(2) }
            else -> {
                one()
                val id = vm.state.servers.first().id
                if (state == "servers-testing") Thread { vm.test(id) }.apply { isDaemon = true }.start() else vm.test(id)
            }
        }
    }
}
