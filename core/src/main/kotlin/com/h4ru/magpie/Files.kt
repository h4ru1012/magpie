package com.h4ru.magpie

import java.io.File

/** What a stopped recording left in [dir]. */
fun recordings(dir: File): List<File> = dir.listFiles().orEmpty().filter { it.name.endsWith(".part") && it.length() > 0 }.sortedBy { it.name }

/**
 * Makes whole files of what a recording left that was stopped or broke off. yt-dlp takes the sound
 * out only at the very end, so for [sound] that is done here too. [ffmpeg] gives its exit code.
 */
suspend fun mend(dir: File, sound: Boolean, ffmpeg: suspend (List<String>) -> Int) {
    if (finished(dir).any { !sound || isSound(it) }) return
    for (part in recordings(dir) + if (sound) finished(dir).filter { kindOf(it.name) == Kind.VIDEO } else emptyList()) {
        val name = part.name.removeSuffix(".part")
        val whole = File(dir, if (sound) name.substringBeforeLast('.') + ".m4a" else name)
        val copy = listOf("-c", "copy", "-bsf:a", "aac_adtstoasc")
        val aac = listOf("-c:a", "aac", "-b:a", "192k")
        // The filter is for AAC only and stops at any other sound. What the file cannot hold as it is gets converted.
        val made = (if (sound) listOf(listOf("-vn") + copy, listOf("-vn") + aac) else listOf(copy, listOf("-c", "copy"), listOf("-c:v", "copy") + aac)).any { how ->
            (ffmpeg(listOf("-i", part.path) + how + whole.path) == 0 && whole.length() > 0).also { if (!it) whole.delete() }
        }
        // It cannot be recorded again: rather as it came than not at all.
        if (!made && !sound) part.renameTo(whole)
    }
}

/** Left by a download that broke off: pieces, notes on them, and picture or sound that was not joined yet. */
private val UNFINISHED = Regex(""".*(\.part|\.ytdl|\.part-Frag.*|_\d{5}\.(f.+|temp)\.\w+)""")

/** The whole files in [dir]. After a failure yt-dlp leaves others there too. */
fun finished(dir: File): List<File> =
    dir.listFiles().orEmpty().filter { it.isFile && it.length() > 0 && !UNFINISHED.matches(it.name) && COVER !in it.name }.sortedBy { it.name }

private const val COVER = "_cover."
/** Put behind a file's number when it is a part of that file or its cover. */
private val EXTRA = Regex("""(.*)_(ch(\d+)|cover)""")

/**
 * What is to be saved from [dir]. A video that was split comes as its parts only, except when that may not have been done to the [end].
 * Covers alone are nothing.
 */
fun results(dir: File, sound: Boolean, end: Boolean): List<File> {
    val all = finished(dir).filter { !sound || isSound(it) }
    fun whole(f: File) = EXTRA.matchEntire(f.nameWithoutExtension)?.groupValues?.get(1)
    // One part alone is the video itself: where advertisements were cut out, yt-dlp takes what is left for a chapter.
    val parts = all.mapNotNull(::whole).groupingBy { it }.eachCount()
    val kept = withoutCopies(all.filter { f -> whole(f).let { w -> if (w == null) !end || (parts[f.nameWithoutExtension] ?: 0) < 2 else parts.getValue(w) > 1 } })
    return if (kept.isEmpty()) kept else kept + dir.listFiles().orEmpty().filter { COVER in it.name && it.length() > 0 && kindOf(it.name) == Kind.PHOTO && !it.name.contains(".part") }.sortedBy { it.name }
}

/** [said]: what the program that failed wrote, in English and for [Report] only. */
open class DownloadException(message: String, val said: String = "") : Exception(message)

/** The files came but could not be saved. Asking the site again does not help. */
class SaveException(message: String) : DownloadException(message)

enum class Kind(val label: String) { VIDEO("영상"), PHOTO("사진"), SOUND("소리"), TEXT("글") }

private val PHOTOS = setOf("jpg", "jpeg", "png", "webp", "gif", "avif", "heic", "bmp")

fun kindOf(name: String): Kind = name.substringAfterLast('.', "").lowercase().let { if (it in PHOTOS) Kind.PHOTO else if (it in SOUND) Kind.SOUND else if (it == "txt") Kind.TEXT else Kind.VIDEO }

/** A file to be saved as [name] in [folder], which is below the save folder and may be empty. */
class Ready(val file: File, val name: String, val folder: String)

private val NUMBER = Regex(""".*_(\d{5})(?:_ch\d+|_cover)?\.\w+""")

/**
 * Names and places for [files]. [infos] has what yt-dlp told by file number and gallery-dl by file name, [other] is for the rest.
 * The post's words are written next to the files in [work] when they are wanted.
 */
fun ready(files: List<File>, infos: Map<String, Info>, other: Info, want: Want, work: File): List<Ready> {
    fun info(f: File) = infos[f.name] ?: NUMBER.matchEntire(f.name)?.groupValues?.get(1)?.let(infos::get) ?: infos.values.firstOrNull() ?: other
    val used = HashMap<String, Int>()
    val numbers = HashMap<String, Int>()
    val out = files.map { f ->
        val info = info(f)
        val folder = info.folder(want.folders)
        val extra = EXTRA.matchEntire(f.nameWithoutExtension)
        // What belongs to one video is called as it is.
        val stem = extra?.groupValues?.get(1) ?: f.nameWithoutExtension
        val old = "$stem.${f.extension}"
        fun number() = used.merge("$folder/${info.fileName(old, want.naming).substringBeforeLast('.')}", 1, Int::plus)!!
        val n = if (extra == null) number().also { numbers[stem] = it } else numbers.getOrPut(stem, ::number)
        val name = info.fileName(old, want.naming, n)
        if (extra == null) return@map Ready(f, name, folder)
        val chapter = extra.groupValues[3].toIntOrNull()
        val end = if (chapter == null) "표지" else listOf("%02d".format(chapter), Info.safe(info.chapters.getOrNull(chapter - 1).orEmpty(), 50)).filter { it.isNotEmpty() }.joinToString(" ")
        // Linux and Android count bytes: 255 at most.
        var words = name.substringBeforeLast('.')
        while ("${words}_$end".toByteArray().size > 230) words = words.dropLast(if (words.last().isLowSurrogate()) 2 else 1)
        Ready(f, "${words.trimEnd()}_$end.${f.extension}", folder)
    }
    if (!want.text) return out
    // By what is written: the pictures of an album may each have a number of their own.
    return out + out.groupBy { info(it.file).asText() }.values.mapIndexedNotNull { i, own ->
        val info = info(own[0].file)
        if (info.title.isBlank() && info.text.isBlank()) return@mapIndexedNotNull null
        Ready(File(work, "about$i.txt").apply { writeText(info.asText()) }, own[0].name.substringBeforeLast('.') + ".txt", own[0].folder)
    }
}

private val FILMS = setOf("mp4", "mkv", "webm", "mov", "m4v", "avi", "flv", "ts", "3gp")

/** Whether [name] is that of a picture, film or sound: [kindOf] takes everything it does not know for a film. */
fun isMedia(name: String) = name.substringAfterLast('.', "").lowercase().let { it in PHOTOS || it in SOUND || it in FILMS }

private val POSTS = listOf<Pair<Regex, (MatchResult) -> String>>(
    Regex("""Youtube_([\w-]{11})_\d{5}\.\w+""") to { "https://www.youtube.com/watch?v=${it.groupValues[1]}" },
    Regex("""Youtube_(Ug[\w-]{20,})_(?:\d{5}|photo\d+)\.\w+""") to { "https://www.youtube.com/post/${it.groupValues[1]}" },
    Regex("""Twitter_(\d{15,20})_photo\d+\.\w+""") to { "https://x.com/i/status/${it.groupValues[1]}" },
    // Not a file of another site, called after the site, the account and the number.
    Regex("""(?!(?i:tiktok|facebook|instagram|reddit|threads|telegram|lemon8|weibo|bilibili)_\w+_\d{15})(\w{1,15})_(\d{15,20})_\d{1,3}\.\w+""") to { "https://x.com/${it.groupValues[1]}/status/${it.groupValues[2]}" },
    Regex("""Threads_([\w-]{11,})_(?:\d{5}|photo\d+)\.\w+""") to { "https://www.threads.com/t/${it.groupValues[1]}" },
    Regex("""Reddit_(\w{4,10})_photo\d+\.\w+""") to { "https://www.reddit.com/comments/${it.groupValues[1]}" },
)

/** Put before the ending when there was a file of that name already. */
private val COPY = Regex(""" \(\d+\)(?=\.\w+$)""")

/** The post a saved file came from, when its name tells. */
fun postOf(name: String): String? = name.replace(COPY, "").let { n -> POSTS.firstNotNullOfOrNull { (r, link) -> r.matchEntire(n)?.let(link) } }

/** The same for files that were saved together. */
fun together(name: String): String = (postOf(name) ?: name.replace(COPY, "").substringBeforeLast('.').replace(Regex("""_(\d{5}|photo\d+)$"""), "")) + COPY.find(name)?.value.orEmpty()

private val SOUND = setOf("m4a", "mp3", "opus", "ogg", "aac", "flac", "wav", "wma", "mka")

fun isSound(file: File) = file.extension.lowercase() in SOUND

/** [files] without those whose whole content is the same as an earlier one's. */
fun withoutCopies(files: List<File>): List<File> {
    val sizes = files.groupingBy { it.length() }.eachCount()
    val seen = HashSet<String>()
    // Only files of equal size can be copies, so the others need not be read.
    return files.filter { sizes.getValue(it.length()) == 1 || seen.add(Updates.sha256(it)) }
}
