package com.h4ru.magpie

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
}
