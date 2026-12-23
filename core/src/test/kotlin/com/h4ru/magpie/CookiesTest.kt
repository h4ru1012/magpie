package com.h4ru.magpie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CookiesTest {
    @Test fun until() {
        assertEquals(1_792_567_680_000L, Cookies.until("a=b; Domain=.x.com; Expires=Wed, 21 Oct 2026 07:28:00 GMT; Secure", 0))
        assertEquals(6_000L, Cookies.until("a=b; max-age=5", 1_000))
        assertNull(Cookies.until("expires_token=1; Path=/", 0))
    }

    @Test fun ending() {
        val day = 86_400_000L
        assertNull(Cookies.ending("X", null, 0))
        assertNull(Cookies.ending("X", 8 * day, 0))
        assertEquals("X 로그인이 3일 뒤 만료됩니다", Cookies.ending("X", 3 * day + 5, 0))
        assertEquals("X 로그인이 오늘 만료됩니다", Cookies.ending("X", day - 1, 0))
        assertEquals("X 로그인이 만료됐습니다", Cookies.ending("X", 5, 5))
    }

    @Test fun refused() {
        assertTrue(Cookies.refused(Ytdlp.explain("ERROR: [twitter] 1: NSFW tweet requires authentication", "https://x.com/a/status/1", "X")))
        assertTrue(!Cookies.refused("삭제됐거나 볼 수 없는 영상입니다"))
    }
}
