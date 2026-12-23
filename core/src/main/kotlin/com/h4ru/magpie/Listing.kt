package com.h4ru.magpie

import org.json.JSONArray
import org.json.JSONObject

/** Which of an account's new posts are wanted. [only] and [without] are words with commas between them. */
data class Sieve(val only: String = "", val without: String = "", val shorts: Boolean = true, /** Seconds. */ val least: Int = 0) {
    fun takes(e: Listing.Entry): Boolean {
        fun has(words: String) = words(words).any { e.title.contains(it, true) }
        return (words(only).isEmpty() || has(only)) && !has(without) && (shorts || "/shorts/" !in e.url) && (e.seconds == 0 || e.seconds >= least)
    }

    private fun words(text: String) = text.split(',').map(String::trim).filter(String::isNotEmpty)

    fun json(): JSONObject = JSONObject().put("only", only).put("without", without).put("shorts", shorts).put("least", least)

    companion object { fun of(o: JSONObject) = Sieve(o.optString("only"), o.optString("without"), o.optBoolean("shorts", true), o.optInt("least")) }
}

/** What is behind a link, told before anything is downloaded. */
class Listing(val title: String, /** Empty for a single post. */ val entries: List<Entry>, /** Roughly how many bytes each height takes, tallest first. */ val sizes: Map<Int, Long>, val sound: Long, val seconds: Int, /** The limit it was asked with counts files and not posts. */ private val byFile: Boolean = false) {
    /** [group]: an account's page has several lists. [waits]: a broadcast that is on air or has not begun. */
    class Entry(val url: String, val title: String, val seconds: Int, val group: Int = 0, val waits: Boolean = false)

    /**
     * Entries that are not among the keys [seen], when at most [most] of each list were asked for. When a post is
     * deleted an old one moves up into a list that was cut off: what comes after the last one seen is old.
     */
    fun unseen(seen: Collection<String>, most: Int): List<Entry> = entries.groupBy { it.group }.values.flatMap { list ->
        val known = list.map { Links.key(it.url) in seen }
        val last = known.lastIndexOf(true)
        val whole = !byFile && list.size < most
        list.filterIndexed { i, _ -> !known[i] && (whole || last < 0 || i < last) }
    }

    /** Bytes for at most [height] lines, null when the site does not tell. */
    fun size(height: Int?): Long? = (sizes.entries.firstOrNull { height == null || it.key <= height } ?: sizes.entries.lastOrNull())?.value?.takeIf { it > 0 }

    companion object {
        /** yt-dlp options before the link. */
        fun options(most: Int = 300): List<String> = listOf("-J", "--flat-playlist", "--no-playlist", "--playlist-end", "$most", "--no-warnings")

        /** From yt-dlp's output, null when it has none. */
        fun read(output: String): Listing? {
            val o = output.lineSequence().firstOrNull { it.startsWith("{") }?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null
            val entries = mutableListOf<Entry>()
            collect(o, entries)
            val (sizes, sound) = sizes(o)
            return Listing(o.optString("title"), entries.distinctBy { Links.key(it.url) }, sizes, sound, o.optDouble("duration", 0.0).let { if (it.isNaN()) 0 else it.toInt() })
        }

        /** From gallery-dl's -j output: a list of [kind, address, facts]. */
        fun gallery(output: String): Listing {
            val from = output.indexOf("\n[").let { if (output.startsWith("[") && !output.startsWith("[gallery")) 0 else it + 1 }
            var a: JSONArray? = null
            // Warnings may stand before it, and they begin with a bracket too.
            var at = from
            while (at in 0 until output.length) {
                a = runCatching { JSONArray(output.substring(at)) }.getOrNull()?.takeIf { it.length() == 0 || it.optJSONArray(0) != null }
                if (a != null) break
                at = output.indexOf("\n[", at).let { if (it < 0) output.length else it + 1 }
            }
            val out = mutableListOf<Entry>()
            var who = ""
            for (i in 0 until (a?.length() ?: 0)) {
                val o = a?.optJSONArray(i)?.let { it.optJSONObject(it.length() - 1) } ?: continue
                fun s(key: String) = o.opt(key)?.takeIf { it != JSONObject.NULL && it !is JSONObject }?.toString().orEmpty()
                val author = o.optJSONObject("author") ?: o.optJSONObject("user")
                val url = when (s("category")) {
                    "twitter" -> s("tweet_id").ifEmpty { null }?.let { "https://x.com/i/status/$it" }
                    "bluesky" -> s("post_id").ifEmpty { null }?.let { "https://bsky.app/profile/${author?.optString("handle")}/post/$it" }
                    else -> listOf("post_url", "webpage_url", "permalink").map(::s).firstOrNull { Links.host(it) != null }
                } ?: continue
                val name = author?.optString("handle")?.ifEmpty { null } ?: author?.optString("name") ?: s("username")
                if (who.isEmpty()) who = name
                val text = listOf("content", "text", "description", "title").map(::s).firstOrNull { it.isNotBlank() }?.replace('\n', ' ')
                out += Entry(url, (if (name.isEmpty()) "" else "@$name  ") + (text ?: url), 0)
            }
            return Listing(who, out.distinctBy { it.url }, emptyMap(), 0, 0, true)
        }

        /** An account's page has its videos, shorts and streams as lists inside the list. */
        private fun collect(o: JSONObject, out: MutableList<Entry>, group: Int = 0) {
            val all = o.optJSONArray("entries") ?: return
            for (i in 0 until all.length()) {
                val e = all.optJSONObject(i) ?: continue
                if (e.has("entries")) { collect(e, out, i + 1); continue }
                // Without a link of its own it is a part of one post.
                val url = e.optString("url").takeIf { Links.host(it) != null && e.optString("_type").startsWith("url") } ?: continue
                out += Entry(url, e.opt("title")?.takeIf { it != JSONObject.NULL }?.toString() ?: url, e.optDouble("duration", 0.0).let { if (it.isNaN()) 0 else it.toInt() }, group, e.optString("live_status") in setOf("is_live", "is_upcoming"))
            }
        }

        private fun sizes(o: JSONObject): Pair<Map<Int, Long>, Long> {
            val all = o.optJSONArray("formats") ?: return emptyMap<Int, Long>() to 0L
            val seconds = o.optDouble("duration", 0.0).takeIf { it > 0 } ?: 0.0
            val formats = (0 until all.length()).mapNotNull(all::optJSONObject)
            fun bytes(f: JSONObject): Long = f.optLong("filesize").takeIf { it > 0 } ?: f.optLong("filesize_approx").takeIf { it > 0 } ?: (f.optDouble("tbr", 0.0).takeIf { it > 0 } ?: 0.0).let { (it * 125 * seconds).toLong() }
            fun has(f: JSONObject, what: String) = f.optString(what, "none").let { it != "none" && it != "null" }
            val sound = formats.filter { has(it, "acodec") && !has(it, "vcodec") }.maxByOrNull { (if (it.optString("acodec").startsWith("mp4a")) 1L shl 40 else 0L) + bytes(it) }?.let(::bytes) ?: 0L
            // The same choice as in [Ytdlp.options]: H.264 first.
            val sizes = formats.filter { has(it, "vcodec") && it.optInt("height") > 0 }.groupBy { minOf(it.optInt("height"), it.optInt("width").takeIf { w -> w > 0 } ?: Int.MAX_VALUE) }
                .mapValues { (_, same) -> same.maxBy { (if (it.optString("vcodec").startsWith("avc")) 1L shl 40 else 0L) + bytes(it) }.let { bytes(it).let { b -> if (b > 0 && !has(it, "acodec")) b + sound else b } } }
                .toSortedMap(compareByDescending { it })
            return sizes to sound
        }
    }
}
