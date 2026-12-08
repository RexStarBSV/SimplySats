// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vm

import io.github.rexstarbsv.simplysats.core.Endpoint
import io.github.rexstarbsv.simplysats.core.bridge.BridgeProbe
import io.github.rexstarbsv.simplysats.core.bridge.BridgeUrl
import io.github.rexstarbsv.simplysats.core.net.NetworkSettings

sealed interface BridgeTest {
    data object None : BridgeTest
    data object Testing : BridgeTest
    data class Done(val probe: BridgeProbe) : BridgeTest
}

/** [field] is what is typed; [saved] the address of the bridge in use, or null (the default: none). */
data class BridgeState(
    val field: String = "",
    val saved: String? = null,
    val problem: BridgeUrl.Problem? = null,
    val test: BridgeTest = BridgeTest.None,
)

/**
 * "Add your own relay bridge": one address field, Add, Test and Remove. Off unless the user adds one. [probe] asks the
 * bridge's header endpoints ([RelayBridge.probe] in the app); it blocks, so the screen runs [test] off the main thread.
 */
class BridgeViewModel(private val settings: NetworkSettings, private val probe: (Endpoint) -> BridgeProbe) :
    Store<BridgeState>(BridgeState(saved = settings.bridge?.display())) {

    @Synchronized
    fun edit(text: String) = update { it.copy(field = text, problem = null, test = BridgeTest.None) }

    /** Keeps the typed address as the bridge when it passes the rules; else says why not. */
    @Synchronized
    fun add() {
        when (val r = settings.setBridge(state.field)) {
            is BridgeUrl.Result.Ok -> update { it.copy(field = "", saved = r.endpoint.display(), problem = null, test = BridgeTest.None) }
            is BridgeUrl.Result.Refused -> update { it.copy(problem = r.problem, test = BridgeTest.None) }
        }
    }

    /** Asks the typed address (or the bridge in use, when nothing is typed) what it serves. Nothing is saved. */
    fun test() {
        val endpoint: Endpoint = synchronized(this) {
            val text = state.field.ifBlank { state.saved.orEmpty() }
            when (val r = BridgeUrl.parse(text)) {
                is BridgeUrl.Result.Refused -> { update { it.copy(problem = r.problem, test = BridgeTest.None) }; return }
                is BridgeUrl.Result.Ok -> r.endpoint.also { update { s -> s.copy(problem = null, test = BridgeTest.Testing) } }
            }
        }
        val result = try {
            probe(endpoint)
        } catch (e: RuntimeException) {
            BridgeProbe.Failed(io.github.rexstarbsv.simplysats.core.bridge.BridgeWhy.UNREACHABLE)
        }
        settings.noteProbe(endpoint, result)
        synchronized(this) { update { it.copy(test = BridgeTest.Done(result)) } }
    }

    @Synchronized
    fun remove() {
        if (settings.removeBridge()) update { BridgeState() }
        else update { it.copy(problem = BridgeUrl.Problem.STORAGE_BUSY) }
    }
}
