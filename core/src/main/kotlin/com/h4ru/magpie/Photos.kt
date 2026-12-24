package com.h4ru.magpie

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject

/**
 * Photos of a post. yt-dlp only saves video, but for X and Reddit the answer it reads also
 * lists the photos, so they come from there without asking the site a second time. For other
 * sites there is [Gallery].
 */
object Photos {
    /** Whether yt-dlp should show the pages it reads (`--dump-pages`), for [Pages]. */
    fun inPages(url: String): Boolean = TweetParser.tweetId(url) != null || Site.of(url) == Site.REDDIT

    fun find(pages: List<String>, url: String): List<String> {
        val tweet = TweetParser.tweetId(url)
        for (page in pages) {
            val found = if (tweet != null) (TweetParser.parse(page, tweet) as? ParseResult.Found)?.photos else reddit(page)
            if (!found.isNullOrEmpty()) return found
        }
        return emptyList()
    }

    /** Whose post it is and what it says, for the names of its photos. */
    fun about(pages: List<String>, url: String): Info? {
        val tweet = TweetParser.tweetId(url)
        if (tweet != null) return pages.firstNotNullOfOrNull { TweetParser.parse(it, tweet) as? ParseResult.Found }?.let { TweetParser.about(it, tweet) }
        val post = pages.firstNotNullOfOrNull(::post) ?: return null
        val day = post.optLong("created_utc").takeIf { it > 0 }?.let { java.time.Instant.ofEpochSecond(it).toString().take(10).replace("-", "") }.orEmpty()
        return Info("Reddit", post.optString("id"), plain(post.optString("title")), post.optString("author"), day, plain(post.optString("selftext")), url)
    }

    internal fun plain(html: String) = html.replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&").trim()

    /** The page on another site that a Reddit post is only a link to, such as an Imgur album. */
    fun linked(pages: List<String>, url: String): String? {
        if (TweetParser.tweetId(url) != null) return null
        val post = pages.firstNotNullOfOrNull(::post) ?: return null
        return listOfNotNull(post, post.optJSONArray("crosspost_parent_list")?.optJSONObject(0))
            .map { it.optString("url_overridden_by_dest").ifEmpty { it.optString("url") }.replace("&amp;", "&") }
            .firstOrNull { Links.host(it) != null && !inPages(it) }
    }

    private fun post(body: String): JSONObject? = try {
        JSONArray(body).getJSONObject(0).getJSONObject("data").getJSONArray("children").getJSONObject(0).getJSONObject("data")
    } catch (_: Exception) { null }

    /** Reads what `/comments/<id>/.json` answers: the post first, then its comments. */
    fun reddit(body: String): List<String> {
        val post = post(body) ?: return emptyList()
        // A crosspost keeps its media in the post it came from.
        val from = post.optJSONArray("crosspost_parent_list")?.optJSONObject(0)
        return photosOf(post).ifEmpty { from?.let(::photosOf).orEmpty() }
    }

    private fun photosOf(post: JSONObject): List<String> {
        val meta = post.optJSONObject("media_metadata")
        val order = post.optJSONObject("gallery_data")?.optJSONArray("items")
            ?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("media_id") } }
        // Without a gallery these are pictures placed inside the text.
        val gallery = if (meta == null) emptyList() else (order ?: meta.keys().asSequence().toList()).mapNotNull { id ->
            meta.optJSONObject(id)?.let { m ->
                val source = m.optJSONObject("s")
                when (m.optString("e")) {
                    "Image" -> "https://i.redd.it/$id.${extension(m.optString("m"))}"
                    "AnimatedImage" -> (source?.optString("gif")?.ifEmpty { null } ?: source?.optString("mp4"))?.replace("&amp;", "&")
                    else -> null // videos are yt-dlp's
                }?.takeIf { it.startsWith("https://") }
            }
        }
        if (gallery.isNotEmpty()) return gallery
        val link = post.optString("url_overridden_by_dest").ifEmpty { post.optString("url") }.replace("&amp;", "&")
        return if (Regex("""https://[^?]+\.(jpe?g|png|webp|gif)(\?.*)?""", RegexOption.IGNORE_CASE).matches(link)) listOf(link) else emptyList()
    }

    private fun extension(mime: String) = when (mime.substringAfter('/')) { "jpeg", "jpg", "" -> "jpg"; else -> mime.substringAfter('/') }

    /**
     * Saves [urls] into [dir] as `<name>_photo1.jpg` and so on. [goOn] is asked often and may throw to stop.
     * [from]: the page they are on, which some sites want to know. One that does not come is left out of the result; throws when none came.
     */
    fun fetch(urls: List<String>, dir: File, name: String, goOn: () -> Unit, from: String? = null, progress: (Int) -> Unit): List<File> {
        var last: IOException? = null
        val got = urls.mapIndexedNotNull { i, url ->
            progress(i + 1)
            try { patiently(url, dir, "${name}_photo${i + 1}", goOn, from) } catch (e: IOException) { last = e; null }
        }
        if (got.isEmpty()) last?.let { throw IOException("사진을 받지 못했습니다 (${it.message})", it) }
        return got
    }

    private fun patiently(url: String, dir: File, name: String, goOn: () -> Unit, from: String?): File {
        var tries = 0
        while (true) {
            goOn()
            try { return one(url, dir, name, goOn, from) } catch (e: IOException) {
                if (++tries == 3) throw e
                Thread.sleep(tries * 500L)
            }
        }
    }

    /** The ending for a picture whose site does not say what it is, by how it begins. */
    internal fun kind(file: File): String? {
        val head = ByteArray(12)
        val n = file.inputStream().use { it.read(head) }
        val s = String(head, 0, maxOf(n, 0), Charsets.ISO_8859_1)
        return when {
            s.startsWith("\u00FF\u00D8\u00FF") -> "jpg"
            s.startsWith("\u0089PNG") -> "png"
            s.startsWith("GIF8") -> "gif"
            s.startsWith("RIFF") && s.endsWith("WEBP") -> "webp"
            s.drop(4).startsWith("ftypavif") -> "avif"
            s.drop(4).startsWith("ftyp") -> "mp4"
            else -> null
        }
    }

    private fun one(url: String, dir: File, name: String, goOn: () -> Unit, from: String?): File {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 20_000
            c.setRequestProperty("User-Agent", "Mozilla/5.0")
            from?.let { c.setRequestProperty("Referer", it) }
            c.setRequestProperty("Accept", "image/*,*/*") // else Reddit answers with a web page around it
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            val type = c.contentType.orEmpty().substringBefore(';').trim()
            val untold = type.isEmpty() || type.endsWith("/octet-stream")
            if (!untold && !type.startsWith("image/") && !type.startsWith("video/")) throw IOException("사진이 아닌 응답")
            val out = File(dir, "$name.${if (untold) "jpg" else extension(type)}")
            var done = 0L
            var whole = false
            try {
                c.inputStream.use { input ->
                    out.outputStream().use { o ->
                        val buf = ByteArray(1 shl 16)
                        while (true) { goOn(); val n = input.read(buf); if (n < 0) break; o.write(buf, 0, n); done += n }
                    }
                }
                if (c.contentLengthLong > 0 && done != c.contentLengthLong) throw IOException("연결이 끊겼습니다")
                if (untold) {
                    val real = kind(out) ?: throw IOException("사진이 아닌 응답")
                    if (real != "jpg") { val to = File(dir, "$name.$real"); if (!out.renameTo(to)) throw IOException("저장하지 못했습니다"); whole = true; return to }
                }
                whole = true
                return out
            } finally { if (!whole) out.delete() }
        } finally {
            c.disconnect()
        }
    }
}

/** Collects the pages out of yt-dlp's `--dump-pages` output: a "Dumping request" line, then one line of base64. */
class Pages {
    val all = mutableListOf<String>()
    private var next = false

    /** True when [line] was part of a dump and not a message. */
    @Synchronized fun take(line: String): Boolean {
        if (next) {
            next = false
            val text = runCatching { String(Base64.getDecoder().decode(line.trim())) }.getOrNull() ?: return false
            if (text.startsWith("{") || text.startsWith("[")) all += text
            return true
        }
        next = "Dumping request to " in line
        return next
    }
}
