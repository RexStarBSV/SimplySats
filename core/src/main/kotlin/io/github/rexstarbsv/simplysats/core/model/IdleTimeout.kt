// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.model

/** How long the app may sit in front, unlocked, without a touch or key press before it locks itself. There is no "never". */
enum class IdleTimeout(val minutes: Int) {
    MIN_1(1), MIN_2(2), MIN_5(5), MIN_10(10), MIN_15(15);

    val millis: Long get() = minutes * 60_000L

    companion object {
        val DEFAULT = MIN_5
    }
}

/** Where the idle lock time is kept, so it survives a restart. The app keeps it in its preferences. */
interface IdleTimeoutStore {
    fun load(): IdleTimeout
    fun save(timeout: IdleTimeout)
}

class MemoryIdleTimeoutStore(var value: IdleTimeout = IdleTimeout.DEFAULT) : IdleTimeoutStore {
    override fun load(): IdleTimeout = value
    override fun save(timeout: IdleTimeout) { value = timeout }
}
