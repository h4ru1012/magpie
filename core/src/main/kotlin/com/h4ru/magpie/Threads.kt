package com.h4ru.magpie

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import org.json.JSONArray
import org.json.JSONObject

/**
 * Posts on Threads, which neither yt-dlp nor gallery-dl knows. The page of a public post holds all of
 * its media as JSON. Photos are fetched like those of other sites, videos by yt-dlp from their own address.
 */
object Threads {
    class Post(val info: Info, val videos: List<String>, val photos: List<String>)

    private val POST = Regex("""https?://(?:www\.)?threads\.(?:net|com)/(?:@[^/?#]+/post|t)/([\w-]+)(?:[/?#].*)?""", RegexOption.IGNORE_CASE)

    /** The post's own part of its address. */
    fun code(url: String): String? = POST.matchEntire(url)?.groupValues?.get(1)

    fun isHere(url: String) = Links.host(url)?.let(Links::domain) == "threads.com"

    /** The working name of the post's files. */
    fun name(post: Post) = "Threads_${post.info.id}"

    /** Blocks. [height]: the largest wanted. */
    fun load(url: String, height: Int?): Post {
        val code = code(url) ?: throw DownloadException("Threads는 글 링크만 받을 수 있습니다. 계정 전체는 받지 못합니다")
        val page = try { page("https://www.threads.com/t/$code") } catch (e: IOException) { throw DownloadException("${Ytdlp.OFFLINE} (${e.message})") }
        return read(page, code, height) ?: throw DownloadException("Threads에서 글을 읽지 못했습니다. 지워졌거나 로그인해야 보이는 글일 수 있습니다")
    }

    private fun page(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 20_000
            c.setRequestProperty("User-Agent", "Mozilla/5.0")
            // Without all of these the page comes empty and gets its posts with scripts.
            for ((name, value) in listOf("Accept" to "text/html", "Sec-Fetch-Mode" to "navigate", "Sec-Fetch-Dest" to "document", "Sec-Fetch-Site" to "none")) c.setRequestProperty(name, value)
            when (val code = c.responseCode) {
                200 -> {}
                404, 410 -> throw DownloadException("지워진 글입니다")
                429 -> throw DownloadException("Threads가 요청이 너무 많다고 합니다. 잠시 뒤 다시 시도해 주세요")
                else -> throw IOException("HTTP $code")
            }
            return c.inputStream.use { it.readBytes() }.toString(Charsets.UTF_8)
        } finally { c.disconnect() }
    }

    /** Null when the post is not in [html]. The page also has answers and other posts. */
    fun read(html: String, code: String, height: Int?): Post? {
        val post = html.split("<script type=\"application/json\"").drop(1).map { it.substringAfter('>').substringBefore("</script>") }.filter { code in it }
            .firstNotNullOfOrNull { text -> runCatching { JSONObject(text) }.getOrNull()?.let { find(it, code) } } ?: return null
        val extra = post.optJSONObject("text_post_app_info")
        // A reel that was put into the post is kept apart from what was uploaded with it.
        val media = media(post).ifEmpty { extra?.optJSONObject("linked_inline_media")?.let(::media).orEmpty() }
        val videos = media.mapNotNull { video(it, height) }
        val photos = media.filter { video(it, height) == null }.mapNotNull(::photo)
        val text = post.optJSONObject("caption")?.optString("text").orEmpty().trim()
        val who = post.optJSONObject("user")?.optString("username").orEmpty()
        val day = post.optLong("taken_at").takeIf { it > 0 }?.let { Instant.ofEpochSecond(it).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.BASIC_ISO_DATE).take(8) }.orEmpty()
        val url = if (who.isEmpty()) "https://www.threads.com/t/$code" else "https://www.threads.com/@$who/post/$code"
        return Post(Info("Threads", code, text.lineSequence().first(), who, day, text, url), videos, photos)
    }

    private fun find(o: Any?, code: String): JSONObject? = when (o) {
        is JSONObject -> if (o.optString("code") == code && o.has("image_versions2")) o else o.keys().asSequence().firstNotNullOfOrNull { find(o.opt(it), code) }
        is JSONArray -> (0 until o.length()).firstNotNullOfOrNull { find(o.opt(it), code) }
        else -> null
    }

    private fun list(a: JSONArray?) = a?.let { (0 until it.length()).mapNotNull(it::optJSONObject) }.orEmpty()

    /** The parts of a post with several, else the post itself. */
    private fun media(post: JSONObject) = list(post.optJSONArray("carousel_media")).ifEmpty { listOf(post) }.filter { video(it, null) != null || photo(it) != null }

    private fun link(o: JSONObject?) = o?.optString("url")?.takeIf { it.startsWith("https://") }

    private fun video(part: JSONObject, height: Int?): String? {
        val all = list(part.optJSONArray("video_versions")).filter { link(it) != null }
        val fit = all.filter { height == null || it.optInt("height") <= height }
        return link(fit.maxByOrNull { it.optInt("height") } ?: all.minByOrNull { it.optInt("height") })
    }

    private fun photo(part: JSONObject): String? = link(list(part.optJSONObject("image_versions2")?.optJSONArray("candidates")).filter { link(it) != null }.maxByOrNull { it.optInt("width") })
}
