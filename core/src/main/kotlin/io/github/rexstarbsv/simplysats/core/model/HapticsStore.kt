// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.model

/** Where the vibration on/off choice is kept, so it survives a restart. The app keeps it in its preferences. */
interface HapticsStore {
    fun load(): Boolean
    fun save(on: Boolean)
}

class MemoryHapticsStore(var value: Boolean = true) : HapticsStore {
    override fun load(): Boolean = value
    override fun save(on: Boolean) { value = on }
}
