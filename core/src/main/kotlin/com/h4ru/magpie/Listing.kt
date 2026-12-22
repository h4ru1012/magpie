package com.h4ru.magpie

import org.json.JSONObject

/** What is behind a link, told before anything is downloaded. */
class Listing(val title: String, /** Empty for a single post. */ val entries: List<Entry>, /** Roughly how many bytes each height takes, tallest first. */ val sizes: Map<Int, Long>, val sound: Long, val seconds: Int) {
    class Entry(val url: String, val title: String, val seconds: Int)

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

        /** An account's page has its videos, shorts and streams as lists inside the list. */
        private fun collect(o: JSONObject, out: MutableList<Entry>) {
            val all = o.optJSONArray("entries") ?: return
            for (i in 0 until all.length()) {
                val e = all.optJSONObject(i) ?: continue
                if (e.has("entries")) { collect(e, out); continue }
                // Without a link of its own it is a part of one post.
                val url = e.optString("url").takeIf { Links.host(it) != null && e.optString("_type").startsWith("url") } ?: continue
                out += Entry(url, e.opt("title")?.takeIf { it != JSONObject.NULL }?.toString() ?: url, e.optDouble("duration", 0.0).let { if (it.isNaN()) 0 else it.toInt() })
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
