package com.h4ru.magpie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TweetParserTest {
    private fun media(id: String, tweet: String) = """{"id_str":"$id","expanded_url":"https://x.com/a/status/$tweet/video/1",
        "media_url_https":"https://pbs.twimg.com/$id.jpg","type":"video","video_info":{"duration_millis":4266,"variants":[
        {"content_type":"application/x-mpegURL","url":"https://video.twimg.com/$id.m3u8"},
        {"bitrate":2176000,"content_type":"video/mp4","url":"https://video.twimg.com/$id-hi.mp4"},
        {"bitrate":256000,"content_type":"video/mp4","url":"https://video.twimg.com/$id-lo.mp4"}]}}"""

    private fun tweet(id: String, media: String, extra: String = "") =
        """{"__typename":"Tweet","rest_id":"$id","core":{"user_results":{"result":{"rest_id":"9","core":{"screen_name":"bird"}}}},
        "details":{"full_text":"hi"},"media_entities2":[$media]$extra}"""

    private fun byId(t: String) = """{"data":{"tweet_result_by_rest_id":{"rest_id":"1","result":$t}}}"""

    @Test fun links() {
        assertEquals("123", TweetParser.tweetId("https://x.com/a_b/status/123?s=46&t=zz"))
        assertEquals("123", TweetParser.tweetId("look https://twitter.com/i/web/status/123"))
        assertEquals("123", TweetParser.tweetId("https://mobile.twitter.com/a/status/123/video/1"))
        assertEquals("123", TweetParser.tweetId("https://x.com/i/status/123"))
        assertNull(TweetParser.tweetId("https://x.com/home"))
        assertEquals("123", TweetParser.tweetId("x.com/a/status/123"))
        assertEquals("123", TweetParser.tweetId("https://fxtwitter.com/a/status/123"))
        assertEquals("123", TweetParser.tweetId("글 https://t.co/abc https://x.com/a/status/123"))
        assertNull(TweetParser.tweetId("https://www.fedex.com/track/status/123"))
        assertNull(TweetParser.tweetId("https://a.com/?u=https://x.com/a/status/123"))
        assertNull(TweetParser.tweetId("https://youtu.be/abc 출처 https://x.com/a/status/123"))
    }

    @Test fun picksBestMp4OfEveryVideo() {
        val r = TweetParser.parse(byId(tweet("1", media("10", "1") + "," + media("11", "1"))), "1") as ParseResult.Found
        assertEquals(listOf("https://video.twimg.com/10-hi.mp4", "https://video.twimg.com/11-hi.mp4"), r.videos.map { it.url })
        assertEquals("bird", r.author)
        assertEquals("hi", r.text)
    }

    @Test fun ownVideoBeatsQuotedAndQuotedIsFallback() {
        val quoted = ""","quoted":${tweet("2", media("20", "2"))}"""
        val own = TweetParser.parse(byId(tweet("1", media("10", "1"), quoted)), "1") as ParseResult.Found
        assertEquals(listOf("10"), own.videos.map { it.mediaId })
        val fallback = TweetParser.parse(byId(tweet("1", "", quoted)), "1") as ParseResult.Found
        assertEquals(listOf("20"), fallback.videos.map { it.mediaId })
    }

    @Test fun wordsOfAQuotedTweetAreNotTaken() {
        val quoted = """"quoted_status_result":{"result":{"rest_id":"2","legacy":{"full_text":"other"}}}"""
        val t = """{"rest_id":"1",$quoted,"media":[${media("10", "1")}],"legacy":{"full_text":"mine",${quoted.replace("_result", "_x")}}}"""
        assertEquals("mine", (TweetParser.parse(byId(t), "1") as ParseResult.Found).text)
        val none = """{"rest_id":"1",$quoted,"media":[${media("10", "1")}]}"""
        assertNull((TweetParser.parse(byId(none), "1") as ParseResult.Found).text)
    }

    @Test fun ignoresVideosOfReplies() {
        val thread = """{"entries":[${tweet("1", "")},${tweet("3", media("30", "3"))}]}"""
        assertEquals(ParseResult.NoVideo, TweetParser.parse(thread, "1"))
    }

    @Test fun videoInsideCardString() {
        val card = org.json.JSONObject.quote("""{"media_entities":{"13_1":${media("40", "x")}}}""")
        val r = TweetParser.parse(byId(tweet("1", "", ""","card":{"value":{"string_value":$card}}""")), "1")
        assertTrue(r is ParseResult.Found)
    }

    @Test fun blockedAndUnrelated() {
        val gate = """{"data":{"tweet_result_by_rest_id":{"rest_id":"1","result":{"__typename":"TweetUnavailable","reason":"NsfwLoggedOut"}}}}"""
        assertEquals(ParseResult.Blocked("NsfwLoggedOut"), TweetParser.parse(gate, "1"))
        assertEquals(ParseResult.NotHere, TweetParser.parse("""{"data":{}}""", "1"))
        assertEquals(ParseResult.NotHere, TweetParser.parse("nope", "1"))
    }

    @Test fun otherAddressesOfXLeadToX() {
        assertEquals("https://x.com/a/status/123?s=20", TweetParser.onX("https://fxtwitter.com/a/status/123?s=20"))
        assertEquals("https://x.com/a/status/123/video/2", TweetParser.onX("https://www.vxtwitter.com/a/status/123/video/2"))
        for (same in listOf("https://x.com/a/status/123", "https://mobile.twitter.com/a/status/123", "https://fxtwitter.com/a", "https://youtu.be/a")) assertEquals(same, TweetParser.onX(same))
    }

    @Test fun aLongTweetComesWholeAndUnescaped() {
        val quoted = """"quoted_status_result":{"result":{"rest_id":"2","note_tweet":{"note_tweet_results":{"result":{"text":"other"}}}}}"""
        fun t(note: String) = """{"rest_id":"1",$quoted,"media":[${media("10", "1")}],$note"legacy":{"full_text":"Q&amp;A &lt;3 lo…"}}"""
        assertEquals("Q&A <3 lo…", (TweetParser.parse(byId(t("")), "1") as ParseResult.Found).text)
        assertEquals("Q&A long", (TweetParser.parse(byId(t(""""note_tweet":{"note_tweet_results":{"result":{"text":"Q&amp;A long"}}},""")), "1") as ParseResult.Found).text)
    }
}
