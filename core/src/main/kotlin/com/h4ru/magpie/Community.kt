package com.h4ru.magpie

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/** The posts that YouTube channels write beside their videos. yt-dlp and gallery-dl do not know them. */
object Community {
    private const val SITE = "Youtube"
    private val POST = Regex("""https?://(?:(?:www|m)\.)?youtube\.com/(?:post/|[^?#]+/(?:community|posts)/?\?(?:[^#]*&)?lb=)(Ug[\w-]{10,})(?:[/?&#].*)?""", RegexOption.IGNORE_CASE)

    fun id(url: String): String? = POST.matchEntire(url)?.groupValues?.get(1)

    /** Blocks. The login is used only for a post that is not shown without. */
    fun load(id: String, cookies: String? = null): Post {
        val url = "https://www.youtube.com/post/$id"
        read(Posts.page(url, site = "YouTube"), id)?.takeIf { it.photos.isNotEmpty() || it.videos.isNotEmpty() || !loggedIn(cookies) }?.let { return it }
        return cookies?.takeIf(::loggedIn)?.let { read(Posts.page(url, site = "YouTube", more = mapOf("Cookie" to it)), id) }
            ?: throw DownloadException("YouTube에서 게시물을 읽지 못했습니다. 지워졌거나 회원만 볼 수 있는 게시물일 수 있습니다. 회원이면 설정에서 youtube.com 에 로그인한 뒤 다시 시도해 주세요")
    }

    private val CHANNEL = Regex("""(https?://(?:(?:www|m)\.)?youtube\.com/(?:@[^/?#]+|channel/[^/?#]+|c/[^/?#]+|user/[^/?#]+))(/[^?#]*)?([?#].*)?""", RegexOption.IGNORE_CASE)
    private val TAB = Regex("""/(?:posts|community)/?""", RegexOption.IGNORE_CASE)

    /** Whether [url] is all that a channel wrote. */
    fun isTab(url: String) = id(url) == null && CHANNEL.matchEntire(url)?.groupValues?.get(2)?.let(TAB::matches) == true

    /** Where the posts of the channel [url] are, null when it is none. */
    fun tab(url: String): String? = if (id(url) != null) null else CHANNEL.matchEntire(url)?.let { it.groupValues[1] + "/posts" }

    /** The newest [most] posts of a channel. Blocks; [goOn] may throw to stop. */
    fun list(url: String, most: Int, cookies: String? = null, goOn: () -> Unit = {}): Listing {
        val own = cookies?.takeIf(::loggedIn)
        val html = Posts.page(tab(url) ?: url, site = "YouTube", more = own?.let { mapOf("Cookie" to it) }.orEmpty())
        val data = data(html) ?: throw DownloadException("YouTube에서 게시물 목록을 읽지 못했습니다")
        val title = data.optJSONObject("metadata")?.optJSONObject("channelMetadataRenderer")?.optString("title").orEmpty()
        val version = Regex(""""INNERTUBE_CLIENT_VERSION":"([\d.]+)"""").find(html)?.groupValues?.get(1)
        val out = LinkedHashMap<String, Listing.Entry>()
        if (version != null) follow(page(data, out), out, most) { next ->
            goOn()
            val body = JSONObject().put("context", JSONObject().put("client", JSONObject().put("clientName", "WEB").put("clientVersion", version).put("hl", "ko"))).put("continuation", next)
            // What is there already is worth more than the rest.
            try { Posts.answer("$HOME/youtubei/v1/browse?prettyPrint=false", body.toString(), "YouTube", own?.let(::signed).orEmpty()) } catch (_: DownloadException) { null }
        }
        return Listing(if (title.isEmpty()) "게시물" else "$title 게시물", out.values.take(most), emptyMap(), 0, 0)
    }

    /** Reads on from [first] until there are [most]. A page of nothing but words adds none, and older posts may still have pictures. */
    internal fun follow(first: String?, out: MutableMap<String, Listing.Entry>, most: Int, ask: (String) -> String?) {
        var next = first
        var empty = 0
        while (next != null && out.size < most && empty < EMPTY) {
            val before = out.size
            val more = ask(next) ?: return
            next = runCatching { page(JSONObject(more), out) }.getOrNull()?.takeIf { it != next }
            empty = if (out.size == before) empty + 1 else 0
        }
    }

    /** So many pages in a row without anything to download are the end: about a hundred posts. */
    private const val EMPTY = 10
    private const val HOME = "https://www.youtube.com"
    private fun cookie(cookies: String, name: String) = cookies.split(';').firstOrNull { it.trim().startsWith("$name=") }?.substringAfter('=')?.trim()?.ifEmpty { null }
    private fun key(cookies: String) = cookie(cookies, "SAPISID") ?: cookie(cookies, "__Secure-3PAPISID")
    /** YouTube gives cookies to everybody. */
    private fun loggedIn(cookies: String?) = cookies != null && key(cookies) != null

    /** What YouTube's own page sends along with a login. */
    private fun signed(cookies: String): Map<String, String> {
        val now = System.currentTimeMillis() / 1000
        val hash = java.security.MessageDigest.getInstance("SHA-1").digest("$now ${key(cookies)} $HOME".toByteArray()).joinToString("") { "%02x".format(it) }
        return mapOf("Cookie" to cookies, "Authorization" to "SAPISIDHASH ${now}_$hash", "X-Origin" to HOME, "Origin" to HOME)
    }

    /** Adds the posts in [o] to [out]. Returns what to ask for the next ones with. */
    internal fun page(o: Any?, out: MutableMap<String, Listing.Entry>): String? {
        var next: String? = null
        when (o) {
            is JSONArray -> {
                // The page has other lists that go on, which have no posts.
                val all = (0 until o.length()).mapNotNull(o::optJSONObject)
                val posts = all.mapNotNull { it.optJSONObject("backstagePostThreadRenderer")?.optJSONObject("post") }
                if (posts.isEmpty()) all.forEach { page(it, out)?.let { t -> next = t } }
                else {
                    posts.forEach { p -> p.keys().asSequence().firstNotNullOfOrNull(p::optJSONObject)?.let(::entry)?.let { out.putIfAbsent(it.url, it) } }
                    next = all.firstNotNullOfOrNull { it.optJSONObject("continuationItemRenderer") }?.optJSONObject("continuationEndpoint")?.optJSONObject("continuationCommand")?.optString("token")?.ifEmpty { null }
                }
            }
            is JSONObject -> for (k in o.keys()) page(o.opt(k), out)?.let { next = it }
        }
        return next
    }

    private fun entry(found: JSONObject): Listing.Entry? {
        val id = found.optString("postId").ifEmpty { return null }
        val p = post(found, id)
        // Those without a picture or video have nothing to download.
        if (p.photos.isEmpty() && p.videos.isEmpty() && !found.has("sponsorsOnlyBadge")) return null
        val what = if (p.videos.isNotEmpty()) "영상" else if (p.photos.size > 1) "사진 ${p.photos.size}장" else "사진"
        return Listing.Entry("$HOME/post/$id", if (p.info.title.isEmpty()) what else "[$what] ${p.info.title}", 0)
    }

    /** Null when the post is not in [html]. */
    fun read(html: String, id: String): Post? {
        return post(find(data(html) ?: return null, id) ?: return null, id)
    }

    private fun data(html: String): JSONObject? = DATA.find(html)?.let { start -> runCatching { JSONObject(JSONTokener(html.substring(start.range.last))) }.getOrNull() }

    private fun post(found: JSONObject, id: String): Post {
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
