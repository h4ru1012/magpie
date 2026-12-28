package com.h4ru.magpie

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/** The posts that YouTube channels write beside their videos. yt-dlp and gallery-dl do not know them. */
object Community {
    private const val SITE = "Youtube"
    private val POST = Regex("""https?://(?:(?:www|m)\.)?youtube\.com/(?:post/|[^?#]+/(?:community|posts)/?\?(?:[^#]*&)?lb=)(Ug[\w-]{10,})(?:[/?&#].*)?""", RegexOption.IGNORE_CASE)

    fun id(url: String): String? = POST.matchEntire(url)?.groupValues?.get(1)

    /** Blocks. */
    fun load(id: String): Post = read(Posts.page("https://www.youtube.com/post/$id", site = "YouTube"), id)
        ?: throw DownloadException("YouTube에서 게시물을 읽지 못했습니다. 지워졌거나 회원만 볼 수 있는 게시물일 수 있습니다")

    /** Null when the post is not in [html]. */
    fun read(html: String, id: String): Post? {
        val start = DATA.find(html) ?: return null
        val data = runCatching { JSONObject(JSONTokener(html.substring(start.range.last))) }.getOrNull() ?: return null
        val found = find(data, id) ?: return null
        // A post that passes on another one has nothing of its own but words.
        val post = found.optJSONObject("originalPost")?.optJSONObject("backstagePostRenderer") ?: found
        val media = post.optJSONObject("backstageAttachment")
        val video = media?.optJSONObject("videoRenderer")?.optString("videoId").orEmpty()
        val photos = LinkedHashSet<String>()
        if (video.isEmpty()) media?.let { pictures(it, photos) }
        val text = words(post.optJSONObject("contentText"))
        return Post("${SITE}_$id", Info(SITE, id, text.lineSequence().first().trim(), words(post.optJSONObject("authorText")), "", text, "https://www.youtube.com/post/$id"),
            if (video.isEmpty()) emptyList() else listOf("https://www.youtube.com/watch?v=$video"), photos.toList())
    }

    private val DATA = Regex("""ytInitialData\s*=\s*\{""")

    private fun find(o: Any?, id: String): JSONObject? = when (o) {
        is JSONObject -> if (o.optString("postId") == id && (o.has("authorText") || o.has("originalPost"))) o else o.keys().asSequence().firstNotNullOfOrNull { find(o.opt(it), id) }
        is JSONArray -> (0 until o.length()).firstNotNullOfOrNull { find(o.opt(it), id) }
        else -> null
    }

    /** One picture, several, or those of a poll's answers: each is an "image" in several sizes. */
    private fun pictures(o: Any?, into: MutableSet<String>) {
        when (o) {
            is JSONArray -> for (i in 0 until o.length()) pictures(o.opt(i), into)
            is JSONObject -> for (key in o.keys()) {
                val sizes = if (key == "image") o.optJSONObject(key)?.optJSONArray("thumbnails") else null
                if (sizes == null) pictures(o.opt(key), into)
                else sizes.optJSONObject(sizes.length() - 1)?.optString("url")?.let(::whole)?.let { into += it }
            }
        }
    }

    /** The picture as it was uploaded. What follows the = makes it smaller, cuts it square and turns it into WebP. */
    private fun whole(link: String): String? {
        val url = if (link.startsWith("//")) "https:$link" else link
        if (!url.startsWith("https://")) return null
        val host = Links.host(url) ?: return null
        return if (host.endsWith(".ggpht.com") || host.endsWith(".googleusercontent.com")) url.substringBefore('=') + "=s0" else url
    }

    private fun words(o: JSONObject?): String {
        val runs = o?.optJSONArray("runs") ?: return o?.optString("simpleText").orEmpty().trim()
        return (0 until runs.length()).joinToString("") { runs.optJSONObject(it)?.optString("text").orEmpty() }.trim()
    }
}
