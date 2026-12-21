package com.h4ru.magpie

import java.net.URI

/** A site whose own login page can be opened in the app. X has its own path and is not here. */
enum class Site(val label: String, val domain: String, val login: String, val cookie: String) {
    REDDIT("Reddit", "reddit.com", "https://www.reddit.com/login/", "reddit_session"),
    INSTAGRAM("Instagram", "instagram.com", "https://www.instagram.com/accounts/login/", "sessionid"),
    TIKTOK("TikTok", "tiktok.com", "https://www.tiktok.com/login", "sessionid"),
    FACEBOOK("Facebook", "facebook.com", "https://m.facebook.com/login/", "c_user"),
    ;

    companion object {
        fun of(url: String): Site? {
            val host = Links.host(url) ?: return null
            return entries.firstOrNull { host == it.domain || host.endsWith("." + it.domain) }
        }
    }
}

object Links {
    private val URL = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)

    /** Apps share a title and a link in one text, so take the first link out of it. */
    fun first(text: String): String? =
        URL.find(text)?.value?.trimEnd('.', ',', ')', ']', '!', '?')?.takeIf { host(it) != null }

    fun host(url: String): String? =
        try { URI(url.substringBefore('#').substringBefore('?')).host?.lowercase() } catch (_: Exception) { null }

    private val SECOND = setOf("co", "com", "net", "org", "ac", "go", "or", "ne", "re", "gov", "edu", "gob")

    /** The part of a host a login belongs to: www.example.com and example.com are one, a.co.kr is not co.kr. */
    fun domain(host: String): String {
        val p = host.lowercase().removePrefix("www.").split('.')
        val keep = if (p.size > 2 && p.last().length == 2 && p[p.size - 2] in SECOND) 3 else 2
        return p.takeLast(keep).joinToString(".")
    }

    /** "example.com", "www.example.com/a" or a full link, as typed: the site's address. */
    fun site(text: String): String? {
        val t = text.trim()
        val url = if ("://" in t) t else "https://$t"
        return host(url)?.takeIf { Regex("""[a-z0-9-]+(\.[a-z0-9-]+)+""").matches(it) }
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
