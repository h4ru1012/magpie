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
}
