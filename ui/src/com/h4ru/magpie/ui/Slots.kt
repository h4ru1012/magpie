package com.h4ru.magpie.ui

import kotlinx.coroutines.delay

/** Lets [limit] downloads run at once, in the order they came. The limit may change at any time. */
class Slots(private val limit: () -> Int) {
    private val waiting = ArrayDeque<Any>()
    private var active = 0

    suspend fun <T> use(block: suspend () -> T): T {
        val me = Any()
        synchronized(waiting) { waiting.addLast(me) }
        try {
            while (!enter(me)) delay(200)
        } catch (e: Throwable) {
            synchronized(waiting) { waiting.remove(me) }
            throw e
        }
        try { return block() } finally { synchronized(waiting) { active-- } }
    }

    /** Gives the place to another download while [block] waits for the user. */
    suspend fun <T> outside(block: suspend () -> T): T {
        synchronized(waiting) { active-- }
        try { return block() } finally { synchronized(waiting) { active++ } }
    }

    private fun enter(me: Any): Boolean = synchronized(waiting) {
        if (waiting.first() !== me || active >= limit().coerceAtLeast(1)) return false
        waiting.removeFirst()
        active++
        true
    }
}
