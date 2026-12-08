// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.model

/** How old the last proven figures are, in the one unit that reads best: "3 hours", "40 minutes". Rounds down. */
data class Age(val unit: AgeUnit, val count: Int) {
    enum class AgeUnit { SECONDS, MINUTES, HOURS, DAYS }

    companion object {
        fun of(millis: Long): Age {
            val seconds = maxOf(0L, millis) / 1000
            return when {
                seconds < 90 -> Age(AgeUnit.SECONDS, seconds.toInt())
                seconds < 90 * 60 -> Age(AgeUnit.MINUTES, (seconds / 60).toInt())
                seconds < 36 * 3600 -> Age(AgeUnit.HOURS, (seconds / 3600).toInt())
                else -> Age(AgeUnit.DAYS, (seconds / 86_400).toInt())
            }
        }
    }
}
