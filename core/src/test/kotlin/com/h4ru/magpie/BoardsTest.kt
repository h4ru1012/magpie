package com.h4ru.magpie

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BoardsTest {
    private fun page(url: String) = Boards.find(url)?.page

    @Test fun addresses() {
        assertEquals("https://www.fmkorea.com/10686882334", page("https://m.fmkorea.com/best/10686882334?x=1"))
        assertEquals("https://bbs.ruliweb.com/best/board/300143/read/77845180", page("https://m.ruliweb.com/best/board/300143/read/77845180?page=2"))
        assertEquals("https://mlbpark.donga.com/mp/b.php?b=bullpen&id=202612240120790143&m=view", page("https://mlbpark.donga.com/mp/b.php?id=202612240120790143&p=1&b=bullpen&m=view"))
        assertEquals("https://m.slrclub.com/v/free/41828459", page("https://www.slrclub.com/bbs/vx2.php?id=free&page=2&no=41828459"))
        assertEquals("https://t.me/telegram/457?embed=1&mode=tme", page("https://t.me/s/telegram/457"))
        assertEquals("ji6zzUZwNIuLS", Boards.find("https://giphy.com/gifs/no-ji6zzUZwNIuLS")?.id)
        for (u in listOf("https://www.fmkorea.com/best", "https://velog.io/@a/posts", "https://t.me/telegram", "https://note.com/someone", "https://example.com/12345678")) assertNull(u, Boards.find(u))
    }

    @Test fun oneKeyForAllAddresses() {
        assertEquals(Links.key("https://www.fmkorea.com/best/10686882334"), Links.key("https://m.fmkorea.com/10686882334"))
        assertEquals(Links.key("https://bbs.ruliweb.com/best/board/300143/read/77845180"), Links.key("https://m.ruliweb.com/community/board/300143/read/77845180?a=1"))
    }

    @Test fun onlyWhatTheWriterPutThere() {
        val html = """<html><meta property="og:title" content="제목 &amp; 하나 : 클리앙"/><img src="/logo.png">
            <span class="nickname"> <span title="까치">까치</span></span><span>2026-12-24 10:57</span>
            <div class="post_article"><div><p>첫 줄<br>둘째 줄</p><!-- <img src="/hidden.jpg"> -->
            <img src="data:image/gif;base64,AA" data-original="//a.net/1.jpg?x=1&amp;y=2"><img class="emoticon" src="/e.png"><img src="/s.gif" width="16" height="16">
            <img src='/2.png'><img src="/2.png"></div>
            <video poster="/p.jpg"><source src="//a.net/v.mp4" type="video/mp4"></video><iframe src="https://www.youtube.com/embed/5H6Ct3xbvD8"></iframe><iframe src="https://ads.example.com/a"></iframe>
            </div><div class="comment"><img src="/comment.jpg"></div></html>"""
        val p = Boards.read(html, Boards.find("https://www.clien.net/service/board/park/19314363")!!)
        assertEquals("Clien_park-19314363", p.name)
        assertEquals(listOf("https://a.net/1.jpg?x=1&y=2", "https://www.clien.net/2.png"), p.photos)
        assertEquals(listOf("https://a.net/v.mp4", "https://www.youtube.com/embed/5H6Ct3xbvD8"), p.videos)
        assertEquals(Info("Clien", "park-19314363", "제목 & 하나", "까치", "20261224", "첫 줄\n둘째 줄", "https://www.clien.net/service/board/park/19314363"), p.info)
    }

    @Test fun largestPictures() {
        fun first(url: String, html: String) = Boards.read(html, Boards.find(url)!!).photos.single()
        assertEquals("https://t1.kakaocdn.net/a/b.jpg", first("https://brunch.co.kr/@@eW0/94", """<div id="ArticleView" class="x"><img src="//img1.kakaocdn.net/thumb/R1280x0/?fname=http://t1.kakaocdn.net/a/b.jpg"></div>"""))
        assertEquals("https://btcdn.etoland.co.kr/static/a.webp", first("https://etoland.co.kr/b/etohumor07/view/%EA%B8%88-9685004", """<div class="view-content"><img src="https://btcdn.etoland.co.kr/optimize/w_920,q_90/https://btcdn.etoland.co.kr/static/a.webp"></div>"""))
    }

    @Test fun kinds() {
        val f = File.createTempFile("kind", null)
        try {
            fun kind(vararg b: Int): String? { f.writeBytes(ByteArray(12) { b.getOrElse(it) { 0 }.toByte() }); return Photos.kind(f) }
            assertEquals("jpg", kind(0xFF, 0xD8, 0xFF, 0xE0)); assertEquals("png", kind(0x89, 0x50, 0x4E, 0x47)); assertNull(kind(0x3C, 0x68))
        } finally { f.delete() }
    }

    @Test fun oneAddressForEachVideo() {
        val p = Boards.read("""<div class="post_article"><video poster="/p.jpg"><source src="/a.mp4"><source src="/a.webm"></video><video src="http://b.net/b.mp4"><source src="/b2.mp4"></video><video data-src="/c.mp4"></video></div>""", Boards.find("https://www.clien.net/service/board/park/1")!!)
        assertEquals(listOf("https://www.clien.net/a.mp4", "https://b.net/b.mp4", "https://www.clien.net/c.mp4"), p.videos)
    }

    /** Android refuses anything else in a release build. */
    @Test fun onlyEncryptedAddresses() {
        assertEquals("https://giphy.com/gifs/no-ji6zzUZwNIuLS", page("http://giphy.com/gifs/no-ji6zzUZwNIuLS"))
        assertEquals(listOf("https://a.net/1.jpg"), Boards.read("""<div class="post_article"><img src="http://a.net/1.jpg"></div>""", Boards.find("http://www.clien.net/service/board/park/1")!!).photos)
    }
}
