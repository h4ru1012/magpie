package com.h4ru.magpie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinksTest {
    @Test fun firstLinkInSharedText() {
        assertEquals("https://youtu.be/abc?si=1", Links.first("제목\nhttps://youtu.be/abc?si=1"))
        assertEquals("https://www.reddit.com/r/a/s/Xy", Links.first("보세요 (https://www.reddit.com/r/a/s/Xy)."))
        assertNull(Links.first("링크 없음"))
    }

    @Test fun siteMatchesOnlyItsOwnDomain() {
        assertEquals(Site.REDDIT, Site.of("https://old.reddit.com/r/a/comments/1"))
        assertEquals(Site.INSTAGRAM, Site.of("https://www.instagram.com/reel/x/?igsh=1"))
        assertNull(Site.of("https://notreddit.com/r/a"))
        assertNull(Site.of("https://example.com/?u=reddit.com"))
    }

    @Test fun cookieFileKeepsEqualsInValues() {
        val lines = Links.cookieFile("reddit.com", "a=1; b=x=y==", 99).trim().lines()
        assertEquals(".reddit.com\tTRUE\t/\tTRUE\t99\ta\t1", lines[1])
        assertEquals(".reddit.com\tTRUE\t/\tTRUE\t99\tb\tx=y==", lines[2])
    }

    @Test fun explainsLogin() {
        val out = "WARNING: x\nERROR: [Reddit] 1: Account authentication is required. Use --cookies"
        assertTrue(SiteEngine.explain(out, "https://www.reddit.com/r/a").startsWith("Reddit 로그인"))
        assertEquals("지원하지 않는 링크입니다", SiteEngine.explain("ERROR: Unsupported URL: x", "https://a.b/"))
    }
}
