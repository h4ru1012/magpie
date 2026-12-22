package com.h4ru.magpie

import org.json.JSONObject

/** How saved files are called. */
enum class Naming(val label: String) { ID("사이트_번호"), TITLE("제목"), DATE_TITLE("날짜_제목"), AUTHOR_TITLE("계정_제목") }

/** Folders made inside the save folder. */
enum class Folders(val label: String) { NONE("나누지 않음"), SITE("사이트별"), AUTHOR("사이트와 계정별") }

/** What the user wants of one link. The settings make the usual one, and each download keeps its own. */
data class Want(
    val sound: Boolean = false,
    /** Null: the best there is. */
    val height: Int? = 1080,
    val subs: Boolean = false,
    /** Seconds; null is the start or the end. */
    val from: Int? = null,
    val to: Int? = null,
    /** The post's own words, in a text file next to it. */
    val text: Boolean = false,
    val live: Boolean = false,
    /** When a post has several files, let the user choose which to keep. */
    val pick: Boolean = false,
    /** Android: where no other app sees it. */
    val hidden: Boolean = false,
    /** KB a second, 0 for no limit. */
    val rate: Int = 0,
    val naming: Naming = Naming.ID,
    val folders: Folders = Folders.NONE,
) {
    val cut get() = from != null || to != null

    fun json(): JSONObject = JSONObject().put("sound", sound).put("height", height ?: 0).put("subs", subs).put("from", from).put("to", to)
        .put("text", text).put("live", live).put("pick", pick).put("hidden", hidden).put("rate", rate).put("naming", naming.name).put("folders", folders.name)

    companion object {
        val HEIGHTS = listOf(null, 2160, 1440, 1080, 720, 480, 360)
        fun heightLabel(h: Int?) = h?.let { "${it}p까지" } ?: "최고 화질"

        fun of(o: JSONObject): Want = Want(
            o.optBoolean("sound"), o.optInt("height", 1080).takeIf { it > 0 }, o.optBoolean("subs"),
            if (o.has("from")) o.optInt("from") else null, if (o.has("to")) o.optInt("to") else null,
            o.optBoolean("text"), o.optBoolean("live"), o.optBoolean("pick"), o.optBoolean("hidden"), o.optInt("rate"),
            Naming.entries.firstOrNull { it.name == o.optString("naming") } ?: Naming.ID,
            Folders.entries.firstOrNull { it.name == o.optString("folders") } ?: Folders.NONE,
        )

        private val TIME = Regex("""(?:(?:(\d+):)?(\d{1,2}):)?(\d+)""")

        /** "1:02:03", "3:20" or "45" in seconds, null when it is none of these. */
        fun seconds(text: String): Int? {
            val (h, m, s) = TIME.matchEntire(text.trim())?.destructured ?: return null
            if (m.isNotEmpty() && s.length > 2) return null
            val all = (h.toLongOrNull() ?: 0) * 3600 + (m.toLongOrNull() ?: 0) * 60 + (s.toLongOrNull() ?: return null)
            return all.takeIf { it < 1_000_000 }?.toInt()
        }

        fun clock(seconds: Int): String =
            if (seconds >= 3600) "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60) else "%d:%02d".format(seconds / 60, seconds % 60)
    }
}

/** What is known about the post a file came from. */
data class Info(
    val site: String, val id: String, val title: String = "", val author: String = "",
    /** 20261222 */
    val date: String = "",
    val text: String = "", val url: String = "",
) {
    /** The name for a file whose working name is [old], which is kept when the wanted parts are unknown. */
    fun fileName(old: String, naming: Naming): String {
        val end = old.substringAfterLast('.', "")
        val name = when (naming) {
            Naming.ID -> return old
            Naming.TITLE -> title
            Naming.DATE_TITLE -> listOf(date, title).filter { it.isNotBlank() }.joinToString("_")
            Naming.AUTHOR_TITLE -> listOf(author, title).filter { it.isNotBlank() }.joinToString("_")
        }
        val safe = safe(name, 80)
        return if (title.isBlank() || safe.isEmpty()) old else if (end.isEmpty()) safe else "$safe.$end"
    }

    /** Below the save folder, without slashes at the ends. */
    fun folder(folders: Folders): String = when (folders) {
        Folders.NONE -> ""
        Folders.SITE -> safe(site, 40)
        Folders.AUTHOR -> listOf(safe(site, 40), safe(author, 60)).filter { it.isNotEmpty() }.joinToString("/")
    }

    fun asText(): String = buildString {
        if (title.isNotBlank()) appendLine(title)
        if (author.isNotBlank()) appendLine(author)
        if (date.length == 8) appendLine("${date.take(4)}-${date.substring(4, 6)}-${date.drop(6)}")
        if (url.isNotBlank()) appendLine(url)
        if (text.isNotBlank() && text.trim() != title.trim()) { appendLine(); appendLine(text.trim()) }
    }

    companion object {
        private val RESERVED = Regex("(?i)(con|prn|aux|nul|com\\d|lpt\\d)(\\..*)?")

        /** Usable as a file or folder name on Windows, Linux and Android. */
        fun safe(name: String, longest: Int): String {
            var s = name.map { if (it.isISOControl() || it in "\\/:*?\"<>|") ' ' else it }.joinToString("").replace(Regex("\\s+"), " ").trim()
            if (s.length > longest) s = s.take(if (s[longest - 1].isHighSurrogate()) longest - 1 else longest)
            // Linux counts bytes: 255 at most, and a letter takes up to four.
            while (s.toByteArray().size > 200) s = s.dropLast(if (s.last().isLowSurrogate()) 2 else 1)
            s = s.trim('.', ' ') // a dot in front hides it, one at the end Windows drops
            return if (RESERVED.matches(s)) "_$s" else s
        }

        /** From the line yt-dlp prints for each file, see [Ytdlp.INFO]. */
        fun read(json: String): Info? = runCatching {
            val o = JSONObject(json)
            fun s(vararg keys: String) = keys.firstNotNullOfOrNull { k -> o.opt(k)?.takeIf { it != JSONObject.NULL }?.toString()?.takeIf(String::isNotBlank) }.orEmpty()
            Info(s("extractor_key"), s("id"), s("title"), s("uploader", "channel", "uploader_id"), s("upload_date"), s("description"), s("webpage_url"))
        }.getOrNull()
    }
}
