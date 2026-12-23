// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vm

/**
 * Minimal observable state holder, so view models stay plain JVM code.
 *
 * [update] is a read-modify-write and more than one thread performs it: at the restore scan a progress
 * poll writes from an IO thread every two seconds while the scan thread writes its result from another.
 * Unsynchronised, the stale copy could win and put `scanRunning` back to true with `scanPercent` at 0,
 * after which every path out refuses on its own guard, there is no back arrow, and the only way on is
 * to abandon the restore and retype every word (sweep finding D2).
 *
 * So the read and the write happen under one lock. Listeners are called OUTSIDE it: a listener that
 * reads the state, or updates it, must not be able to deadlock against the thread that woke it.
 */
abstract class Store<S>(initial: S) {
    private val lock = Any()

    @Volatile
    private var current: S = initial

    var state: S
        get() = current
        protected set(value) {
            synchronized(lock) {
                if (stale) return
                current = value
            }
            fire()
        }

    /** Counts the wipes. Work started before a wipe sees a different count and writes nothing after it. */
    private var wipes = 0
    private val started = ThreadLocal<Int?>()

    /**
     * Runs long work (network, Argon2id, signing) that may still be running when the screen goes off. A [markWiped] while it
     * runs turns every later state write from that work into nothing, so a result that arrives after the wipe cannot put
     * the screen back the way it was (rc3 review, sibling of the 31 setup fixes).
     */
    protected fun <T> work(block: () -> T): T {
        val outer = started.get()
        if (outer == null) started.set(synchronized(lock) { wipes })
        try {
            return block()
        } finally {
            if (outer == null) started.remove()
        }
    }

    /** True inside [work] once a wipe has happened since it started. Check it before holding a secret or a resource. */
    protected val stale: Boolean
        get() = started.get()?.let { synchronized(lock) { it != wipes } } ?: false

    /** Called first by a wipe: work still running stops writing state from here on. */
    protected fun markWiped() {
        synchronized(lock) { wipes++ }
    }

    /** The wipe's own write, which always lands, whatever thread it comes from. */
    protected fun reset(value: S) {
        synchronized(lock) { current = value }
        fire()
    }

    private val listeners = mutableListOf<() -> Unit>()

    fun subscribe(listener: () -> Unit): () -> Unit {
        synchronized(lock) { listeners.add(listener) }
        return { synchronized(lock) { listeners.remove(listener) } }
    }

    private fun fire() {
        val now = synchronized(lock) { listeners.toList() }
        now.forEach { it() }
    }

    protected fun update(change: (S) -> S) {
        synchronized(lock) {
            if (stale) return
            current = change(current)
        }
        fire()
    }

    /** Changes the state only if [test] holds for it, in one step under the lock; false when it did not (or the work is stale). Two calls cannot both pass the same test. */
    protected fun updateIf(test: (S) -> Boolean, change: (S) -> S): Boolean {
        synchronized(lock) {
            if (stale || !test(current)) return false
            current = change(current)
        }
        fire()
        return true
    }
}
