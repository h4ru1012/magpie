package com.h4ru.magpie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinksTest {
    @Test fun firstLinkInSharedText() {
        assertEquals("https://youtu.be/abc?si=1", Links.first("제목\nhttps://youtu.be/abc?si=1"))
        assertEquals("https://www.reddit.com/r/a/s/Xy", Links.first("보세요 (https://www.reddit.com/r/a/s/Xy)."))
        assertNull(Links.first("링크 없음"))
        assertEquals("https://en.wikipedia.org/wiki/Magpie_(bird)", Links.first("(https://en.wikipedia.org/wiki/Magpie_(bird))."))
        assertEquals("https://a.com/[1]", Links.first("https://a.com/[1]!"))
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
        assertTrue(Ytdlp.explain(out, "https://www.reddit.com/r/a").startsWith("Reddit 로그인"))
        assertEquals("지원하지 않는 링크입니다", Ytdlp.explain("ERROR: Unsupported URL: x", "https://a.b/"))
    }

    @Test fun hostsOfOddLinks() {
        assertEquals("a.com", Links.host("https://a.com/영상[1080p]|x{y}^%zz.mp4"))
        assertEquals("my_blog.example.com", Links.host("https://my_blog.example.com/a"))
        assertEquals("a.com", Links.host("https://user:pw@A.com:8443?x=https://b.com/"))
        assertEquals("a.com", Links.host("https://a.com\\@b.com/"))
        assertEquals("[::1]", Links.host("http://[::1]:80/a"))
        assertEquals("xn--bj0bj06e.com", Links.host("https://한글.com/a"))
        assertEquals("https://a.com/영상[1080p].mp4", Links.first("보기 https://a.com/영상[1080p].mp4"))
        for (bad in listOf("https:///a", "https://", "https://a b.com/", "ftp://a.com", "https://a%41.com/", "https://a..com/", "https://a.com:x/")) assertNull(bad, Links.host(bad))
    }

    @Test fun shortAddressesUseTheSitesLogin() {
        assertEquals("youtube.com", Links.domain("youtu.be"))
        assertEquals(Site.REDDIT, Site.of("https://redd.it/abc"))
        assertEquals(Site.REDDIT, Site.of("https://v.redd.it/abc"))
        assertEquals(Site.FACEBOOK, Site.of("https://fb.watch/x/"))
        assertNull(Site.of("https://notredd.it/x"))
    }

    @Test fun listOfLinks() {
        val a = "https://a.com/1"; val b = "https://b.com/2"
        assertEquals(listOf(a, b), Links.list("$a\n$b\r\n$a"))
        assertEquals(listOf(a, b), Links.list("1. $a, 2) $b"))
        assertEquals(listOf(a), Links.list("제목 $a 출처 $b"))
        assertEquals(emptyList<String>(), Links.list("없음"))
    }

    @Test fun samePost() {
        fun same(vararg l: String) = assertEquals(l.toList().toString(), 1, l.map(Links::key).distinct().size)
        same("https://youtu.be/jNQXAC9IVRw?si=abc", "https://www.youtube.com/watch?v=jNQXAC9IVRw&t=3s", "https://m.youtube.com/watch?app=desktop&v=jNQXAC9IVRw", "https://youtube.com/shorts/jNQXAC9IVRw")
        same("https://x.com/a/status/123?s=20", "https://fxtwitter.com/b/status/123")
        same("https://www.instagram.com/p/AbC/?igsh=1", "https://instagram.com/p/AbC")
        assertFalse(Links.key("https://a.com/v?id=1") == Links.key("https://a.com/v?id=2"))
    }

    @Test fun wholeAccounts() {
        for (l in listOf("https://www.youtube.com/@NASA", "https://youtube.com/@NASA/videos", "https://www.youtube.com/playlist?list=PL1", "https://www.tiktok.com/@a?lang=ko", "https://x.com/NASA", "https://x.com/i/bookmarks", "https://twitter.com/a_b/likes", "https://www.instagram.com/nasa/")) assertTrue(l, Links.isList(l))
        for (l in listOf("https://www.youtube.com/watch?v=jNQXAC9IVRw&list=PL1", "https://www.youtube.com/@NASA/live", "https://www.tiktok.com/@a/video/1", "https://x.com/a/status/1", "https://x.com/home", "https://x.com/i/status/12", "https://www.instagram.com/p/AbC/", "https://www.instagram.com/reel/AbC/", "https://youtu.be/jNQXAC9IVRw")) assertFalse(l, Links.isList(l))
    }

    @Test fun sharedNames() {
        for (s in listOf("pe.kr", "blogspot.com", "co.kr", "c.kawasaki.jp")) assertTrue(s, Links.shared(s))
        for (s in listOf("a.pe.kr", "naver.com", "city.kawasaki.jp")) assertFalse(s, Links.shared(s))
    }

    @Test fun linksInAText() {
        val text = "[까치] 이 영상 봐 https://youtu.be/aqz-KE-bpKQ 그리고\n사진 (https://x.com/a/status/604341487988576256), 다시 https://youtu.be/aqz-KE-bpKQ?si=x\nhttps://a.com/1 앱 받기 https://play.google.com/store/apps/x https://a.com/"
        assertEquals(listOf(
            Links.Found("https://youtu.be/aqz-KE-bpKQ", "[까치] 이 영상 봐"), Links.Found("https://x.com/a/status/604341487988576256", "그리고 사진"), Links.Found("https://a.com/1", ""),
        ), Links.found(text))
        assertEquals(3, Links.count(text))
        assertEquals(listOf("https://a.com/"), Links.found("여기 https://a.com/").map { it.url })
    }

    @Test fun pastedLinksGather() {
        val a = "https://a.com/1"; val b = "https://b.com/2"
        assertEquals(a, Links.add("", " $a\n"))
        assertEquals(b, Links.add("찾던 말", b))
        assertEquals("$a $b", Links.add(a, b))
        assertEquals("$a $b", Links.add("$a $b", "$b?utm_source=x"))
        assertEquals("$a $b", Links.typed(a, a + b))
        assertEquals(a, Links.typed(a, a + a))
        assertEquals("$a $b", Links.typed("$a ", "$a $b"))
        assertEquals(a + "x", Links.typed(a, a + "x"))
        assertEquals("https://a.com/?u=$b", Links.typed("https://a.com/?u=", "https://a.com/?u=$b"))
    }

    @Test fun linksWithoutSpaceBetween() {
        val a = "https://www.threads.com/share/DuhKUhwYT"
        val b = "https://www.threads.com/share/GJEooepkL"
        assertEquals(listOf(a, b), Links.list(a + b))
        assertEquals(listOf(a, b), Links.found("$a$b 이거").map { it.url })
        for (u in listOf("https://web.archive.org/web/2020/https://a.com/b", "https://a.com/?u=https://b.com/c")) assertEquals(listOf(u), Links.all(u))
    }
}
