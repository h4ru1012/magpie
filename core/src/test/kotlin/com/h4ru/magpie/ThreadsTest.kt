package com.h4ru.magpie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ThreadsTest {
    private fun video(n: Int) = """{"image_versions2":{"candidates":[{"url":"https://c.net/cover$n.jpg","width":720}]},"video_versions":[{"url":"https://c.net/v$n-720.mp4","height":720},{"url":"https://c.net/v$n-1080.mp4","height":1080}]}"""
    private fun photo(n: Int) = """{"image_versions2":{"candidates":[{"url":"https://c.net/p$n-s.jpg","width":320},{"url":"https://c.net/p$n.jpg","width":3530}]},"video_versions":null}"""
    private fun page(vararg posts: String) = """<html><script type="application/json" data-x>{"a":1}</script><script type="application/json" data-sjs>{"require":[["x",{"thread_items":[${posts.joinToString(",") { """{"post":$it}""" }}]}]]}</script></html>"""
    private fun post(code: String, rest: String) = """{"code":"$code","user":{"username":"kkachi"},"taken_at":1745971200,"caption":{"text":"첫 줄\n둘째 줄"},$rest}"""

    @Test fun codes() {
        for (u in listOf("https://www.threads.com/@a.b/post/DJDhoQfxb43", "https://www.threads.net/@a.b/post/DJDhoQfxb43/?xmt=x", "https://threads.com/t/DJDhoQfxb43")) {
            assertEquals("DJDhoQfxb43", Threads.code(u)); assertEquals("threads:DJDhoQfxb43", Links.key(u)); assertEquals(true, Threads.isHere(u))
        }
        assertNull(Threads.code("https://www.threads.com/@zuck"))
        assertEquals("https://www.threads.com/t/DJDhoQfxb43", postOf("Threads_DJDhoQfxb43_photo2.webp"))
        assertEquals("https://www.threads.com/t/DHV7v_ivqWD", postOf("Threads_DHV7v_ivqWD_00001.mp4"))
    }

    @Test fun severalParts() {
        val html = page(post("OTHER", """"image_versions2":{"candidates":[]}"""), post("DJDhoQfxb43", """"image_versions2":{"candidates":[{"url":"https://c.net/first.jpg","width":9}]},"carousel_media":[${photo(1)},${video(1)},${photo(2)}]"""))
        val p = Threads.read(html, "DJDhoQfxb43", 720)!!
        assertEquals(listOf("https://c.net/v1-720.mp4"), p.videos)
        assertEquals(listOf("https://c.net/p1.jpg", "https://c.net/p2.jpg"), p.photos)
        assertEquals(Info("Threads", "DJDhoQfxb43", "첫 줄", "kkachi", p.info.date, "첫 줄\n둘째 줄", "https://www.threads.com/@kkachi/post/DJDhoQfxb43"), p.info)
        assertEquals("https://c.net/v1-1080.mp4", Threads.read(html, "DJDhoQfxb43", null)!!.videos.single())
        assertEquals("https://c.net/v1-720.mp4", Threads.read(html, "DJDhoQfxb43", 360)!!.videos.single())
        assertNull(Threads.read(html, "missing", null))
    }

    @Test fun reelsAndWordsOnly() {
        val none = """"image_versions2":{"candidates":[]},"carousel_media":null"""
        val reel = Threads.read(page(post("A", """$none,"text_post_app_info":{"linked_inline_media":${video(7)}}""")), "A", null)!!
        assertEquals(listOf("https://c.net/v7-1080.mp4"), reel.videos)
        val words = Threads.read(page(post("B", """$none,"text_post_app_info":{"linked_inline_media":null}""")), "B", null)!!
        assertEquals(0, words.videos.size + words.photos.size)
    }

    @Test fun sharedLinks() {
        for (u in listOf("https://www.threads.com/share/DuhKUhwYT", "https://www.threads.com/share/GJEooepkL/?x=1")) {
            assertEquals(true, Threads.isShared(u)); assertEquals(true, Threads.isHere(u)); assertNull(Threads.code(u))
        }
        assertEquals(false, Threads.isShared("https://www.threads.com/@share/post/DJDhoQfxb43"))
    }

    @Test fun uprightVideos() {
        fun v(w: Int, h: Int) = """{"url":"https://c.net/$w.mp4","width":$w,"height":$h}"""
        val html = page(post("U", """"image_versions2":{"candidates":[]},"video_versions":[${v(480, 854)},${v(1080, 1920)},${v(720, 1280)}]"""))
        assertEquals("https://c.net/1080.mp4", Threads.read(html, "U", 1080)!!.videos.single())
        assertEquals("https://c.net/720.mp4", Threads.read(html, "U", 720)!!.videos.single())
        assertEquals("https://c.net/480.mp4", Threads.read(html, "U", 360)!!.videos.single())
    }

    @Test fun emojiWrittenAsNumbers() =
        assertEquals("a \uD83C\uDF84 & b", Threads.read(page(post("E", """"image_versions2":{"candidates":[]}""").replace("첫 줄", "a &#127876; &amp; b")), "E", null)!!.info.title)
}
