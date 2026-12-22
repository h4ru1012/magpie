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
        assertTrue(Gallery.after(true, "", "https://www.reddit.com/r/a/comments/1/b/", "https://imgur.com/a/x"))
    }

    @Test fun onlyWholeFilesCount() {
        val dir = java.nio.file.Files.createTempDirectory("magpie").toFile()
        try {
            val whole = listOf("Generic_a_00001.mp4", "Generic_b_00002.flv", "imgur_1_photo.part1.jpg")
            val broken = listOf(
                "Generic_a_00003.mp4.part", "Generic_a_00003.mp4.ytdl", "Generic_a_00003.mp4.part-Frag12", "Generic_a_00003.mp4.part-Frag12.part",
                "Generic_a_00004.f137.mp4", "Generic_a_00004.fhls-1.2.m4a", "Generic_a_00005.temp.mp4",
            )
            (whole + broken).forEach { java.io.File(dir, it).writeText("x") }
            java.io.File(dir, "empty.mp4").createNewFile()
            assertEquals(whole, finished(dir).map { it.name })
        } finally { dir.deleteRecursively() }
    }
}
