// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.model

/** Where the "Receive any amount" choice of the request window is kept, so it is remembered between requests. A plain display preference, not in the vault. */
interface AnyAmountStore {
    fun load(): Boolean
    fun save(on: Boolean)
}

class MemoryAnyAmountStore(var value: Boolean = false) : AnyAmountStore {
    override fun load(): Boolean = value
    override fun save(on: Boolean) { value = on }
}
