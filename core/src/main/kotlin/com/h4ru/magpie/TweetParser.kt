package com.h4ru.magpie

import org.json.JSONArray
import org.json.JSONObject

data class Video(
    val mediaId: String,
    val url: String,
    val bitrate: Int,
    val durationMs: Long,
    val thumb: String?,
)

sealed interface ParseResult {
    data class Found(val author: String?, val text: String?, val videos: List<Video>, val photos: List<String> = emptyList()) : ParseResult
    /** The tweet is in the response but carries neither video nor photo. */
    data object NoVideo : ParseResult
    /** X answered with a placeholder instead of the tweet (age gate, protected, deleted). */
    data class Blocked(val reason: String?) : ParseResult
    /** This response does not mention the tweet. */
    data object NotHere : ParseResult
}

/**
 * Reads the JSON that x.com's own page receives. X renames queries and moves fields
 * often, so this searches by shape (rest_id, video_info.variants) and not by path.
 */
object TweetParser {
    /** X itself, and the addresses people put in its place to get better previews. */
    private val LINK = Regex("""(?:https?://)?(?:[a-z0-9-]+\.)*(?:x|twitter|fxtwitter|vxtwitter|fixupx|fixvx)\.com/(?:i/(?:web/)?|[^/\s?#]+/)status(?:es)?/(\d+)""", RegexOption.IGNORE_CASE)
    private val BLOCKED_TYPES = setOf("TweetTombstone", "TweetUnavailable")

    /** Only the first link counts, as everywhere. A tweet's own text may come before it, with t.co links in it. */
    fun tweetId(text: String): String? {
        val link = Links.all(text).firstOrNull { Links.host(it) != "t.co" } ?: text.trim()
        return LINK.matchAt(link, 0)?.groupValues?.get(1)
    }

    /** [url] on X itself when it leads to a tweet through one of those other addresses: X's login works only there. */
    fun onX(url: String): String {
        val host = Links.host(url)?.removePrefix("www.") ?: return url
        if (tweetId(url) == null || listOf("x.com", "twitter.com").any { host == it || host.endsWith(".$it") }) return url
        return "https://x.com" + url.substringAfter("://").dropWhile { it != '/' }
    }

    fun about(found: ParseResult.Found, tweetId: String): Info {
        val text = found.text.orEmpty().replace(Regex("https?://t\\.co/\\w+"), "").trim()
        return Info("Twitter", tweetId, text.lineSequence().first(), found.author.orEmpty(), date(tweetId), text, "https://x.com/i/status/$tweetId")
    }

    /** The day of a tweet: its number holds the time. */
    fun date(tweetId: String): String = tweetId.toLongOrNull()?.takeIf { it > 1L shl 40 }?.let {
        java.time.Instant.ofEpochMilli((it shr 22) + 1288834974657L).atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE).take(8)
    }.orEmpty()

    /** [height]: the most lines wanted, null for the best there is. */
    fun parse(body: String, tweetId: String, height: Int? = null): ParseResult {
        val root = try { JSONObject(body) } catch (_: Exception) { return ParseResult.NotHere }

        val tweets = mutableListOf<JSONObject>()
        walk(root) { if (it.optString("rest_id") == tweetId) tweets += it }

        for (tweet in tweets) {
            val media = mutableListOf<JSONObject>()
            walk(tweet) { if (it.optJSONObject("video_info")?.has("variants") == true || isPhoto(it)) media += it }
            // A quoted tweet sits inside this one. Use its media only if this tweet has none.
            val used = media.filter { "/status/$tweetId/" in it.optString("expanded_url") }.ifEmpty { media }
            val videos = used.filter { !isPhoto(it) }.mapNotNull { toVideo(it, height) }.distinctBy { it.mediaId }
            val photos = used.filter(::isPhoto).map { original(it.getString("media_url_https")) }.distinct()
            if (videos.isNotEmpty() || photos.isNotEmpty()) {
                return ParseResult.Found(firstString(tweet, "screen_name"), words(tweet), videos, photos)
            }
        }

        // Checked before NoVideo: a blocked answer can still carry the tweet's rest_id.
        var blocked: ParseResult.Blocked? = null
        val scope: List<JSONObject> = tweets.ifEmpty { entriesFor(root, tweetId) }
        for (o in scope) walk(o) {
            if (blocked == null && it.optString("__typename") in BLOCKED_TYPES) {
                blocked = ParseResult.Blocked(
                    it.optString("reason").ifEmpty { firstString(it, "text") },
                )
            }
        }
        blocked?.let { return it }
        return if (tweets.isEmpty()) ParseResult.NotHere else ParseResult.NoVideo
    }

    private fun entriesFor(root: JSONObject, tweetId: String): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        walk(root) { if (it.optString("entryId") == "tweet-$tweetId") out += it }
        return out
    }

    private fun isPhoto(o: JSONObject) = o.optString("type") == "photo" && o.optString("media_url_https").startsWith("https://")

    /** The size that was uploaded; without this X hands out a smaller one. */
    private fun original(url: String) = url.substringBeforeLast('.') + "?format=" + url.substringAfterLast('.') + "&name=orig"

    private val SIZE = Regex("""/(\d+)x(\d+)/""")

    private fun toVideo(media: JSONObject, height: Int?): Video? {
        val info = media.getJSONObject("video_info")
        val variants = info.optJSONArray("variants") ?: return null
        val best = (0 until variants.length())
            .mapNotNull { variants.optJSONObject(it) }
            .filter { it.optString("content_type") == "video/mp4" && it.optString("url").startsWith("https://") }
            .sortedByDescending { it.optInt("bitrate", 0) }
            // An upright video's lines are counted across, as yt-dlp and everybody does.
            .let { all -> all.firstOrNull { v -> height == null || SIZE.find(v.getString("url"))?.destructured?.let { (w, h) -> minOf(w.toInt(), h.toInt()) <= height } ?: true } ?: all.lastOrNull() } ?: return null
        return Video(
            mediaId = media.optString("id_str").ifEmpty { best.getString("url") },
            url = best.getString("url"),
            bitrate = best.optInt("bitrate", 0),
            durationMs = info.optLong("duration_millis", 0),
            thumb = media.optString("media_url_https").ifEmpty { null },
        )
    }

    /** X cuts "full_text" of a long post off and keeps the whole of it in a note. Both come escaped for HTML. */
    private fun words(tweet: JSONObject): String? {
        var note: String? = null
        walk(tweet, ::others) { if (note == null) note = it.optJSONObject("note_tweet_results")?.optJSONObject("result")?.optString("text")?.ifEmpty { null } }
        return (note ?: firstString(tweet, "full_text"))?.let(Photos::plain)
    }

    private fun others(key: String) = key.startsWith("quoted") || key.startsWith("retweeted")

    /** The words of a tweet that is quoted in this one are somebody else's. */
    private fun firstString(o: JSONObject, key: String): String? {
        var hit: String? = null
        walk(o, ::others) { if (hit == null) hit = (it.opt(key) as? String)?.ifEmpty { null } }
        return hit
    }

    private fun walk(node: Any?, skip: (String) -> Boolean = { false }, visit: (JSONObject) -> Unit) {
        when (node) {
            is JSONObject -> {
                visit(node)
                for (k in node.keys()) if (!skip(k)) walk(node.opt(k), skip, visit)
            }
            is JSONArray -> for (i in 0 until node.length()) walk(node.opt(i), skip, visit)
            // Video cards carry their media as JSON inside a string.
            is String -> if (node.startsWith("{") && "video_info" in node) {
                try { walk(JSONObject(node), skip, visit) } catch (_: Exception) { }
            }
        }
    }
}
