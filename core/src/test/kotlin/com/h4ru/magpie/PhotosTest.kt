package com.h4ru.magpie

import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotosTest {
    private fun media(type: String, id: String, status: String, extra: String = "") =
        """{"type":"$type","id_str":"$id","media_url_https":"https://pbs.twimg.com/media/$id.jpg","expanded_url":"https://x.com/a/status/$status/$type/1"$extra}"""
    private val video = ""","video_info":{"variants":[{"content_type":"video/mp4","bitrate":1,"url":"https://video.twimg.com/v.mp4"}]}"""
    private fun tweet(media: String, more: String = "") =
        """{"data":{"r":{"rest_id":"1","legacy":{"full_text":"hi","entities":{"media":[$media]},"extended_entities":{"media":[$media]}}$more}}}"""

    @Test fun mixedTweetGivesBoth() {
        val r = TweetParser.parse(tweet(media("photo", "P1", "1") + "," + media("video", "V1", "1", video) + "," + media("photo", "P2", "1")), "1") as ParseResult.Found
        assertEquals(1, r.videos.size)
        assertEquals(listOf("https://pbs.twimg.com/media/P1?format=jpg&name=orig", "https://pbs.twimg.com/media/P2?format=jpg&name=orig"), r.photos)
    }

    @Test fun ownPhotoBeatsAQuotedVideo() {
        val quoted = ""","quoted":{"rest_id":"2","m":[${media("video", "V9", "2", video)}]}"""
        val r = TweetParser.parse(tweet(media("photo", "P1", "1"), quoted), "1") as ParseResult.Found
        assertEquals(0, r.videos.size)
        assertEquals(1, r.photos.size)
    }

    private fun post(data: String) = """[{"data":{"children":[{"kind":"t3","data":{$data}}]}},{"data":{"children":[]}}]"""

    @Test fun redditGalleryKeepsItsOrder() {
        val p = post(""""gallery_data":{"items":[{"media_id":"b"},{"media_id":"a"},{"media_id":"c"}]},"media_metadata":{
            "a":{"e":"Image","m":"image/png","s":{"u":"x"}},"b":{"e":"Image","m":"image/jpg","s":{"u":"x"}},
            "c":{"e":"AnimatedImage","m":"image/gif","s":{"gif":"https://i.redd.it/c.gif?a=1&amp;s=2"}}}""")
        assertEquals(listOf("https://i.redd.it/b.jpg", "https://i.redd.it/a.png", "https://i.redd.it/c.gif?a=1&s=2"), Photos.reddit(p))
    }

    @Test fun redditSinglePhotoCrosspostAndVideo() {
        val one = """"url_overridden_by_dest":"https://i.redd.it/z.jpeg""""
        assertEquals(listOf("https://i.redd.it/z.jpeg"), Photos.reddit(post(one)))
        assertEquals(listOf("https://i.redd.it/z.jpeg"), Photos.reddit(post(""""url":"/r/a/","crosspost_parent_list":[{$one}]""")))
        assertEquals(emptyList<String>(), Photos.reddit(post(""""url_overridden_by_dest":"https://v.redd.it/abc"""")))
        assertEquals(emptyList<String>(), Photos.reddit("<html>whoa there</html>"))
    }

    @Test fun redditPostThatIsALink() {
        val url = "https://www.reddit.com/r/a/comments/1/b/"
        fun linked(data: String) = Photos.linked(listOf("{}", post(data)), url)
        assertEquals("https://imgur.com/a/x?a=1&b=2", linked(""""url_overridden_by_dest":"https://imgur.com/a/x?a=1&amp;b=2""""))
        assertEquals("https://imgur.com/a/x", linked(""""url":"/r/a/","crosspost_parent_list":[{"url":"https://imgur.com/a/x"}]"""))
        assertNull(linked(""""url_overridden_by_dest":"https://v.redd.it/abc""""))
        assertNull(linked(""""url":"https://www.reddit.com/r/a/comments/1/b/""""))
        assertNull(Photos.linked(emptyList(), url))
    }

    @Test fun pagesComeOutOfTheOutput() {
        val p = Pages()
        assertFalse(p.take("[twitter] 1: Downloading GraphQL JSON"))
        assertTrue(p.take("[twitter] Dumping request to https://x.com/a"))
        assertTrue(p.take(Base64.getEncoder().encodeToString("{\"a\":1}".toByteArray())))
        assertFalse(p.take("ERROR: No video"))
        assertEquals(listOf("{\"a\":1}"), p.all)
    }

    @Test fun sitesAsTyped() {
        assertEquals("www.redgifs.com", Links.site("https://www.redgifs.com/watch/a?b=c"))
        assertEquals("vimeo.com", Links.site(" vimeo.com "))
        assertNull(Links.site("hello world"))
        assertEquals("redgifs.com", Links.domain("www.redgifs.com"))
        assertEquals("naver.com", Links.domain("tv.naver.com"))
        assertEquals("cda.pl", Links.domain("www.cda.pl"))
        assertEquals("nhl.ru", Links.domain("m.nhl.ru"))
        assertEquals("site.co.kr", Links.domain("www.site.co.kr"))
        // Different owners: a login at one must not reach the other.
        assertEquals("shop.pe.kr", Links.domain("www.shop.pe.kr"))
        assertEquals("a.me.uk", Links.domain("x.a.me.uk"))
        assertEquals("me.github.io", Links.domain("me.github.io"))
        assertEquals("pe.kr", Links.domain("pe.kr"))
        assertEquals("city.kawasaki.jp", Links.domain("www.city.kawasaki.jp"))
        assertEquals("b.c.kawasaki.jp", Links.domain("a.b.c.kawasaki.jp"))
        assertEquals("127.0.0.1", Links.domain("127.0.0.1"))
        assertEquals("localhost", Links.domain("localhost"))
    }

    @Test fun onePhotoThatIsGoneDoesNotStopTheOthers() {
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { x ->
            x.responseHeaders.add("Content-Type", "image/jpeg")
            when (x.requestURI.path) {
                "/ok" -> { x.sendResponseHeaders(200, 3); x.responseBody.write(ByteArray(3)) }
                "/cut" -> { x.sendResponseHeaders(200, 9); x.responseBody.write(ByteArray(3)) }
                else -> x.sendResponseHeaders(404, -1)
            }
            x.close()
        }
        server.start()
        val dir = java.nio.file.Files.createTempDirectory("magpie").toFile()
        try {
            val at = "http://127.0.0.1:${server.address.port}"
            assertEquals(listOf("a_photo2.jpg"), Photos.fetch(listOf("$at/gone", "$at/ok", "$at/cut"), dir, "a", {}) {}.map { it.name })
            assertEquals(listOf("a_photo2.jpg"), finished(dir).map { it.name })
            assertTrue(runCatching { Photos.fetch(listOf("$at/gone"), dir, "b", {}) {} }.isFailure)
        } finally { server.stop(0); dir.deleteRecursively() }
    }
}
