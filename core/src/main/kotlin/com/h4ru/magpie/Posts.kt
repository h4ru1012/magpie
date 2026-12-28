package com.h4ru.magpie

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder

/** A post that was read here and not by yt-dlp or gallery-dl. [name]: how the names of its files begin. */
class Post(val name: String, val info: Info, val videos: List<String>, val photos: List<String>) {
    /** For the list on the screen. */
    val title get() = listOf(info.author.let { if (it.isEmpty() || info.site != "Threads") it else "@$it" }, info.title).filter { it.isNotEmpty() }.joinToString("  ")
}

/** Sites that many use but that neither yt-dlp nor gallery-dl knows. */
object Posts {
    fun isHere(url: String) = Threads.isHere(url) || Community.id(url) != null || Boards.find(url) != null

    /** One name for the post, whichever of its addresses is given. */
    fun key(url: String): String? = Threads.code(url)?.let { "threads:$it" } ?: Community.id(url)?.let { "youtube:$it" } ?: Boards.find(url)?.let { "${it.board.site}:${it.id}".lowercase() }

    /** Null for a link that is not one of these. Blocks. [height]: the largest video wanted. [cookies]: the user's own for a domain, as a browser sends them. */
    fun load(url: String, height: Int?, sound: Boolean, cookies: (String) -> String? = { null }): Post? {
        val post = when {
            Threads.isHere(url) -> Threads.load(url, height)
            Community.id(url) != null -> Community.load(Community.id(url)!!, cookies("youtube.com"))
            else -> Boards.load(Boards.find(url) ?: return null)
        }
        if (sound && post.videos.isEmpty()) throw DownloadException("이 글에는 소리를 꺼낼 영상이 없습니다")
        if (post.videos.isEmpty() && post.photos.isEmpty()) throw DownloadException("이 글에는 사진이나 영상이 없습니다")
        return post
    }

    /** Where [url] leads to, null when it does not lead anywhere else. Blocks. */
    internal fun moved(url: String, site: String): String? = try {
        val c = open(url, "Mozilla/5.0")
        try {
            c.instanceFollowRedirects = false
            when (c.responseCode) {
                301, 302, 303, 307, 308 -> c.getHeaderField("Location")?.let { URL(URL(url), it).toString() }
                429 -> throw busy(site)
                in 500..599 -> throw IOException("HTTP ${c.responseCode}")
                else -> null
            }
        } finally { c.disconnect() }
    } catch (e: IOException) { throw DownloadException("${Ytdlp.OFFLINE} (${e.message})") }

    private fun busy(site: String) = DownloadException("${site}에서 요청이 너무 많다고 합니다. 잠시 뒤 다시 시도해 주세요")

    /** [url] over an encrypted connection, as browsers ask for what is on an encrypted page. Android allows no other. */
    internal fun secure(url: String) = if (url.startsWith("http://", true)) "https://" + url.substring(7) else url

    private fun open(url: String, agent: String, more: Map<String, String> = emptyMap()) = (URL(secure(url)).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 20_000
        setRequestProperty("User-Agent", agent)
        // Without all of these a Threads page comes empty and gets its posts with scripts.
        for ((name, value) in listOf("Accept" to "text/html", "Accept-Language" to "ko,en;q=0.8", "Sec-Fetch-Mode" to "navigate", "Sec-Fetch-Dest" to "document", "Sec-Fetch-Site" to "none") + more.toList()) setRequestProperty(name, value)
    }

    /** What [url] answers to [body]. */
    internal fun answer(url: String, body: String, site: String, more: Map<String, String>): String = try {
        val c = open(url, "Mozilla/5.0", more + ("Content-Type" to "application/json"))
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            c.outputStream.use { it.write(body.toByteArray()) }
            if (c.responseCode == 429) throw busy(site)
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            String(c.inputStream.use { it.readBytes() })
        } finally { c.disconnect() }
    } catch (e: IOException) { throw DownloadException("${Ytdlp.OFFLINE} (${e.message})") }

    /** What a browser would be given at [url]. */
    internal fun page(url: String, agent: String = "Mozilla/5.0", site: String, moves: Int = 5, more: Map<String, String> = emptyMap()): String = try {
        val c = open(url, agent, more)
        try {
            when (val code = c.responseCode) {
                200 -> {}
                // The older Java does not follow these by itself.
                307, 308 -> URL(URL(url), c.getHeaderField("Location") ?: throw IOException("HTTP $code")).toString().let { to ->
                    if (moves == 0 || !to.startsWith("https://")) throw IOException("HTTP $code")
                    return page(to, agent, site, moves - 1, more.takeIf { Links.host(to) == Links.host(url) }.orEmpty())
                }
                404, 410 -> throw DownloadException("지워졌거나 없는 글입니다")
                401, 403 -> throw DownloadException("${site}에서 글을 보여 주지 않습니다. 로그인해야 보이는 글이거나 접속이 막혔을 수 있습니다")
                429, 430 -> throw busy(site)
                else -> throw IOException("HTTP $code")
            }
            val bytes = c.inputStream.use { it.readBytes() }
            val named = CHARSET.find(c.contentType.orEmpty()) ?: CHARSET.find(String(bytes, 0, minOf(bytes.size, 3000), Charsets.ISO_8859_1))
            val charset = named?.groupValues?.get(1)?.let { if (it.lowercase() in KOREAN) "MS949" else it }
            String(bytes, runCatching { charset(charset ?: "UTF-8") }.getOrDefault(Charsets.UTF_8))
        } finally { c.disconnect() }
    } catch (e: IOException) { throw DownloadException("${Ytdlp.OFFLINE} (${e.message})") }

    private val CHARSET = Regex("""charset=["']?([\w-]+)""", RegexOption.IGNORE_CASE)
    private val KOREAN = setOf("euc-kr", "ks_c_5601-1987", "ksc5601", "cp949")
}

/** The little of HTML that is needed to find a post's pictures. */
internal object Html {
    private val TAG = Regex("""<(img|video|source|iframe|figure)\b(?:[^>"']|"[^"]*"|'[^']*')*>""", RegexOption.IGNORE_CASE)
    private val ATTRIBUTE = Regex("""([\w-]+)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'>]+))""")
    private val ENTITY = Regex("""&(?:#(\d{1,7})|#[xX]([0-9a-fA-F]{1,6})|(\w+));""")
    private val NAMED = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ")

    class Tag(val name: String, val attributes: Map<String, String>) { operator fun get(name: String) = attributes[name].orEmpty() }

    fun tags(html: String): List<Tag> = TAG.findAll(html.replace(COMMENT, "")).map { m ->
        Tag(m.groupValues[1].lowercase(), ATTRIBUTE.findAll(m.value).associate { a -> a.groupValues[1].lowercase() to plain(a.groupValues[2] + a.groupValues[3] + a.groupValues[4]) })
    }.toList()

    fun plain(text: String) = ENTITY.replace(text) { m ->
        val (ten, hex, name) = m.destructured
        val n = ten.toIntOrNull() ?: hex.toIntOrNull(16)
        if (n != null) runCatching { String(Character.toChars(n)) }.getOrDefault("") else NAMED[name] ?: m.value
    }.trim()

    /** The words of [html] on lines of their own. */
    fun words(html: String): String = plain(html.replace(COMMENT, "").replace(UNSEEN, "").replace(BREAK, "\n").replace(ANY, "")).lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")

    private val COMMENT = Regex("""<!--[\s\S]*?-->""")
    private val UNSEEN = Regex("""<(script|style|video)\b[\s\S]*?</\1>""", RegexOption.IGNORE_CASE)
    private val BREAK = Regex("""<(?:br|/p|/div|/li|/h\d)\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val ANY = Regex("""<[^>]*>""")

    /** The inside of the first element whose opening tag [opening] finds, up to where it is closed. */
    fun inside(html: String, opening: Regex): String? {
        val start = opening.find(html) ?: return null
        val name = Regex("""<([\w-]+)""").find(start.value)!!.groupValues[1]
        val begin = html.indexOf('>', start.range.last).let { if (it < 0) return null else it + 1 }
        var depth = 1
        for (m in Regex("""<(/?)$name(?=[\s>])""", RegexOption.IGNORE_CASE).findAll(html, begin)) {
            depth += if (m.groupValues[1].isEmpty()) 1 else -1
            if (depth == 0) return html.substring(begin, m.range.first)
        }
        return html.substring(begin)
    }

    fun meta(html: String, name: String): String {
        val tag = Regex("""<meta\b[^>]*(?:property|name)=["']${Regex.escape(name)}["'][^>]*>""", RegexOption.IGNORE_CASE).find(html)?.value ?: return ""
        return Regex("""content=(?:"([^"]*)"|'([^']*)')""").find(tag)?.let { plain(it.groupValues[1] + it.groupValues[2]) }.orEmpty()
    }

    fun decode(text: String): String = runCatching { URLDecoder.decode(text, "UTF-8") }.getOrDefault(text)
}
