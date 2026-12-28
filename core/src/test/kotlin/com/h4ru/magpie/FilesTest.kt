package com.h4ru.magpie

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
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

    /** Runs what never really waits. */
    private fun now(block: suspend () -> Unit) {
        var end: Result<Unit>? = null
        block.startCoroutine(Continuation(EmptyCoroutineContext) { end = it })
        end!!.getOrThrow()
    }

    @Test fun aStoppedRecordingBecomesAWholeFile() {
        val dir = Files.createTempDirectory("magpie").toFile()
        fun fresh(vararg names: String) { dir.listFiles()!!.forEach { it.delete() }; names.forEach { dir.resolve(it).writeText("x") } }
        // Stands for ffmpeg: [copies] says whether the sound can stay as it is.
        fun run(sound: Boolean, copies: Boolean) = now { mend(dir, sound) { args -> java.io.File(args.last()).writeText("y"); if (copies || "copy" !in args) 0 else 1 } }
        try {
            fresh("Youtube_a_00001.mp4.part"); run(false, true)
            assertEquals(listOf("Youtube_a_00001.mp4"), finished(dir).map { it.name })
            for (copies in listOf(true, false)) {
                fresh("Youtube_a_00001.mp4.part", "Youtube_a_00001.jpg"); run(true, copies)
                assertEquals(listOf("Youtube_a_00001.m4a"), finished(dir).filter(::isSound).map { it.name })
            }
            fresh("Youtube_a_00001.mp4"); run(true, true)
            assertEquals(1, finished(dir).count(::isSound))
        } finally { dir.deleteRecursively() }
    }

    @Test fun photosAreNamedAfterTheirPost() {
        fun line(vararg v: Pair<String, String>) = Regex("""\{(\w+)!j\}""").replace(Gallery.options("d", false, null).last().removePrefix("prepare:")) { m -> v.toMap()[m.groupValues[1]] ?: "null" }
        val i = Gallery.read(line("category" to "\"bluesky\"", "date" to "\"2026-12-01 10:00:00\"", "title" to "\"\"", "text" to "\"첫 줄\\n둘째\"", "author" to """{"did":"x","handle":"a.bsky.social"}""", "post_id" to "\"3l\"", "id" to "7"), "https://b/1")!!
        assertEquals(Info("Bluesky", "3l", "첫 줄", "a.bsky.social", "20261201", "첫 줄\n둘째", "https://b/1"), i)
        assertEquals(null, Gallery.read("d/a.jpg", ""))
        val dir = Files.createTempDirectory("magpie").toFile()
        try {
            val files = listOf("bluesky_1_a.jpg", "bluesky_2_b.jpg").map { dir.resolve(it).apply { writeText("x") } }
            val r = ready(files, files.associate { it.name to i.copy(id = it.name) }, Info("", ""), Want(naming = Naming.SITE_AUTHOR_TITLE, text = true), dir)
            assertEquals(listOf("Bluesky_a.bsky.social_첫 줄.jpg", "Bluesky_a.bsky.social_첫 줄_2.jpg", "Bluesky_a.bsky.social_첫 줄.txt"), r.map { it.name })
        } finally { dir.deleteRecursively() }
    }

    @Test fun redditPostsHaveAName() {
        val page = """[{"data":{"children":[{"data":{"id":"abc","title":"A &amp; B","author":"who","created_utc":1766448000.0}}]}}]"""
        assertEquals(Info("Reddit", "abc", "A & B", "who", "20251223", "", "u"), Photos.about(listOf(page), "u"))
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

    @Test fun aRecordingIsKeptWhateverItsSound() {
        val dir = Files.createTempDirectory("magpie").toFile()
        try {
            for (works in listOf("aac_adtstoasc", "copy", "aac", "nothing")) {
                dir.listFiles().orEmpty().forEach { it.delete() }
                dir.resolve("a_00001.mp4.part").writeText("x")
                now { mend(dir, false) { args -> if (works == args[args.size - 2] || works == "aac" && "-c:a" in args) { java.io.File(args.last()).writeText("y"); 0 } else 1 } }
                assertEquals(works, listOf("a_00001.mp4"), finished(dir).map { it.name })
            }
        } finally { dir.deleteRecursively() }
    }

    @Test fun namesTellThePost() {
        assertEquals("https://www.youtube.com/watch?v=aqz-KE-bpKQ", postOf("Youtube_aqz-KE-bpKQ_00001.mp4"))
        assertEquals("https://x.com/a_b/status/604341487988576256", postOf("a_b_604341487988576256_2.jpg"))
        assertEquals("https://x.com/i/status/604341487988576256", postOf("Twitter_604341487988576256_photo1.jpg"))
        assertEquals(null, postOf("Twitter_604341487988576256_00001.mp4")) // the number of the video and not of the post
        assertEquals(null, postOf("강의_2.mp4"))
        assertEquals("https://x.com/instagram/status/604341487988576256", postOf("instagram_604341487988576256_1.mp4"))
        for (n in listOf("TikTok_ab_7444444444444444444_2.jpg", "Facebook_abc_1234567890123456_2.mp4")) assertEquals(null, postOf(n))
        assertEquals("https://www.youtube.com/watch?v=aqz-KE-bpKQ", postOf("Youtube_aqz-KE-bpKQ_00001 (2).mp4"))
        assertEquals("Instagram_x (2)", together("Instagram_x_00002 (2).jpg"))
        assertEquals(listOf("Instagram_x", "Instagram_x", "강의_2"), listOf("Instagram_x_00001.jpg", "Instagram_x_00002.mp4", "강의_2.mp4").map(::together))
        assertEquals(listOf(true, true, true, false, false), listOf("a.MP4", "a.jpg", "a.m4a", "a.exe", "a").map(::isMedia))
    }

    @Test fun chaptersAndCovers() {
        val dir = java.nio.file.Files.createTempDirectory("magpie").toFile()
        try {
            fun put(vararg names: String) = names.forEach { java.io.File(dir, it).writeText(it) }
            put("Y_a_00001_cover.jpg")
            assertEquals(emptyList<String>(), results(dir, false, true).map { it.name })
            put("Y_a_00001.mp4", "Y_a_00001_ch001.mp4", "Y_a_00002.mp4")
            assertEquals(listOf("Y_a_00001.mp4", "Y_a_00002.mp4", "Y_a_00001_cover.jpg"), results(dir, false, true).map { it.name })
            put("Y_a_00001_ch002.mp4")
            val split = results(dir, false, true)
            assertEquals(listOf("Y_a_00001_ch001.mp4", "Y_a_00001_ch002.mp4", "Y_a_00002.mp4", "Y_a_00001_cover.jpg"), split.map { it.name })
            // Broken off in the middle: the whole one is kept too.
            assertTrue("Y_a_00001.mp4" in results(dir, false, false).map { it.name })
            val infos = mapOf("00001" to Info("Youtube", "a", "제목", chapters = listOf("처음", "끝/뒤")), "00002" to Info("Youtube", "b", "제목"))
            fun names(n: Naming) = ready(split, infos, Info("", ""), Want(naming = n), dir).map { it.name }
            assertEquals(listOf("제목_01 처음.mp4", "제목_02 끝 뒤.mp4", "제목_2.mp4", "제목_표지.jpg"), names(Naming.TITLE))
            assertEquals(listOf("Y_a_00001_01 처음.mp4", "Y_a_00001_02 끝 뒤.mp4", "Y_a_00002.mp4", "Y_a_00001_표지.jpg"), names(Naming.ID))
        } finally { dir.deleteRecursively() }
    }
}
