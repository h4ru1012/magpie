package com.h4ru.magpie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YtdlpTest {
    private val url = "https://x.com/a/status/1"

    @Test fun lockedAccountIsNotAMissingLogin() {
        val text = Ytdlp.explain("ERROR: [twitter] 1: Error(s) while querying API: Authorization: Denied by access control: " +
            "To protect our users from spam and other malicious activity, this account is temporarily locked. " +
            "Please log in to https://twitter.com to unlock your account.", url, "X")
        assertTrue(text, text.startsWith("X에서 계정을 잠시 잠갔습니다"))
    }

    @Test fun expiredLoginSaysSo() {
        val text = Ytdlp.explain("ERROR: [twitter] 1: Error(s) while querying API: Could not authenticate you; please report", url, "X")
        assertTrue(text, text.startsWith("X 로그인이 만료됐습니다"))
    }

    @Test fun missingLoginAsksForIt() {
        val text = Ytdlp.explain("ERROR: [twitter] 1: NSFW tweet requires authentication. Use --cookies", url, "X")
        assertTrue(text, text.startsWith("X 로그인이 필요합니다"))
    }

    @Test fun aBlockedSiteIsNotATemporaryFailure() {
        val text = Ytdlp.explain("ERROR: [generic] Unable to download webpage: ('Connection aborted.', ConnectionResetError(10054, 'x'))", "https://a.com/1")
        assertTrue(text, text.startsWith("연결이 중간에 끊겼습니다"))
    }

    @Test fun aFullDiskIsNotTriedAgain() {
        val text = Ytdlp.explain("ERROR: unable to download video data: [Errno 28] No space left on device", "https://a.com/1")
        assertEquals("남은 공간이 부족합니다", text)
        assertTrue(!Ytdlp.passing(text))
    }

    @Test fun soundOnly() {
        val o = Ytdlp.options(Want(sound = true), "out")
        assertTrue("-x" in o && "--merge-output-format" !in o)
        assertTrue("-x" !in Ytdlp.options(Want(), "out"))
        assertEquals("mp3>mp3/m4a", Ytdlp.pairs(o).toMap()["--audio-format"])
        assertEquals("out", Ytdlp.pairs(o).last().second)
    }

    @Test fun uploaderIsGone() {
        val out = "ERROR: [youtube] a: Video unavailable. The YouTube account associated with this video has been terminated."
        assertEquals("삭제됐거나 볼 수 없는 영상입니다", Ytdlp.explain(out, "https://youtu.be/a"))
    }

    @Test fun reasonOnTheNextLine() {
        val broken = "ERROR: \r[download] Got error: HTTP Error 503: Service Unavailable. Giving up after 10 retries\n"
        assertEquals("사이트에 연결하지 못했습니다. 잠시 뒤 다시 시도해 주세요", Ytdlp.explain(broken, "https://a.com/v"))
        assertEquals("영상의 일부를 받을 수 없어 멈췄습니다. 잠시 뒤 다시 시도해 주세요", Ytdlp.explain("ERROR: \nERROR: fragment 2 not found, unable to continue", "https://a.com/v"))
        assertEquals("받지 못했습니다", Ytdlp.explain("ERROR: ", "https://a.com/v"))
    }

    @Test fun aListThatWasCutOff() {
        assertTrue(Ytdlp.more("[Bandcamp:album] Playlist A: b: Downloading 20 items of 30"))
        assertTrue(Ytdlp.more("[x] Playlist A: Downloading 20 items"))
        assertTrue(!Ytdlp.more("[x] Playlist A: Downloading 20 items of 20"))
        assertTrue(!Ytdlp.more("[x] Playlist A: Downloading 3 items of 3"))
        assertTrue(!Ytdlp.more("[download] Downloading item 1 of 20"))
    }

    @Test fun aPageThatIsGoneIsNotTriedAgain() {
        fun said(what: String) = Ytdlp.explain("ERROR: [a] b: $what (caused by <HTTPError>)", "https://a.com/v")
        for (code in listOf("404: Not Found", "410: Gone", "403: Forbidden")) assertTrue(code, !Ytdlp.passing(said("Unable to download webpage: HTTP Error $code")))
        assertTrue(Ytdlp.passing(said("unable to download video data: HTTP Error 403: Forbidden")))
        assertTrue(Ytdlp.passing(said("Unable to download webpage: HTTP Error 502: Bad Gateway")))
    }

    @Test fun onlyWhatIsStillToComeNeedsRoom() {
        val p = Ytdlp.read("[download]  75.0% of 4.00GiB at 1MiB/s") as Ytdlp.Line.Progress
        assertEquals(1L shl 30, p.left)
    }
}
