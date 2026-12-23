package com.h4ru.magpie.ui

import androidx.compose.runtime.mutableStateListOf
import kotlinx.coroutines.delay

/** Lets [limit] downloads run at once, in the order they came or were put in. The limit may change at any time. */
class Slots(private val limit: () -> Int) {
    private val waiting = mutableStateListOf<Any>()
    private var active = 0

    /** [me] is whose turn it is, for [place] and [move]. */
    suspend fun <T> use(me: Any = Any(), block: suspend () -> T): T {
        synchronized(this) { waiting.add(me) }
        try {
            while (!enter(me)) delay(200)
        } catch (e: Throwable) {
            synchronized(this) { waiting.remove(me) }
            throw e
        }
        try { return block() } finally { synchronized(this) { active-- } }
    }

    /** Gives the place to another download while [block] waits for the user. */
    suspend fun <T> outside(block: suspend () -> T): T {
        synchronized(this) { active-- }
        try { return block() } finally { synchronized(this) { active++ } }
    }

    /** The how manyth in the queue, 0 when not in it. */
    fun place(me: Any) = waiting.toList().indexOfFirst { it === me } + 1

    /** To the front of the queue, or to its end. */
    @Synchronized fun move(me: Any, front: Boolean) { if (waiting.remove(me)) waiting.add(if (front) 0 else waiting.size, me) }

    @Synchronized private fun enter(me: Any): Boolean {
        if (waiting.first() !== me || active >= limit().coerceAtLeast(1)) return false
        waiting.removeAt(0)
        active++
        return true
    }
}
