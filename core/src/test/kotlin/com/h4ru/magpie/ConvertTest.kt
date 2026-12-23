package com.h4ru.magpie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConvertTest {
    private val said = """
  Duration: 00:01:40.50, start: 0.000000, bitrate: 2000 kb/s
  Stream #0:0[0x1](und): Video: h264 (High) (avc1 / 0x31637661), yuv420p(tv, bt709), 1920x1080 [SAR 1:1 DAR 16:9], 1900 kb/s, 29.97 fps, 29.97 tbr
      Side data:
        displaymatrix: rotation of -90.00 degrees
  Stream #0:1[0x2](und): Audio: aac (LC)"""

    @Test fun facts() = Facts.read(said).run {
        assertEquals(100.5, seconds, 0.01); assertEquals(1080, width); assertEquals(1920, height); assertEquals(29.97, fps, 0.001); assertTrue(sound)
        assertEquals(0, Facts.read("Duration: 00:00:01.00\nStream #0:1: Video: mjpeg, 500x500, 90k tbr (attached pic)\nStream #0:0: Audio: aac").width)
    }

    @Test fun shrinking() {
        val o = Convert.shrink("a", "b", Facts(100.0, 1920, 1080, 30.0, true), 10)!!
        assertTrue(o.toString(), "648k" in o && o.any { it.startsWith("scale=-2:480") })
        assertNull(Convert.shrink("a", "b", Facts(7200.0, 1920, 1080, 30.0, true), 10))
    }

    @Test fun accounts() {
        val l = Listing.gallery("""[twitter][warning] slow
[
  [2, {"category":"twitter","tweet_id":5}],
  [3, "https://pbs.twimg.com/a", {"category":"twitter","tweet_id":5,"author":{"name":"nasa"},"content":"hi\nyou"}],
  [3, "https://pbs.twimg.com/b", {"category":"twitter","tweet_id":6,"author":{"name":"nasa"},"content":""}]
]""")
        assertEquals(listOf("https://x.com/i/status/5", "https://x.com/i/status/6"), l.entries.map { it.url })
        assertEquals("nasa", l.title)
        assertTrue(Listing.gallery("[gallery-dl][error] Unsupported URL").entries.isEmpty())
        assertEquals("https://x.com/nasa/media", Gallery.whole("https://x.com/nasa?s=1"))
        assertEquals("https://x.com/i/bookmarks", Gallery.whole("https://x.com/i/bookmarks"))
    }

    @Test fun listing() {
        val l = Listing.read("""WARNING: x
{"title":"c","entries":[{"_type":"playlist","entries":[{"_type":"url","url":"https://youtu.be/jNQXAC9IVRw","title":"a","duration":19.0},{"_type":"url","url":"https://youtu.be/jNQXAC9IVRx","title":null}]}]}""")!!
        assertEquals(listOf("a", "https://youtu.be/jNQXAC9IVRx"), l.entries.map { it.title })
        val one = Listing.read("""{"title":"v","duration":10,"formats":[{"height":1080,"vcodec":"avc1","acodec":"none","filesize":5000},{"height":1080,"vcodec":"vp9","acodec":"none","filesize":9000},{"height":360,"width":640,"vcodec":"avc1","acodec":"mp4a","tbr":8},{"vcodec":"none","acodec":"mp4a.40.2","filesize":700}]}""")!!
        assertEquals(5700L, one.size(null)); assertEquals(10000L, one.size(720)); assertEquals(700L, one.sound); assertEquals(5700L, one.size(1080))
    }

    @Test fun trimmingMakesTheSizeEven() {
        assertTrue("scale=trunc(iw/2)*2:trunc(ih/2)*2" in Convert.trim("a", "b", 5, 10, true))
        assertTrue("-vf" !in Convert.trim("a", "b", 5, 10, false))
    }
}
