package com.h4ru.magpie

import java.net.URI
import org.json.JSONArray
import org.json.JSONObject

/**
 * Boards and blogs whose page holds the photos and videos of a post in its text. Only what the
 * writer put there is taken: not the comments, nor the pictures around the text.
 */
internal object Boards {
    /**
     * [link]: finds a post's address in "host/path?query", without www. and m. [page]: where it is read, made of
     * the groups of [link]. [body]: the tag around the text, and [until] what follows it where
     * the site does not close its tags. [writer]: its first group is who wrote the post.
     */
    class Board(
        val site: String, val link: Regex, val page: String, val body: Regex,
        val writer: Regex? = null, val title: Regex? = null, val agent: String = "Mozilla/5.0",
        val until: String? = null,
        val picture: (String) -> String? = { it }, val read: ((String, Found) -> Post)? = null,
    )

    class Found(val board: Board, val groups: List<String>, url: String) {
        val id = groups.filter { !it.endsWith("/") && it.isNotEmpty() }.joinToString("-") { Html.decode(it).replace(Regex("""[^\p{L}\p{N}_-]+"""), "") }.take(60)
        val page = if (board.page.isEmpty()) Posts.secure(url.substringBefore('#')) else groups.foldIndexed(board.page) { i, page, g -> page.replace("{$i}", g) }
    }

    private const val PHONE = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Mobile Safari/537.36"
    private fun r(s: String) = Regex(s, RegexOption.IGNORE_CASE)

    private val ALL = listOf(
        Board("FMKorea", r("""fmkorea\.com/(?:(?!index)[\w-]+/)?(\d{6,})(?:[?#].*)?"""), "https://www.fmkorea.com/{0}", r("""<div[^>]*class="document_\d+_\d+[^"]*xe_content"""),
            r("""class=['"]member_\d+ member_plate['"][^>]*>(.*?)</a>"""), r("""np_18px_span">(.*?)</span>""")),
        Board("DogDrip", r("""dogdrip\.net/(?:[\w-]+/)?(\d{6,})(?:[?#].*)?"""), "https://www.dogdrip.net/{0}", r("""<div[^>]*class="document_\d+_\d+[^"]*xe_content"""),
            r("""class="[^"]*\bmember_\d+[^"]*"[^>]*>(.*?)</a>""")),
        Board("Ruliweb", r("""(?:bbs\.)?ruliweb\.com/((?:[\w-]+/)*)board/(\d+)/read/(\d+)(?:[?#].*)?"""), "https://bbs.ruliweb.com/{0}board/{1}/read/{2}", r("""<div[^>]*class="view_content"""),
            r("""class="nick[ "][^>]*>(.*?)</a>"""), r("""subject_inner_text">(.*?)</span>""")),
        Board("Inven", r("""inven\.co\.kr/board/(\w+)/(\d+)/(\d+)(?:[?#].*)?"""), "https://www.inven.co.kr/board/{0}/{1}/{2}", r("""<div[^>]*id="powerbbsContent""""),
            r("""class="articleWriter"><span[^>]*>(.*?)</span>"""), null, "Mozilla/5.0", null, { it.substringBefore("?MW=") }),
        Board("Clien", r("""clien\.net/service/board/(\w+)/(\d+)(?:[?#].*)?"""), "https://www.clien.net/service/board/{0}/{1}", r("""<div[^>]*class="post_article"""),
            r("""class="nickname">\s*(<span.*?</span>|<img[^>]*>)""")),
        Board("MLBPARK", r("""mlbpark\.donga\.com/mp/b\.php\?(?=(?:.*&)?b=(\w+))(?=(?:.*&)?id=(\d+)).*"""), "https://mlbpark.donga.com/mp/b.php?b={0}&id={1}&m=view", r("""<div[^>]*id=['"]contentDetail"""),
            r("""class=['"]nick['"]>(.*?)</span>""")),
        Board("NatePann", r("""pann\.nate\.com/(?:talk|b)/(\d+)(?:[?#].*)?"""), "https://pann.nate.com/talk/{0}", r("""<div[^>]*id="contentArea""""), r("""class="writer">(.*?)</a>""")),
        Board("Instiz", r("""instiz\.net/(\w+)/(\d+)(?:[?#].*)?"""), "https://www.instiz.net/{0}/{1}", r("""<div[^>]*id="memo_content_1"""")),
        Board("TodayHumor", r("""todayhumor\.co\.kr/board/view\.php\?(?=(?:.*&)?table=(\w+))(?=(?:.*&)?no=(\d+)).*"""), "https://www.todayhumor.co.kr/board/view.php?table={0}&no={1}", r("""<div[^>]*class="viewContent"""),
            r("""viewPageWriterNameSpan[^>]*name=['"](.*?)['"]"""), r("""<!--EAP_SUBJECT-->(.*?)<!--""")),
        Board("HumorUniv", r("""(?:web\.)?humoruniv\.com/board/(?:humor/)?read\.html\?(?=(?:.*&)?table=(\w+))(?=(?:.*&)?number=(\d+)).*"""), "https://m.humoruniv.com/board/read.html?table={0}&number={1}", r("""<wrap_copy\b"""),
            r("""hu_nick_txt>(.*?)</span>"""), null, PHONE, "<!--/wrap_copy"),
        Board("SLRClub", r("""slrclub\.com/v/(\w+)/(\d+)(?:[?#].*)?"""), "https://m.slrclub.com/v/{0}/{1}", r("""<div[^>]*id="userct""""), null, null, PHONE),
        Board("SLRClub", r("""slrclub\.com/bbs/vx2\.php\?(?=(?:.*&)?id=(\w+))(?=(?:.*&)?no=(\d+)).*"""), "https://m.slrclub.com/v/{0}/{1}", r("""<div[^>]*id="userct""""), null, null, PHONE),
        Board("82cook", r("""82cook\.com/entiz/read\.php\?(?=(?:.*&)?num=(\d+)).*"""), "https://www.82cook.com/entiz/read.php?num={0}", r("""<div[^>]*id="articleBody""""),
            r("""class="readLeft">.*?<strong>(.*?)</strong>"""), r("""class="title bbstitle">(.*?)</h4>""")),
        Board("eToLAND", r("""etoland\.co\.kr/b/(\w+)/view/(?:[^?#]*-)?(\d+)(?:[?#].*)?"""), "", r("""<div[^>]*class="view-content"""),
            r("""class="nickname[^"]*">(.*?)</span>"""), r("""<h1\b[^>]*>(.*?)</h1>"""), PHONE, null, { it.substringAfterLast("/https://").let { real -> if (real == it) it else "https://$real" } }),
        Board("Brunch", r("""brunch\.co\.kr/(@@?[\w-]+)/(\d+)(?:[?#].*)?"""), "https://brunch.co.kr/{0}/{1}", r("""<div[^>]*id="ArticleView""""), r("""<meta name="author" content="(.*?)""""), null, "Mozilla/5.0", null, ::kakao),
        Board("Velog", r("""velog\.io/@([\w.-]+)/(?!posts(?:[/?#]|$)|series(?:[/?#]|$)|about(?:[/?#]|$))([^/?#]+)/?(?:[?#].*)?"""), "https://velog.io/@{0}/{1}", r("""<div[^>]*class="velog-typography"""), r("""rel="author"[^>]*>(.*?)</a>""")),
        Board("Ameblo", r("""ameblo\.jp/([\w-]+)/(?:entry|image)-(\d+)(?:-\d+)?\.html(?:[?#].*)?"""), "https://ameblo.jp/{0}/entry-{1}.html", r("""<div[^>]*id="entryBody""""), r("""ameblo\.jp/([\w-]+)/entry-"""), r("""property="og:title" content="『(.*?)』""""), "Mozilla/5.0", null,
            { u -> u.takeIf { "/user_images/" in it }?.substringBefore("?") }),
        Board("note", r("""note\.com/([\w-]+)/n/(n[0-9a-f]+)/?(?:[?#].*)?"""), "https://note.com/api/v3/notes/{1}", r("""<div"""), read = ::note),
        Board("Giphy", r("""giphy\.com/(?:gifs|stickers)/(?:[^/?#]*-)?(\w{8,})(?:[/?#].*)?"""), "", r("""<div"""), read = ::giphy),
        Board("Lemon8", r("""lemon8-app\.com/(@?[\w.-]+)/(\d{15,})(?:[/?#].*)?"""), "https://www.lemon8-app.com/{0}/{1}", r("""<div"""), read = ::lemon8),
        Board("Telegram", r("""t(?:elegram)?\.me/(?:s/)?(\w{4,})/(\d+)/?(?:[?#].*)?"""), "https://t.me/{0}/{1}?embed=1&mode=tme", r("""<div"""), read = ::telegram),
    )

    private val PLAIN = Regex("""^https?://(?:www\.)?(?:m\.)?""", RegexOption.IGNORE_CASE)

    fun find(url: String): Found? {
        if (!url.startsWith("http", true)) return null
        val u = url.replace(PLAIN, "")
        return ALL.firstNotNullOfOrNull { b -> b.link.matchEntire(u)?.let { Found(b, it.groupValues.drop(1), url) } }
    }

    fun load(found: Found): Post {
        val html = Posts.page(found.page, found.board.agent, found.board.site)
        return found.board.read?.invoke(html, found) ?: read(html, found)
    }

    private fun unreadable(site: String): Nothing = throw DownloadException("${site}에서 글을 읽지 못했습니다. 지워졌거나 로그인해야 보이는 글일 수 있습니다")

    fun read(html: String, found: Found): Post {
        val b = found.board
        val start = b.body.find(html) ?: unreadable(b.site)
        val body = Html.inside(html, b.body)!!.let { if (b.until != null) it.substringBefore(b.until) else it }
        val title = b.title?.find(html)?.let { Html.words(it.groupValues[1]) }
            ?: Html.meta(html, "og:title").ifEmpty { Html.words(Regex("<title[^>]*>([\\s\\S]*?)</title>").find(html)?.groupValues?.get(1).orEmpty()) }.replace(TAIL, "")
        val writer = b.writer?.find(html)?.groupValues?.get(1)?.let { w -> Html.words(w).ifEmpty { Html.tags(w).firstOrNull()?.get("alt").orEmpty() } }.orEmpty()
        val day = DAY.findAll(html.substring(maxOf(0, start.range.first - 8000), start.range.first)).lastOrNull()?.let { it.groupValues[1] + it.groupValues[2] + it.groupValues[3] }.orEmpty().ifEmpty { day(Html.meta(html, "article:published_time").ifEmpty { Regex(""""datePublished"\s*:\s*"([^"]*)""").find(html)?.groupValues?.get(1).orEmpty() }) }
        return post(found, title, writer, day, body, b.picture)
    }

    /** A site's own name after the title. */
    private val TAIL = Regex("""\s*(?:[|:]\s*(?:클리앙|네이트 판|MLBPARK|인스티즈)|- (?:DogDrip\.Net.*|SLR클럽|velog))\s*$""")
    private val DAY = Regex("""\b(20\d\d)[-./](0[1-9]|1[0-2])[-./](0[1-9]|[12]\d|3[01])(?!\d)""")

    private fun post(found: Found, title: String, writer: String, day: String, body: String, picture: (String) -> String?): Post {
        val videos = LinkedHashSet<String>()
        val photos = LinkedHashSet<String>()
        fun full(link: String) = runCatching { URI(found.page).resolve(link.trim().replace(" ", "%20")).toString() }.getOrNull()?.takeIf { it.startsWith("http") }?.let(Posts::secure)
        for (t in Html.tags(body.replace(FILM) { m -> firstSource(m.value) })) when (t.name) {
            "img" -> if (!decoration(t)) SOURCES.firstNotNullOfOrNull { s -> t[s].takeIf { it.isNotEmpty() && !it.startsWith("data:") } }?.let(::full)?.let(picture)?.let { photos += it }
            "video", "source" -> t["src"].ifEmpty { t["data-src"] }.takeIf { it.isNotEmpty() && !it.startsWith("blob:") && !t["type"].startsWith("image/") }?.let(::full)?.let { videos += it.substringBefore('#') }
            "iframe", "figure" -> t["src"].ifEmpty { t["data-src"] }.let(::full)?.takeIf { l -> Links.host(l)?.let(Links::domain) in PLAYERS }?.let { videos += it }
        }
        // The still picture of a video is not one of the photos.
        return Post("${found.board.site}_${found.id}", Info(found.board.site, found.id, title, writer, day, Html.words(body), found.page), videos.toList(), photos.toList())
    }

    private val FILM = Regex("""<video\b[\s\S]*?</video>""", RegexOption.IGNORE_CASE)

    /** The sources of one <video> are the same film in several formats, the best liked first. */
    private fun firstSource(video: String): String {
        val own = Html.tags(video).any { it.name == "video" && it["src"].ifEmpty { it["data-src"] }.isNotEmpty() }
        var n = 0
        return SOURCE.replace(video) { if (!own && n++ == 0) it.value else "" }
    }

    private val SOURCE = Regex("""<source\b(?:[^>"']|"[^"]*"|'[^']*')*>""", RegexOption.IGNORE_CASE)
    private val SOURCES = listOf("img_file_url", "data-original", "data-src", "data-lazy-src", "src")
    private val PLAYERS = setOf("youtube.com", "youtube-nocookie.com", "vimeo.com", "streamable.com", "dailymotion.com")

    /** Smileys and the like. */
    private fun decoration(t: Html.Tag): Boolean {
        val small = listOf("width", "height").all { side -> t[side].removeSuffix("px").toIntOrNull().let { it != null && it <= 80 } }
        val source = t["src"]
        return small || Regex("""\b(?:emoji|emoticon|sticker|icon)\b""", RegexOption.IGNORE_CASE).containsMatchIn(t["class"]) || source.substringBefore('?').endsWith(".svg", true) || "/emoticon/" in source || "/icon/" in source || source.startsWith("/images/")
    }

    /** The picture as it was uploaded, not the smaller one made of it. HEIC stays as the WebP made of it, which more can show. */
    private fun kakao(link: String): String = link.substringAfter("fname=", "").let(Html::decode).takeIf { it.startsWith("http") && !it.substringBefore('?').endsWith(".heic", true) }?.replace("http://", "https://") ?: link

    private fun note(text: String, found: Found): Post {
        val note = runCatching { JSONObject(text).getJSONObject("data") }.getOrNull() ?: unreadable("note")
        val by = note.optJSONObject("user")
        return post(found, note.optString("name"), by?.optString("nickname").orEmpty(), day(note.optString("publish_at")), if (note.isNull("body")) "" else note.optString("body")) { it.substringBefore('?') }
            .let { p -> Post(p.name, p.info.copy(url = "https://note.com/${found.groups[0]}/n/${found.groups[1]}"), p.videos, p.photos) }
    }

    private fun day(iso: String) = DAY.find(iso)?.let { it.groupValues[1] + it.groupValues[2] + it.groupValues[3] }.orEmpty()

    private fun giphy(html: String, found: Found): Post {
        val title = Html.meta(html, "og:title").substringBefore(" - Find & Share").ifEmpty { unreadable("Giphy") }
        return Post("Giphy_${found.id}", Info("Giphy", found.id, title, title.substringAfter(" GIF by ", ""), "", title, found.page), emptyList(), listOf("https://i.giphy.com/media/${found.id}/giphy.gif"))
    }

    private fun lemon8(html: String, found: Found): Post {
        val data = Regex("""data-ttark="__remixContext">([^<]+)""").find(html)?.let { runCatching { JSONObject(Html.decode(it.groupValues[1])) }.getOrNull() }
        val post = data?.let { search(it) { o -> o.optString("groupId") == found.groups[1] && o.has("content") } } ?: unreadable("Lemon8")
        val photos = post.optJSONArray("imageList")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("url")?.takeIf { l -> l.startsWith("https://") } } }.orEmpty()
        val text = Html.words(post.optString("content"))
        val video = post.optJSONObject("video")?.let { v -> search(v) { it.optString("url").startsWith("https://") } }?.optString("url")
        val day = post.optLong("publishTime").takeIf { it > 0 }?.let { day(java.time.Instant.ofEpochSecond(it).toString()) }.orEmpty()
        val by = post.optJSONObject("author")?.let { a -> a.optString("nickName").ifEmpty { a.optString("linkName") } }.orEmpty()
        return Post("Lemon8_${found.groups[1]}", Info("Lemon8", found.groups[1], post.optString("title").ifEmpty { text.lineSequence().first() }, by, day, text, found.page), listOfNotNull(video), if (video != null) emptyList() else photos)
    }

    private fun search(o: Any?, fits: (JSONObject) -> Boolean): JSONObject? = when (o) {
        is JSONObject -> if (fits(o)) o else o.keys().asSequence().firstNotNullOfOrNull { search(o.opt(it), fits) }
        is JSONArray -> (0 until o.length()).firstNotNullOfOrNull { search(o.opt(it), fits) }
        else -> null
    }

    private fun telegram(html: String, found: Found): Post {
        if ("tgme_widget_message_owner_name" !in html) unreadable("Telegram")
        val photos = Regex("""tgme_widget_message_photo_wrap[^>]*?background-image:url\('(https://[^']+)'\)""").findAll(html).map { it.groupValues[1] }.toList()
        val videos = Html.tags(html).filter { it.name == "video" }.map { it["src"] }.filter { it.startsWith("https://") }.distinct()
        if (photos.isEmpty() && videos.isEmpty() && "message_video_player" in html) throw DownloadException("Telegram이 이 영상은 앱에서만 보여 줍니다")
        val text = Html.words(Html.inside(html, r("""<div[^>]*class="[^"]*js-message_text""")).orEmpty())
        val by = Html.words(Regex("""owner_name"[^>]*>(.*?)</a>""").find(html)?.groupValues?.get(1).orEmpty())
        val day = day(Regex("""<time datetime="([^"]*)" class="datetime""").find(html)?.groupValues?.get(1).orEmpty())
        return Post("Telegram_${found.id}", Info("Telegram", found.id, text.lineSequence().first(), by, day, text, "https://t.me/${found.groups[0]}/${found.groups[1]}"), videos, photos)
    }
}
