package com.h4ru.magpie

/** What a site is called on the screen and in which colour its folder is drawn (0xRRGGBB). */
data class Platform(val key: String, val name: String, val color: Int)

/** Which site and whose account a link belongs to, for the folders on the screen. */
object Places {
    /** For files of which nobody knows where they came from. */
    val OTHER = Platform("", "기타", 0x8B5CF6)

    private val KNOWN = listOf(
        Platform("x.com", "X", 0x1D9BF0) to listOf("twitter.com"),
        Platform("youtube.com", "YouTube", 0xFF0000) to listOf("youtu.be", "youtube-nocookie.com"),
        Platform("reddit.com", "Reddit", 0xFF4500) to listOf("redd.it"),
        Platform("instagram.com", "Instagram", 0xD62976) to emptyList(),
        Platform("tiktok.com", "TikTok", 0xEE1D52) to emptyList(),
        Platform("threads.com", "Threads", 0x6B7280) to listOf("threads.net"),
        Platform("facebook.com", "Facebook", 0x1877F2) to listOf("fb.watch"),
        Platform("twitch.tv", "Twitch", 0x9146FF) to emptyList(),
        Platform("vimeo.com", "Vimeo", 0x1AB7EA) to emptyList(),
        Platform("soundcloud.com", "SoundCloud", 0xFF5500) to emptyList(),
        Platform("pinterest.com", "Pinterest", 0xE60023) to listOf("pin.it"),
        Platform("bsky.app", "Bluesky", 0x1185FE) to emptyList(),
        Platform("tumblr.com", "Tumblr", 0x44546B) to emptyList(),
        Platform("pixiv.net", "Pixiv", 0x0096FA) to emptyList(),
        Platform("redgifs.com", "RedGifs", 0xC81E3A) to emptyList(),
        Platform("chzzk.naver.com", "치지직", 0x00B368) to emptyList(),
        Platform("naver.com", "네이버", 0x03A64A) to listOf("naver.me"),
        Platform("sooplive.co.kr", "SOOP", 0x0545B1) to listOf("sooplive.com", "afreecatv.com"),
        Platform("dcinside.com", "디시인사이드", 0x3B4890) to emptyList(),
        Platform("fmkorea.com", "에펨코리아", 0x3E61C0) to emptyList(),
    )

    fun platform(url: String): Platform {
        val host = Links.host(url)?.lowercase() ?: return OTHER
        KNOWN.firstOrNull { (p, more) -> (more + p.key).any { host == it || host.endsWith(".$it") } }?.let { return it.first }
        return Links.domain(host).let { Platform(it, it, OTHER.color) }
    }

    private val IN_LINK = listOf(
        Regex("""https?://(?:[\w-]+\.)*(?:x|twitter|fxtwitter|vxtwitter|fixupx|fixvx)\.com/(\w+)/status.*""", RegexOption.IGNORE_CASE),
        Regex("""https?://(?:[\w-]+\.)*(?:tiktok|threads|youtube)\.(?:com|net)/@([^/?#]+).*""", RegexOption.IGNORE_CASE),
        Regex("""https?://(?:[\w-]+\.)*bsky\.app/profile/([^/?#]+).*""", RegexOption.IGNORE_CASE),
    )

    /** Whose post [url] is, as far as the link or the [title] on the screen tell: "name  the post's words". */
    fun author(url: String, title: String?): String? {
        IN_LINK.firstNotNullOfOrNull { it.matchEntire(url)?.groupValues?.get(1) }?.takeIf { it != "i" }?.let { return it }
        val name = title?.substringBefore("  ", "")?.trim()?.removePrefix("@")?.takeIf { it.isNotEmpty() && it.length <= 60 } ?: return null
        // Where no account is known the site's own name stands there.
        val site = platform(url)
        return name.takeUnless { it.equals(site.name, true) || it.equals(site.key.substringBefore('.'), true) || it.equals("generic", true) }
    }
}
