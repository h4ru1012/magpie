package com.h4ru.magpie

/** What ffmpeg says about a file. */
class Facts(val seconds: Double, val width: Int, val height: Int, val fps: Double, val sound: Boolean) {
    companion object {
        private val LENGTH = Regex("""Duration: (\d+):(\d\d):(\d\d\.?\d*)""")
        private val PICTURE = Regex("""Stream #.*Video: (?!.*attached pic).*?\b(\d{2,5})x(\d{2,5})\b.*""")
        private val FPS = Regex("""([\d.]+) fps""")
        private val TURNED = Regex("""rotation of -?(90|270)""")

        /** From the output of `ffmpeg -i file`. */
        fun read(text: String): Facts {
            val length = LENGTH.find(text)?.destructured?.let { (h, m, s) -> h.toInt() * 3600 + m.toInt() * 60 + s.toDouble() } ?: 0.0
            val video = PICTURE.find(text)
            val (w, h) = video?.destructured?.let { (w, h) -> w.toInt() to h.toInt() } ?: (0 to 0)
            val turned = TURNED.containsMatchIn(text)
            return Facts(length, if (turned) h else w, if (turned) w else h, video?.let { FPS.find(it.value) }?.groupValues?.get(1)?.toDoubleOrNull() ?: 30.0, "Audio:" in text)
        }
    }
}

/** New files made from saved ones, by ffmpeg. */
object Convert {
    enum class To(val label: String, val end: String) { GIF("GIF 만들기", "gif"), SHRINK("용량 줄이기", "mp4"), TRIM("구간 자르기", "mp4"), FRAME("장면을 사진으로", "jpg") }

    /** Megabytes, and what they are for. */
    val TARGETS = listOf(10 to "10MB (디스코드 무료)", 25 to "25MB (이메일)", 50 to "50MB", 100 to "100MB", 300 to "300MB (카카오톡)")

    /** The encoder takes no odd width or height. */
    private const val EVEN = "scale=trunc(iw/2)*2:trunc(ih/2)*2"

    fun gif(input: String, output: String, from: Int, to: Int, width: Int): List<String> = listOf(
        "-ss", "$from", "-t", "${to - from}", "-i", input,
        "-vf", "fps=12,scale='min($width,iw)':-2:flags=lanczos,split[a][b];[a]palettegen=stats_mode=diff[p];[b][p]paletteuse=dither=bayer:bayer_scale=4", output,
    )

    fun trim(input: String, output: String, from: Int, to: Int?, video: Boolean): List<String> =
        listOf("-ss", "$from") + (to?.let { listOf("-t", "${it - from}") } ?: emptyList()) + listOf("-i", input) +
            // Sound can be cut anywhere, pictures only where a whole one stands: those are made anew.
            (if (video) listOf("-map", "0:v:0", "-map", "0:a?", "-vf", EVEN, "-c:v", "libx264", "-crf", "18", "-preset", "veryfast", "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "192k", "-movflags", "+faststart") else listOf("-map", "0:a:0", "-c", "copy")) + output

    /** On white: what was transparent would be black. */
    fun jpeg(input: String, output: String): List<String> = listOf("-i", input, "-filter_complex", "[0:v]format=rgba,split[a][b];[a]drawbox=c=white:t=fill:replace=1[w];[w][b]overlay=format=auto,format=yuvj444p", "-frames:v", "1", "-q:v", "2", output)

    fun frame(input: String, output: String, at: Double): List<String> = listOf("-ss", "$at", "-i", input, "-frames:v", "1", "-q:v", "2", output)

    /** Null when so little room is left for [facts]' length that nobody would want to look at it. [part] of the target is aimed at. */
    fun shrink(input: String, output: String, facts: Facts, megabytes: Int, part: Double = 0.93): List<String>? {
        if (facts.seconds <= 0) return null
        val all = megabytes * 1_000_000L * 8 * part / facts.seconds / 1000 // kbit a second
        val sound = if (!facts.sound) 0 else if (all < 400) 48 else if (all < 1500) 96 else 128
        val video = (all - sound).toInt()
        if (video < 60) return null
        val lines = if (video < 250) 240 else if (video < 500) 360 else if (video < 1000) 480 else if (video < 2500) 720 else 1080
        val side = minOf(facts.width, facts.height)
        val scale = if (side <= lines) EVEN else if (facts.width >= facts.height) "scale=-2:$lines" else "scale=$lines:-2"
        return listOf("-i", input, "-map", "0:v:0", "-map", "0:a?", "-vf", "$scale,fps='min(30,source_fps)'", "-c:v", "libx264", "-preset", "veryfast", "-pix_fmt", "yuv420p",
            "-b:v", "${video}k", "-maxrate", "${video * 5 / 4}k", "-bufsize", "${video * 2}k") +
            (if (facts.sound) listOf("-c:a", "aac", "-b:a", "${sound}k", "-ac", "2") else emptyList()) + listOf("-movflags", "+faststart", output)
    }

    private val TIME = Regex("""time=(\d+):(\d\d):(\d\d\.?\d*)""")

    /** How many seconds are done, from ffmpeg's progress line. */
    fun done(line: String): Double? = TIME.find(line)?.destructured?.let { (h, m, s) -> h.toInt() * 3600 + m.toInt() * 60 + s.toDouble() }
}
