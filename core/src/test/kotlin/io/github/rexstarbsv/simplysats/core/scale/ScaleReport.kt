// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.scale

import java.io.File
import java.lang.management.ManagementFactory

/**
 * The opt-in switch and the results file of the scale tests. The long runs switch on with the Gradle property
 * `-PsimplysatsScale=1` (or the environment variable SIMPLYSATS_SCALE=1 or SCALE_LONG=1 read by the Gradle script), which
 * the build forwards to the test JVM as the system property `simplysats.scale`, because the test JVM does not see
 * SIMPLYSATS_* variables itself. Results are one JSON line per run in `build/scale/results.jsonl`.
 */
object ScaleReport {
    val long: Boolean get() = System.getProperty("simplysats.scale") == "1"

    private val file = File("build/scale/results.jsonl")

    fun record(test: String, vararg fields: Pair<String, Any?>) {
        val body = fields.joinToString(",") { (k, v) -> "\"$k\":" + (if (v is Number || v is Boolean) v.toString() else "\"$v\"") }
        file.parentFile.mkdirs()
        file.appendText("{\"test\":\"$test\",\"long\":$long,$body}\n")
    }

    private val threads = com.sun.management.ThreadMXBean::class.java.cast(ManagementFactory.getThreadMXBean())

    fun allocated(): Long = threads.getThreadAllocatedBytes(Thread.currentThread().id)

    /** Heap in use after a collection, in bytes. */
    fun heapUsed(): Long {
        repeat(3) { System.gc() }
        val r = Runtime.getRuntime()
        return r.totalMemory() - r.freeMemory()
    }
}
