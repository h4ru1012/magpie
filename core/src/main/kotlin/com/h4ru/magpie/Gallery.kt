package com.h4ru.magpie

import org.json.JSONArray
import org.json.JSONObject

/** gallery-dl: what yt-dlp is for video, for photo posts of a few hundred sites. */
object Gallery {
    /** So many files of one link. */
    const val MOST = 100
    private const val PHOTO = "extension in ('jpg','jpeg','png','webp','gif','avif','heic','bmp')"

    /**
     * Whether to run it after yt-dlp, which said [output] and got the video if [ok].
     * [linked] is the other site a Reddit post points to, see [Photos.linked].
     */
    fun after(ok: Boolean, output: String, url: String, linked: String? = null): Boolean =
        // X and Reddit: the pages yt-dlp read already told whether there are photos. Asking X again risks the account.
        if (ok) !Photos.inPages(url) || linked != null else TweetParser.tweetId(url) == null && "DRM" !in output

    /** A link can also be a whole account, so there is a limit. */
    fun options(dir: String, photosOnly: Boolean, cookies: String?, rate: Int = 0): List<String> = buildList {
        addAll(listOf("--config-ignore", "--no-input", "--no-mtime", "--no-colors", "--range", "1-$MOST", "-D", dir, "-f", "{category}_{num|page|id}_{filename[:60]}.{extension}", "--Print", ABOUT))
        if (rate > 0) { add("--limit-rate"); add("${rate}k") }
        if (photosOnly) { add("--filter"); add(PHOTO) }
        if (cookies != null) { add("--cookies"); add(cookies) }
    }

    /** Printed before each file. What sites call these things differs, so all of them are asked for and [read] takes the first that is there. */
    private val TITLES = listOf("title", "content", "text", "description", "caption", "summary")
    private val AUTHORS = listOf("username", "author", "user", "owner", "uploader", "artist", "blog_name", "pinner", "creator", "tag_string_artist")
    private val IDS = listOf("post_shortcode", "tweet_id", "post_id", "id")
    private val FIELDS = listOf("category", "date") + TITLES + AUTHORS + IDS
    private val ABOUT = "prepare:${Ytdlp.INFO}[" + FIELDS.joinToString(",") { "{$it!j}" } + "]"

    /** What the line [ABOUT] made says of the file that is named after it, null for any other line. [url] is the post's. */
    fun read(line: String, url: String): Info? {
        if (!line.startsWith(Ytdlp.INFO)) return null
        val a = runCatching { JSONArray(line.removePrefix(Ytdlp.INFO)) }.getOrNull() ?: return Info("", "")
        fun words(v: Any?): String = when (v) {
            is JSONObject -> listOf("username", "screen_name", "handle", "name", "nick").firstNotNullOfOrNull { k -> words(v.opt(k)).ifEmpty { null } }.orEmpty()
            is JSONArray -> if (v.length() == 0) "" else words(v.opt(0))
            null, JSONObject.NULL, is Boolean -> ""
            else -> v.toString().trim()
        }
        fun first(names: List<String>) = names.firstNotNullOfOrNull { words(a.opt(FIELDS.indexOf(it))).ifEmpty { null } }.orEmpty()
        val text = first(TITLES).replace(Regex("<[^>]{1,300}>"), " ").trim()
        val date = first(listOf("date")).filter(Char::isDigit).take(8).takeIf { it.length == 8 && !it.startsWith("0") }.orEmpty()
        return Info(first(listOf("category")).replaceFirstChar(Char::uppercase), first(IDS), text.lineSequence().first().trim(), first(AUTHORS), date, text, url)
    }

    /** Tells about the posts of an account and downloads nothing. */
    fun listing(most: Int): List<String> = listOf("--config-ignore", "--no-input", "--no-colors", "-J", "--range", "1-$most", "-o", "sleep-request=1.5")

    /** The file [line] is about. One that was there already from an earlier try has a mark before it. */
    fun saved(line: String) = line.removePrefix("# ").trim()

    /** X keeps an account's pictures and videos on a page of their own. */
    fun whole(url: String): String = if (Regex("""https?://(?:www\.|mobile\.)?(?:x|twitter)\.com/\w+/?(?:[?#].*)?""", RegexOption.IGNORE_CASE).matches(url)) url.substringBefore('?').substringBefore('#').trimEnd('/') + "/media" else url

    /**
     * Whether something is missing after it ended with [code] and saved [count] files. When yt-dlp got
     * the video, a site that gallery-dl does not know or that has no photos is no loss.
     */
    fun partial(code: Int, photosOnly: Boolean, count: Int): Boolean = code != 0 && (!photosOnly || count > 0)

    /** Null when gallery-dl does not know the site either: then yt-dlp's reason is the one to show. */
    fun explain(output: String, site: String?): String? {
        fun has(vararg w: String) = w.any { output.contains(it, true) }
        return when {
            has("Unsupported URL", "No suitable extractor") -> null
            has("AuthRequired", "AuthenticationError", "login", "cookies", "401 ", "accounts/login") -> "${site ?: "이 사이트"} 로그인이 필요합니다. 로그인한 뒤 다시 시도해 주세요"
            has("NotFoundError", "404 ", "not found") -> "삭제됐거나 볼 수 없는 글입니다"
            has("ConnectionError", "Max retries exceeded", "NameResolutionError", "ConnectTimeout") -> Ytdlp.OFFLINE
            has("429 ") -> "사이트가 요청이 너무 많다고 합니다. 잠시 뒤 다시 시도해 주세요"
            else -> null
        }
    }
}
