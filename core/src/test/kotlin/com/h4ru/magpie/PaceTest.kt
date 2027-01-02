package com.h4ru.magpie

import org.junit.Assert.assertEquals
import org.junit.Test

class PaceTest {
    @Test fun restsForTheLimit() {
        assertEquals(0L, Pace.rest(1_000_000, 0, 0))
        assertEquals(1000L, Pace.rest(500 * 1024, 0, 500))
        assertEquals(400L, Pace.rest(500 * 1024, 600, 500))
        assertEquals(0L, Pace.rest(500 * 1024, 2000, 500)) // slower than that anyway
    }
}
