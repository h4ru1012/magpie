package com.h4ru.magpie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WantTest {
    @Test fun keptAsJson() {
        for (w in listOf(Want(), Want(true, null, true, 200, 300, true, true, true, true, 500, Naming.DATE_TITLE, Folders.AUTHOR), Want(from = 0)))
            assertEquals(w, Want.of(org.json.JSONObject(w.json().toString())))
    }

    @Test fun times() {
        assertEquals(200, Want.seconds("3:20"))
        assertEquals(3723, Want.seconds("1:02:03"))
        assertEquals(90, Want.seconds(" 90 "))
        for (bad in listOf("", "a", "1:2:3:4", "3:200", "-1", "99999999999999999999")) assertNull(bad, Want.seconds(bad))
        assertEquals("3:20", Want.clock(200))
        assertEquals("1:02:03", Want.clock(3723))
    }

    @Test fun options() {
        val o = Ytdlp.pairs(Ytdlp.options(Want(height = 720, subs = true, from = 5, to = 9, rate = 300), "out"))
        assertTrue("--download-sections" to "*5-9" in o && "--limit-rate" to "300K" in o)
        assertTrue(o.any { it.first == "-S" && it.second!!.startsWith("res:720") } && o.any { it.first == "--embed-subs" })
        assertTrue("--match-filters" to "!is_live" in o)
    }

    @Test fun names() {
        val i = Info("Youtube", "x", "a/b: \"c\"?  d.", "누구", "20261222")
        assertEquals("a b c d.mp4", i.fileName("Youtube_x_00001.mp4", Naming.TITLE))
        assertEquals("20261222_a b c d.mp4", i.fileName("Youtube_x_00001.mp4", Naming.DATE_TITLE))
        assertEquals("Youtube/누구", i.folder(Folders.AUTHOR))
        assertEquals("k.mp4", i.copy(title = " ").fileName("k.mp4", Naming.DATE_TITLE))
        assertEquals("_con", Info.safe("con", 80))
        assertEquals("etc", Info.safe("../etc", 80))
        assertTrue(Info.safe("가".repeat(300), 300).toByteArray().size <= 200)
        assertEquals(false, Info.safe("😀".repeat(60), 79).last().isHighSurrogate())
    }

    @Test fun aboutAFile() {
        val l = Ytdlp.read("""MAGPIEINFO|00001|{"id":"x","title":"t","uploader":null,"channel":"c","extractor_key":"Youtube"}""") as Ytdlp.Line.About
        assertEquals("00001", l.number)
        assertEquals(Info("Youtube", "x", "t", "c"), l.info)
    }
}
