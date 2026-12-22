package com.h4ru.magpie

import java.net.IDN

/** A site whose own login page can be opened in the app. X has its own path and is not here. */
enum class Site(val label: String, val domain: String, val login: String, val cookie: String) {
    REDDIT("Reddit", "reddit.com", "https://www.reddit.com/login/", "reddit_session"),
    INSTAGRAM("Instagram", "instagram.com", "https://www.instagram.com/accounts/login/", "sessionid"),
    TIKTOK("TikTok", "tiktok.com", "https://www.tiktok.com/login", "sessionid"),
    FACEBOOK("Facebook", "facebook.com", "https://m.facebook.com/login/", "c_user"),
    ;

    companion object {
        fun of(url: String): Site? {
            val host = Links.home(Links.host(url) ?: return null)
            return entries.firstOrNull { host == it.domain || host.endsWith("." + it.domain) }
        }
    }
}

object Links {
    private val URL = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)

    /** Apps share a title and a link in one text, so take the first link out of it. */
    fun first(text: String): String? = all(text).firstOrNull()

    fun all(text: String): List<String> = URL.findAll(text).map { bare(it.value) }.filter { host(it) != null }.toList()

    /**
     * What to download from [text]: every link when it is a plain list of links. In a sentence only the
     * first counts, because apps add links of their own to what they share.
     */
    fun list(text: String): List<String> {
        val all = all(text).distinct()
        return if (URL.replace(text, "").none(Char::isLetter)) all else all.take(1)
    }

    private val YOUTUBE = Regex("""(?:youtu\.be/|youtube\.com/(?:watch\?(?:.*&)?v=|shorts/|live/|embed/))([\w-]{11})""", RegexOption.IGNORE_CASE)
    private val TRACKING = Regex("""(utm_\w+|si|igsh|igshid|fbclid|gclid|feature|ref|ref_src|share_id|is_from_webapp|sender_device)""")

    /** The same for two links to one post, however they were shared. */
    fun key(url: String): String {
        TweetParser.tweetId(url)?.let { return "x:$it" }
        YOUTUBE.find(url)?.let { return "youtube:${it.groupValues[1]}" }
        val host = host(url)?.removePrefix("www.")?.removePrefix("m.")?.removePrefix("old.") ?: return url
        val rest = url.substringAfter("://").dropWhile { it !in "/?#" }.substringBefore('#')
        val query = rest.substringAfter('?', "").split('&').filter { it.isNotEmpty() && !TRACKING.matches(it.substringBefore('=')) }.sorted()
        return host + rest.substringBefore('?').trimEnd('/') + if (query.isEmpty()) "" else "?" + query.joinToString("&")
    }

    private val X = Regex("""(?:x|twitter)\.com/(?:i/bookmarks|(?!(?:home|explore|search|settings|messages|notifications|compose|login|i)(?:[/?#]|$))\w{1,15}(?:/(?:media|likes))?)/?([?#].*)?""", RegexOption.IGNORE_CASE)
    private fun plain(url: String) = url.substringAfter("://").removePrefix("www.").removePrefix("m.").removePrefix("mobile.")

    /** Lists that yt-dlp does not know at all. */
    fun galleryOnly(url: String) = X.matches(plain(url)) || plain(url).startsWith("bsky.app/profile/") && isList(url)

    private val LISTS = listOf(
        Regex("""youtube\.com/playlist\?.*""", RegexOption.IGNORE_CASE),
        Regex("""youtube\.com/(@[^/?#]+|channel/[^/?#]+|c/[^/?#]+|user/[^/?#]+)(/(videos|shorts|streams|featured|playlists)?)?([?#].*)?""", RegexOption.IGNORE_CASE),
        Regex("""tiktok\.com/@[^/?#]+/?([?#].*)?""", RegexOption.IGNORE_CASE),
        Regex("""vimeo\.com/(showcase|channels|album)/[^/?#]+/?([?#].*)?""", RegexOption.IGNORE_CASE),
        Regex("""soundcloud\.com/[^/?#]+(/(tracks|sets/[^/?#]+|albums|sets))?/?([?#].*)?""", RegexOption.IGNORE_CASE),
        Regex("""instagram\.com/(?!(?:p|reel|reels|stories|explore|accounts|tv|share|direct)(?:/|$))[\w.]+/?([?#].*)?""", RegexOption.IGNORE_CASE),
        Regex("""bsky\.app/profile/[^/?#]+/?([?#].*)?""", RegexOption.IGNORE_CASE),
        X,
        Regex("""twitch\.tv/[^/?#]+/(videos|clips)([?#].*)?""", RegexOption.IGNORE_CASE),
    )

    /** Whether [url] is known to be a whole account or playlist and not one post. */
    fun isList(url: String): Boolean = plain(url).let { u -> LISTS.any { it.matches(u) } }

    private val GROWING = Regex("""(?:youtube\.com/playlist\?(?!(?:.*&)?list=UU).*|soundcloud\.com/[^/?#]+/sets/.+|vimeo\.com/(?:showcase|album)/.+)""", RegexOption.IGNORE_CASE)

    /** Lists whose new posts usually come last. An account's own page, and YouTube's list of all uploads, begin with the newest. */
    fun growsAtEnd(url: String): Boolean = GROWING.matches(plain(url))

    /** Without the punctuation of the sentence around it. A bracket that was opened inside the link belongs to it. */
    private fun bare(link: String): String {
        var l = link
        while (l.isNotEmpty()) {
            val end = l.last()
            val open = when (end) { ')' -> '('; ']' -> '['; '.', ',', '!', '?' -> null; else -> return l }
            if (open != null && l.count { it == end } <= l.count { it == open }) return l
            l = l.dropLast(1)
        }
        return l
    }

    private val HOST = Regex("""https?://(?:[^/?#\\@]*@)?(\[[0-9a-f:.]+]|[^/?#\\@:\[\]]+)(?::\d*)?(?:[/?#\\].*)?""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val NAME = Regex("""[a-z0-9_-]+(\.[a-z0-9_-]+)*\.?""")

    /** Reads only the host: java.net.URI refuses links that browsers open, such as those with [ or | in the path. */
    fun host(url: String): String? {
        val h = HOST.matchEntire(url)?.groupValues?.get(1)?.lowercase() ?: return null
        if (h.startsWith("[")) return h
        val ascii = try { IDN.toASCII(h, IDN.ALLOW_UNASSIGNED).lowercase() } catch (_: Exception) { return null }
        return ascii.takeIf(NAME::matches)
    }

    /** Short addresses that sites use for sharing, and the site whose login they need. */
    private val SHORT = mapOf(
        "youtu.be" to "youtube.com", "redd.it" to "reddit.com", "fb.watch" to "facebook.com", "instagr.am" to "instagram.com",
        "pin.it" to "pinterest.com", "dai.ly" to "dailymotion.com", "flic.kr" to "flickr.com", "b23.tv" to "bilibili.com", "nico.ms" to "nicovideo.jp",
    )

    /** The site's own host for a short address, any other [host] as it is. */
    fun home(host: String): String = SHORT.entries.firstOrNull { host == it.key || host.endsWith("." + it.key) }?.value ?: host

    /** Whether everyone can have a name under [host] (co.kr, blogspot.com), so that no login can belong to it. */
    fun shared(host: String): Boolean = Suffixes.isSuffix(host)

    /** The part of a host a login belongs to: www.example.com and example.com are one, a.co.kr is not co.kr. */
    fun domain(host: String): String {
        val h = home(host.lowercase().removePrefix("www.").trimEnd('.'))
        // Not a name: an IP address has no parts that could be shared.
        return if (h.startsWith("[") || h.substringAfterLast('.').all(Char::isDigit)) h else Suffixes.registered(h)
    }

    /** "example.com", "www.example.com/a" or a full link, as typed: the site's address. */
    fun site(text: String): String? {
        val t = text.trim()
        val url = if ("://" in t) t else "https://$t"
        return host(url)?.takeIf { Regex("""[a-z0-9_-]+(\.[a-z0-9_-]+)+""").matches(it) }
    }

    /** Netscape cookie file, the format yt-dlp reads. Values come from this app's WebView only. */
    fun cookieFile(domain: String, header: String, expires: Long): String = buildString {
        append("# Netscape HTTP Cookie File\n")
        for (pair in header.split(';')) {
            val name = pair.substringBefore('=', "").trim()
            if (name.isEmpty()) continue
            append(".$domain\tTRUE\t/\tTRUE\t$expires\t$name\t${pair.substringAfter('=').trim()}\n")
        }
    }
}
