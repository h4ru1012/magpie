package com.h4ru.magpie.desktop

import com.h4ru.magpie.Folders
import com.h4ru.magpie.Kind
import com.h4ru.magpie.Places
import com.h4ru.magpie.Want
import com.h4ru.magpie.ui.Filter
import com.h4ru.magpie.ui.Item
import com.h4ru.magpie.ui.Kept
import com.h4ru.magpie.ui.Shelf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShelfTest {
    private fun item(url: String, title: String, who: String? = null) = Item(url, Want()).apply { this.title = title; account = who; files = listOf(Kept(url, "a.mp4", Kind.VIDEO, 5)) }
    private val all = listOf(
        item("https://youtu.be/a", "가", "NASA"), item("https://www.youtube.com/watch?v=b", "NASA  나"), item("https://x.com/kkachi/status/12", "K  다"),
        item("https://m.youtube.com/watch?v=c", "라", "까치"), item("file:x", "마"),
    )
    private fun shelf(f: Folders, vararg path: String, filter: Filter = Filter()) = Shelf.of(all, f, path.toList(), filter)
    private fun names(s: Shelf) = s.folders.map { it.name to it.items.size }

    @Test fun foldersFollowTheSetting() {
        assertEquals(emptyList<Any>() to 5, shelf(Folders.NONE, "youtube.com").let { names(it) to it.items.size })
        assertEquals(listOf("YouTube" to 3, "X" to 1, "기타" to 1), names(shelf(Folders.SITE)))
        assertEquals("YouTube" to 3, shelf(Folders.SITE, "youtube.com", "NASA").let { it.title to it.items.size })
        assertEquals(listOf("NASA" to 2, "까치" to 1), names(shelf(Folders.AUTHOR, "youtube.com")))
        assertEquals("NASA" to 2, shelf(Folders.AUTHOR, "youtube.com", "NASA").let { it.title to it.items.size })
        assertEquals(listOf("계정 모름" to 1), names(shelf(Folders.AUTHOR, "")))
        assertEquals("계정 모름" to 1, shelf(Folders.AUTHOR, "", "").let { it.title to it.items.size })
    }

    @Test fun whatIsEmptyByNowIsLeft() {
        assertEquals(emptyList<String>(), shelf(Folders.AUTHOR, "reddit.com", "a").path)
        assertEquals(listOf("youtube.com"), shelf(Folders.AUTHOR, "youtube.com", "gone").path)
        assertEquals(5, shelf(Folders.AUTHOR, Shelf.ALL).items.size)
    }

    @Test fun findingLooksInsideTheOpenFolder() {
        val f = Filter(author = "NASA")
        assertEquals(2, shelf(Folders.AUTHOR, filter = f).items.size)
        assertEquals(1, shelf(Folders.AUTHOR, "youtube.com", filter = Filter("라")).items.size)
        assertEquals(0, shelf(Folders.AUTHOR, "x.com", filter = f).items.size)
        val i = item("https://a.com/1", "제목").apply { words = "본문에만 있는 말" }
        assertEquals(true to false, Filter("본문에만").has(i) to Filter("없는말").has(i))
    }

    @Test fun accountsOfOldItems() {
        assertEquals("NASA", Places.author("https://x.com/NASA/status/1", "나사  글"))
        assertEquals("kim", Places.author("https://x.com/i/status/1", "@kim  글"))
        assertEquals("a.b", Places.author("https://www.tiktok.com/@a.b/video/1", null))
        assertNull(Places.author("https://www.reddit.com/r/a/comments/1", "Reddit  글"))
        assertNull(Places.author("https://a.com/1", "제목만 있음"))
    }
}
