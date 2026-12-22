package com.h4ru.magpie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ListingTest {
    private fun url(n: Int) = "https://a.com/v/$n"
    private fun list(vararg n: Int, group: Int = 0, byFile: Boolean = false) = Listing("t", n.map { Listing.Entry(url(it), "$it", 0, group) }, emptyMap(), 0, 0, byFile)
    private fun seen(vararg n: Int) = n.map { Links.key(url(it)) }
    private fun Listing.new(seen: List<String>, most: Int) = unseen(seen, most).map { it.title.toInt() }

    @Test fun oldPostsThatMoveUpAreNotNew() {
        assertEquals(listOf(9), list(9, 8, 7).new(seen(8, 7, 6), 3))
        // 7 was deleted, so 5 came into the list.
        assertEquals(emptyList<Int>(), list(8, 6, 5).new(seen(8, 7, 6), 3))
        // One pinned on top does not hide what is new.
        assertEquals(listOf(9), list(1, 9, 8).new(seen(1, 8, 7), 3))
        assertEquals(listOf(9, 8, 7), list(9, 8, 7).new(seen(3, 2, 1), 3))
        assertEquals(emptyList<Int>(), list(8, 5, byFile = true).new(seen(8, 7), 30))
    }

    @Test fun aListReadToItsEndMayGrowThere() {
        assertEquals(listOf(4), list(1, 2, 3, 4).new(seen(1, 2, 3), 5000))
        assertTrue(Links.growsAtEnd("https://www.youtube.com/playlist?list=PLabc"))
        assertFalse(Links.growsAtEnd("https://www.youtube.com/playlist?list=UUabc"))
        assertFalse(Links.growsAtEnd("https://www.youtube.com/@bird"))
    }

    @Test fun everyListOfAnAccountCountsForItself() {
        fun e(id: String, more: String = "") = """{"_type":"url","url":"https://www.youtube.com/watch?v=$id","title":"$id"$more}"""
        val l = Listing.read("""{"title":"c","entries":[{"entries":[${e("aaaaaaaaaaa")},${e("bbbbbbbbbbb")}]},{"entries":[${e("ccccccccccc", ""","live_status":"is_live"""")},${e("ddddddddddd")}]}]}""")!!
        assertEquals(listOf("ccccccccccc"), l.unseen(listOf("youtube:aaaaaaaaaaa", "youtube:ddddddddddd"), 2).map { it.title })
        assertEquals(listOf("ccccccccccc"), l.entries.filter { it.waits }.map { it.title })
    }
}
