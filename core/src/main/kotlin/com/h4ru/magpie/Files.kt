package com.h4ru.magpie

import java.io.File

/** Left by a download that broke off: pieces, notes on them, and picture or sound that was not joined yet. */
private val UNFINISHED = Regex(""".*(\.part|\.ytdl|\.part-Frag.*|_\d{5}\.(f.+|temp)\.\w+)""")

/** The whole files in [dir]. After a failure yt-dlp leaves others there too. */
fun finished(dir: File): List<File> =
    dir.listFiles().orEmpty().filter { it.isFile && it.length() > 0 && !UNFINISHED.matches(it.name) }.sortedBy { it.name }

private val SOUND = setOf("m4a", "mp3", "opus", "ogg", "aac", "flac", "wav", "wma", "mka")

fun isSound(file: File) = file.extension.lowercase() in SOUND

/** [files] without those whose whole content is the same as an earlier one's. */
fun withoutCopies(files: List<File>): List<File> {
    val sizes = files.groupingBy { it.length() }.eachCount()
    val seen = HashSet<String>()
    // Only files of equal size can be copies, so the others need not be read.
    return files.filter { sizes.getValue(it.length()) == 1 || seen.add(Updates.sha256(it)) }
}
