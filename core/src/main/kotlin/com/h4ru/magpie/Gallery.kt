package com.h4ru.magpie

/** gallery-dl: what yt-dlp is for video, for photo posts of a few hundred sites. */
object Gallery {
    /** Sites where a post can hold photos next to a video that yt-dlp already got. */
    private val MIXED = listOf("instagram.com", "facebook.com", "threads.net", "threads.com", "bsky.app", "tumblr.com", "weibo.com", "vk.com", "pixiv.net", "patreon.com")
    private const val PHOTO = "extension in ('jpg','jpeg','png','webp','gif','avif','heic','bmp')"

    fun mixed(url: String): Boolean = Links.host(url)?.let { h -> MIXED.any { h == it || h.endsWith(".$it") } } == true

    /** Whether it makes sense to try after yt-dlp said [output]. */
    fun after(output: String, url: String): Boolean = TweetParser.tweetId(url) == null && "DRM" !in output

    /** A link can also be a whole account, so there is a limit. */
    fun options(dir: String, photosOnly: Boolean, cookies: String?): List<String> = buildList {
        addAll(listOf("--config-ignore", "--no-input", "--no-mtime", "--no-colors", "--range", "1-100", "-D", dir, "-f", "{category}_{num|page|id}_{filename[:60]}.{extension}"))
        if (photosOnly) { add("--filter"); add(PHOTO) }
        if (cookies != null) { add("--cookies"); add(cookies) }
    }

    /** Null when gallery-dl does not know the site either: then yt-dlp's reason is the one to show. */
    fun explain(output: String, site: String?): String? {
        fun has(vararg w: String) = w.any { output.contains(it, true) }
        return when {
            has("Unsupported URL", "No suitable extractor") -> null
            has("AuthRequired", "AuthenticationError", "login", "cookies", "401 ", "accounts/login") -> "${site ?: "이 사이트"} 로그인이 필요합니다. 로그인한 뒤 다시 시도해 주세요"
            has("NotFoundError", "404 ", "not found") -> "삭제됐거나 볼 수 없는 글입니다"
            has("429 ") -> "사이트가 요청이 너무 많다고 합니다. 잠시 뒤 다시 시도해 주세요"
            else -> null
        }
    }
}
