package com.h4ru.magpie

/** Keeps requests with the user's X account apart. X locks accounts that ask like a machine. */
object Pace {
    private const val GAP = 4000L
    private var next = 0L

    /** How long to wait before the next one. */
    @Synchronized fun wait(now: Long): Long {
        val at = maxOf(now, next)
        next = at + GAP
        return at - now
    }

    /** How long to rest after [bytes] in [ms], so that it is no more than [rate] KB a second; 0 is no limit. */
    fun rest(bytes: Long, ms: Long, rate: Int): Long = if (rate <= 0) 0 else (bytes * 1000 / (rate * 1024L) - ms).coerceAtLeast(0)
}
