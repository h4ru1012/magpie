package com.h4ru.magpie

/**
 * What Android and the desktop app both tell yt-dlp, and how its output is read.
 * Android runs yt-dlp inside the app, the desktop app runs the yt-dlp program.
 */
object Ytdlp {
    const val MARK = "MAGPIE|"

    /** Options before the link. [output] is yt-dlp's -o template. With [sound] only the sound is kept. */
    fun options(maxHeight: Int?, output: String, sound: Boolean = false): List<String> = listOf(
        "--no-playlist",
        "--playlist-end", "20",
        "--no-mtime",
        "--restrict-filenames",
        "--match-filters", "!is_live",
        // By default missing pieces are skipped and a video with holes counts as a success.
        "--abort-on-unavailable-fragments",
    ) + (if (sound) listOf(
        "-f", "ba/b",
        "-S", "acodec:aac", // what m4a holds, so that nothing is converted
        "-x", "--audio-format", "mp3>mp3/m4a",
    ) else listOf(
        "-f", "bv*+ba/b",
        // At the chosen resolution prefer what every phone and PC player can play.
        "-S", (maxHeight?.let { "res:$it" } ?: "res") + ",fps,vcodec:h264,acodec:aac",
        "--merge-output-format", "mp4",
    )) + listOf(
        "--print", "before_dl:$MARK%(uploader,channel,extractor_key)s  %(title)s",
        "--no-simulate",
        "--no-quiet",
        "--progress",
        "--newline",
        "-o", output,
    )

    /** Same list as option/argument pairs, for APIs that take them that way. */
    fun pairs(list: List<String>): List<Pair<String, String?>> {
        val out = mutableListOf<Pair<String, String?>>()
        var i = 0
        while (i < list.size) {
            val next = list.getOrNull(i + 1)
            if (next != null && !next.startsWith("-")) { out += list[i] to next; i += 2 } else { out += list[i] to null; i++ }
        }
        return out
    }

    sealed interface Line {
        data class Title(val text: String) : Line
        data object Merging : Line
        data object Extracting : Line
        data class Progress(val fraction: Float) : Line
    }

    private val PERCENT = Regex("""\[download]\s+([\d.]+)%""")

    fun read(line: String): Line? = when {
        line.startsWith(MARK) -> Line.Title(line.removePrefix(MARK).trim())
        line.startsWith("[Merger]") -> Line.Merging
        line.startsWith("[ExtractAudio]") -> Line.Extracting
        else -> PERCENT.find(line)?.groupValues?.get(1)?.toFloatOrNull()?.let { Line.Progress((it / 100f).coerceIn(0f, 1f)) }
    }

    /** The post was read but has nothing for yt-dlp, which only knows video. */
    fun noVideo(output: String) = listOf("No video", "no media", "No media").any { output.contains(it) }

    private const val GONE = "삭제됐거나 볼 수 없는 영상입니다"
    private const val OFFLINE = "사이트에 연결하지 못했습니다. 잠시 뒤 다시 시도해 주세요"

    /** yt-dlp's English error, said plainly in Korean. */
    fun explain(output: String, url: String, site: String? = Site.of(url)?.label): String {
        val lines = output.lines()
        val at = lines.indexOfLast { it.startsWith("ERROR:") }
        // During a download the reason comes on the line after "ERROR:", because yt-dlp goes back over its progress line.
        val error = if (at < 0) "" else lines[at].removePrefix("ERROR:").trim()
            .ifEmpty { lines.drop(at + 1).firstOrNull(String::isNotBlank)?.removePrefix("[download]")?.trim().orEmpty() }
        fun has(vararg words: String) = words.any { error.contains(it, true) }
        return when {
            has("HTTP Error 451") -> "이 나라에서는 제공하지 않는다고 사이트가 거절했습니다"
            has("Unsupported URL") -> "지원하지 않는 링크입니다"
            // Before the login case: logging in again here does not help.
            has("temporarily locked", "unlock your account") ->
                "${site ?: "사이트"}에서 계정을 잠시 잠갔습니다. 평소 쓰는 브라우저로 로그인해 잠금을 푼 뒤 다시 시도해 주세요"
            has("Could not authenticate you") -> "${site ?: "사이트"} 로그인이 만료됐습니다. 로그아웃한 뒤 다시 로그인해 주세요"
            // The uploader's account, not the user's.
            has("account") && has("terminated", "suspended") -> GONE
            has("NSFW", "authentication is required", "log in", "login", "sign in", "cookies", "account") ->
                if (site != null) "$site 로그인이 필요합니다. 로그인한 뒤 다시 시도해 주세요" else "로그인이 필요한 영상이라 받을 수 없습니다"
            has("DRM") -> "복사 방지(DRM)가 걸린 영상이라 받을 수 없습니다"
            noVideo(error) -> "이 링크에는 받을 사진이나 영상이 없습니다"
            has("fragment") -> "영상의 일부를 받을 수 없어 멈췄습니다. 잠시 뒤 다시 시도해 주세요"
            has("Giving up after") -> OFFLINE // before "unavailable": the server may say "Service Unavailable"
            has("private") -> "비공개입니다"
            has("unavailable", "removed", "deleted") -> GONE
            // Cut off in the middle of connecting: how blocked sites look, and waiting does not help.
            has("reset by peer", "ConnectionReset", "10054", "Connection was reset", "UNEXPECTED_EOF") ->
                "연결이 중간에 끊겼습니다. 이 인터넷 회선에서 접속이 차단된 사이트일 수 있습니다"
            has("Unable to download", "timed out", "resolve", "Connection") -> OFFLINE
            error.isNotEmpty() -> "받지 못했습니다: ${error.take(160)}"
            else -> "받지 못했습니다"
        }
    }
}
