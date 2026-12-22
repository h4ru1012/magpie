package com.h4ru.magpie

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FilesTest {
    @Test fun onlyRealCopiesAreDropped() {
        val dir = Files.createTempDirectory("magpie").toFile()
        try {
            val a = ByteArray(20_000)
            val files = listOf("1" to a, "2" to a.copyOf().also { it[19_999] = 1 }, "3" to a, "4" to ByteArray(5))
                .map { (n, b) -> dir.resolve(n).apply { writeBytes(b) } }
            assertEquals(listOf("1", "2", "4"), withoutCopies(files).map { it.name })
        } finally { dir.deleteRecursively() }
    }

    @Test fun xAndRedditAreNotAskedTwice() {
        assertFalse(Gallery.after(true, "", "https://x.com/a/status/12"))
        assertFalse(Gallery.after(true, "", "https://www.reddit.com/r/a/comments/1/b/"))
        assertFalse(Gallery.after(false, "", "https://x.com/a/status/12"))
        assertTrue(Gallery.after(false, "", "https://www.reddit.com/r/a/comments/1/b/"))
        assertTrue(Gallery.after(true, "", "https://www.instagram.com/p/1/"))
    }
}
