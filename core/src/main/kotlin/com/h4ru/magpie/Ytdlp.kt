package com.h4ru.magpie

/**
 * What Android and the desktop app both tell yt-dlp, and how its output is read.
 * Android runs yt-dlp inside the app, the desktop app runs the yt-dlp program.
 */
object Ytdlp {
    const val MARK = "MAGPIE|"

    /** So many of a list that was not known to be one. */
    const val MOST = 20

    /** Starts the line with everything about one file: its number, then JSON. */
    const val INFO = "MAGPIEINFO|"

    /** The same for the names of its chapters, as they are after advertisements were cut out. */
    const val CHAPTERS = "MAGPIECHAPTERS|"

    /**
     * Options before the link. [output] is yt-dlp's -o template; the file's number has to be the last thing in the name.
     * [live]: the link is known to be on air now, see [onAir].
     */
    fun options(want: Want, output: String, live: Boolean = false): List<String> = listOf(
        "--no-playlist",
        "--playlist-end", "$MOST",
        "--no-mtime",
        "--restrict-filenames",
        // By default missing pieces are skipped and a video with holes counts as a success.
        "--abort-on-unavailable-fragments",
    ) + listOf("--match-filters", if (live) "is_live" else "!is_live") +
        (if (want.rate > 0) listOf("--limit-rate", "${want.rate}K") else emptyList()) +
        // Cut where asked and not at the nearest whole picture, which can be seconds away.
        (if (want.cut && !live) listOf("--download-sections", "*${want.from ?: 0}-${want.to ?: "inf"}", "--force-keyframes-at-cuts") else emptyList()) +
        (if (want.sound) listOf(
        "-f", "ba/b",
        "-S", "acodec:aac", // what m4a holds, so that nothing is converted
        "-x", "--audio-format", "mp3>mp3/m4a",
        "--embed-metadata", "--embed-thumbnail", "--convert-thumbnails", "jpg",
    ) else listOf(
        // A broadcast that is stopped in the middle must not be two files that were to be joined.
        "-f", if (live) "b/bv*+ba" else "bv*+ba/b",
        // At the chosen resolution prefer what every phone and PC player can play.
        "-S", (want.height?.let { "res:$it" } ?: "res") + ",fps,vcodec:h264,acodec:aac",
        "--merge-output-format", "mp4",
    ) + (if (want.subs && !live) listOf("--embed-subs", "--sub-langs", "ko,en,ko-.*,en-.*") else emptyList())) +
        // The marks are for the whole video, and so are its chapters.
        (if (want.skip && !want.cut && !live) listOf("--sponsorblock-remove", "sponsor,selfpromo,intro") else emptyList()) +
        (if (want.chapters && !want.cut && !live) listOf("--split-chapters", "-o", "chapter:" + output.replace(".%(ext)s", "_ch%(section_number)03d.%(ext)s"), "--print", "after_move:$CHAPTERS%(autonumber)s|%(chapters)j") else emptyList()) +
        (if (want.cover) listOf("--write-thumbnail", "--convert-thumbnails", "jpg", "-o", "thumbnail:" + output.replace(".%(ext)s", "_cover.%(ext)s")) else emptyList()) + listOf(
        "--print", "before_dl:$MARK%(uploader,channel,extractor_key)s  %(title)s",
        "--print", "before_dl:$INFO%(autonumber)s|%(.{extractor_key,id,title,uploader,uploader_id,channel,upload_date,description,webpage_url})j",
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
        data object Cutting : Line
        data object Splitting : Line
        data class About(val number: String, val info: Info) : Line
        data class Chapters(val number: String, val names: List<String>) : Line
        /** [total] bytes, 0 when unknown. */
        data class Progress(val fraction: Float, val total: Long = 0) : Line {
            /** Bytes still to come. What is here already has taken its room. */
            val left get() = (total * (1.0 - fraction)).toLong()
        }
    }

    private val PERCENT = Regex("""\[download]\s+([\d.]+)%(?:\s+of\s+~?\s*([\d.]+)([KMGT]?i?B))?""")

    private fun bytes(number: String, unit: String): Long = ((number.toDoubleOrNull() ?: 0.0) * (1L shl (10 * ("BKMGT".indexOf(unit.firstOrNull() ?: 'B').coerceAtLeast(0))))).toLong()

    fun read(line: String): Line? = when {
        line.startsWith(MARK) -> Line.Title(line.removePrefix(MARK).trim())
        line.startsWith(INFO) -> line.removePrefix(INFO).let { l -> Info.read(l.substringAfter('|'))?.let { Line.About(l.substringBefore('|'), it) } }
        line.startsWith(CHAPTERS) -> line.removePrefix(CHAPTERS).let { l -> Line.Chapters(l.substringBefore('|'), runCatching { org.json.JSONArray(l.substringAfter('|')) }.getOrNull()?.let { a -> (0 until a.length()).map { a.optJSONObject(it)?.optString("title").orEmpty() } }.orEmpty()) }
        line.startsWith("[Merger]") -> Line.Merging
        line.startsWith("[ModifyChapters]") -> Line.Cutting
        line.startsWith("[SplitChapters]") -> Line.Splitting
        line.startsWith("[ExtractAudio]") -> Line.Extracting
        else -> PERCENT.find(line)?.groupValues?.let { (_, done, size, unit) -> done.toFloatOrNull()?.let { Line.Progress((it / 100f).coerceIn(0f, 1f), bytes(size, unit)) } }
    }

    private val ITEMS = Regex("""] Playlist .*: Downloading (\d+) items(?: of (\d+))?""")

    /** Whether [line] says that a list goes on, or may go on, after the first [MOST]. */
    fun more(line: String): Boolean = ITEMS.find(line)?.destructured?.let { (n, all) -> n.toInt() >= MOST && (all.toIntOrNull() ?: Int.MAX_VALUE) > n.toInt() } ?: false

    /** The video itself came or would have: only its extras failed. Returns [want] without those for another try, null when it was something else. */
    fun less(output: String, want: Want): Want? {
        val errors = output.lines().filter { it.startsWith("ERROR:") }
        fun has(vararg words: String) = errors.any { e -> words.any { e.contains(it, true) } }
        return want.copy(
            subs = want.subs && !has("subtitle"),
            cover = want.cover && !has("thumbnail"),
            skip = want.skip && !has("SponsorBlock", "Cannot cut video"),
            chapters = want.chapters && !has("SplitChapters", "split chapter"),
        ).takeIf { it != want }
    }

    /** What went wrong in the program's own words, for [Report]. */
    fun errors(output: String): String = output.lines().filter { it.startsWith("ERROR") || it.startsWith("WARNING") || "][error]" in it }.takeLast(6).joinToString("\n")

    /** The post was read but has nothing for yt-dlp, which only knows video. */
    fun noVideo(output: String) = listOf("No video", "no media", "No media").any { output.contains(it) }

    /** Nothing came because it is on air now. */
    fun onAir(output: String) = "does not pass filter (!is_live)" in output

    const val ON_AIR = "지금 방송 중입니다. 설정에서 '생방송 녹화'를 켜면 받을 수 있습니다"
    private const val NOT_YET = "아직 시작하지 않은 방송입니다"

    /** Whether what failed with [message] can be downloaded once the broadcast is over. */
    fun waiting(message: String) = message == ON_AIR || upcoming(message)

    /** Whether the broadcast that failed with [message] has not begun. */
    fun upcoming(message: String) = message.startsWith(NOT_YET)

    private val BEGINS = Regex("""(?:will begin in|Premieres in) (\d+) (second|minute|hour|day|month)""", RegexOption.IGNORE_CASE)
    private val TOLD = Regex("""약 (\d+)(분|시간|일) 뒤""")

    private fun notYet(error: String): String {
        val (n, unit) = BEGINS.find(error)?.destructured ?: return NOT_YET
        return NOT_YET + ". 약 " + when (unit.lowercase()) { "minute" -> "${n}분"; "hour" -> "${n}시간"; "day" -> "${n}일"; "month" -> "${n.toInt() * 30}일"; else -> "1분" } + " 뒤 시작합니다"
    }

    /** In how many minutes to ask again about a broadcast that failed with [message]: often only when it is near. */
    fun again(message: String): Int {
        val left = TOLD.find(message)?.destructured?.let { (n, unit) -> n.toInt() * (when (unit) { "분" -> 1; "시간" -> 60; else -> 1440 }) } ?: 2
        // "In 2 hours" is said until it is one hour and 59 minutes.
        return (left / 2).coerceIn(1, 30)
    }

    private val RECORDED = Regex("""time=(\d+:\d\d:\d\d)""")

    /** How long a recording is by now, from ffmpeg's own progress line. */
    fun recorded(line: String): String? = RECORDED.find(line)?.groupValues?.get(1)

    private val PASSING = listOf(OFFLINE, "네트워크가 끊", "너무 많다고", "시간이 초과", "멈췄습니다. 잠시 뒤")

    /** Whether a failure told with [message] may be gone in a few minutes. */
    fun passing(message: String) = PASSING.any { it in message }

    /** Whether it failed for want of room where downloads are made: what is there has to go. */
    fun full(message: String) = message.startsWith("남은 공간이 부족")

    private const val GONE = "삭제됐거나 볼 수 없는 영상입니다"
    const val OFFLINE = "사이트에 연결하지 못했습니다. 잠시 뒤 다시 시도해 주세요"

    /** yt-dlp's English error, said plainly in Korean. */
    fun explain(output: String, url: String, site: String? = Site.of(url)?.label): String {
        val lines = output.lines()
        val at = lines.indexOfLast { it.startsWith("ERROR:") }
        // During a download the reason comes on the line after "ERROR:", because yt-dlp goes back over its progress line.
        val error = if (at < 0) "" else lines[at].removePrefix("ERROR:").trim()
            .ifEmpty { lines.drop(at + 1).firstOrNull(String::isNotBlank)?.removePrefix("[download]")?.trim().orEmpty() }
        fun has(vararg words: String) = words.any { error.contains(it, true) }
        return when {
            // "unable to download video data: [Errno 28] …" is not about the connection, and trying again does not help.
            has("No space left on device", "Errno 28]") -> "남은 공간이 부족합니다"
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
            has("will begin", "Premieres in") -> notYet(error)
            has("DRM") -> "복사 방지(DRM)가 걸린 영상이라 받을 수 없습니다"
            noVideo(error) -> "이 링크에는 받을 사진이나 영상이 없습니다"
            has("fragment") -> "영상의 일부를 받을 수 없어 멈췄습니다. 잠시 뒤 다시 시도해 주세요"
            has("Giving up after") -> OFFLINE // before "unavailable": the server may say "Service Unavailable"
            has("private") -> "비공개입니다"
            has("unavailable", "removed", "deleted") -> GONE
            // Cut off in the middle of connecting: how blocked sites look, and waiting does not help.
            has("reset by peer", "ConnectionReset", "10054", "Connection was reset", "UNEXPECTED_EOF") ->
                "연결이 중간에 끊겼습니다. 이 인터넷 회선에서 접속이 차단된 사이트일 수 있습니다"
            // The page itself. For the video's data a new try gets a new address, which often works.
            !has("video data") && has("HTTP Error 404", "HTTP Error 410") -> GONE
            !has("video data") && has("HTTP Error 403") -> "사이트가 거절했습니다. 로그인해야 볼 수 있는 글이거나 접속을 막은 것일 수 있습니다"
            has("Unable to download", "timed out", "resolve", "Connection") -> OFFLINE
            error.isNotEmpty() -> "받지 못했습니다: ${error.take(160)}"
            else -> "받지 못했습니다"
        }
    }
}
