// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vm

/** Minimal observable state holder, so view models stay plain JVM code. */
abstract class Store<S>(initial: S) {
    var state: S = initial
        protected set(value) {
            field = value
            listeners.toList().forEach { it() }
        }

    private val listeners = mutableListOf<() -> Unit>()

    fun subscribe(listener: () -> Unit): () -> Unit {
        listeners.add(listener)
        return { listeners.remove(listener) }
    }

    protected fun update(change: (S) -> S) {
        state = change(state)
    }
}
