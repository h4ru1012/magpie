package com.h4ru.magpie.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.h4ru.magpie.Want
import com.h4ru.magpie.ui.Icons
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine
import kotlin.concurrent.thread

/** The ffmpeg program that came with the app or, on Linux, may be the system's. */
object Ffmpeg {
    val program get() = Tools.ffmpeg?.let { File(it, "ffmpeg").path } ?: "ffmpeg"

    /** Exit code and last lines. */
    suspend fun run(args: List<String>, line: (String) -> Unit = {}): Pair<Int, String> = Engine.run(listOf(program, "-hide_banner", "-nostdin", "-y") + args) { line(it); true }

    class Facts(val seconds: Double, val width: Int, val height: Int, val fps: Double, val sound: Boolean)

    private val LENGTH = Regex("""Duration: (\d+):(\d\d):(\d\d\.?\d*)""")
    private val PICTURE = Regex("""Stream #.*Video: (?!.*attached pic).*?(\d{2,5})x(\d{2,5}).*""")
    private val FPS = Regex("""([\d.]+) fps""")
    private val TURNED = Regex("""rotation of -?(90|270)""")

    fun facts(file: File): Facts {
        val p = ProcessBuilder(program, "-hide_banner", "-nostdin", "-i", file.path).redirectErrorStream(true).start()
        val text = p.inputStream.bufferedReader().readText()
        p.waitFor(10, TimeUnit.SECONDS)
        val length = LENGTH.find(text)?.destructured?.let { (h, m, s) -> h.toInt() * 3600 + m.toInt() * 60 + s.toDouble() } ?: 0.0
        val video = PICTURE.find(text)
        val (w, h) = video?.destructured?.let { (w, h) -> w.toInt() to h.toInt() } ?: (0 to 0)
        val turned = TURNED.containsMatchIn(text)
        return Facts(length, if (turned) h else w, if (turned) w else h, video?.let { FPS.find(it.value) }?.groupValues?.get(1)?.toDoubleOrNull() ?: 30.0, "Audio:" in text)
    }
}

/** Plays with two ffmpeg programs, one for the pictures and one for the sound. The sound is the clock. */
private class Playing(val file: File, private val show: (ImageBitmap) -> Unit, private val at: (Double) -> Unit, private val ended: () -> Unit) {
    val facts = Ffmpeg.facts(file)
    @Volatile private var run: Run? = null

    private inner class Run(val from: Double) {
        @Volatile var over = false
        @Volatile private var line: SourceDataLine? = null
        private val programs = mutableListOf<Process>()

        @Synchronized private fun program(vararg args: String): Process? {
            if (over) return null
            return ProcessBuilder(Ffmpeg.program, "-v", "error", "-nostdin", "-ss", "$from", "-i", file.path, *args, "-").redirectError(ProcessBuilder.Redirect.DISCARD).start().also(programs::add)
        }

        @Synchronized fun stop() { over = true; programs.forEach { it.destroyForcibly() } }

        fun start() {
            val began = System.nanoTime()
            val sound = if (!facts.sound) null else thread(isDaemon = true, name = "sound") {
                try {
                    val l = AudioSystem.getSourceDataLine(FORMAT).apply { open(FORMAT, 44100 * 4 / 4) }
                    val input = program("-vn", "-f", "s16le", "-ar", "44100", "-ac", "2")?.inputStream ?: return@thread l.close()
                    val buffer = ByteArray(8192)
                    var first = true
                    while (!over) {
                        val n = input.readNBytes(buffer, 0, buffer.size) / 4 * 4
                        if (n <= 0) break
                        if (first) { l.start(); line = l; first = false }
                        l.write(buffer, 0, n)
                    }
                    if (over) l.flush() else l.drain()
                    l.close()
                } catch (_: Exception) { /* no sound card: the pictures go by the computer's clock */ }
            }
            fun now() = from + (line?.takeIf { it.isOpen }?.let { it.microsecondPosition / 1e6 } ?: ((System.nanoTime() - began) / 1e9))
            thread(isDaemon = true, name = "picture") {
                try {
                    if (facts.width > 0) pictures(::now) else while (!over && sound?.isAlive == true) { at(now()); Thread.sleep(100) }
                    if (!over) { sound?.join(); if (!over) { stop(); ended() } }
                } catch (_: IOException) { } catch (_: InterruptedException) { }
            }
        }

        private fun pictures(now: () -> Double) {
            val fps = facts.fps.coerceIn(1.0, 30.0)
            val scale = minOf(1.0, 1280.0 / maxOf(facts.width, facts.height))
            val w = (facts.width * scale).toInt() / 2 * 2
            val h = (facts.height * scale).toInt() / 2 * 2
            val input = DataInputStream((program("-an", "-vf", "fps=$fps,scale=$w:$h", "-pix_fmt", "bgra", "-f", "rawvideo") ?: return).inputStream.buffered(w * h * 4))
            val bytes = ByteArray(w * h * 4)
            var n = 0L
            while (!over) {
                try { input.readFully(bytes) } catch (_: java.io.EOFException) { break }
                val time = from + n++ / fps
                val wait = time - now()
                if (wait > 0) Thread.sleep((wait * 1000).toLong().coerceAtMost(1000)) else if (wait < -0.15) continue // late: skip it
                if (over) return
                val bitmap = org.jetbrains.skia.Bitmap().apply { allocN32Pixels(w, h, true); installPixels(bytes) }
                show(org.jetbrains.skia.Image.makeFromBitmap(bitmap).toComposeImageBitmap())
                bitmap.close()
                at(time)
            }
        }
    }

    fun play(from: Double) { stop(); run = Run(from).also { it.start() } }
    fun stop() { run?.stop(); run = null }

    private companion object { val FORMAT = AudioFormat(44100f, 16, 2, true, false) }
}

@Composable
fun VideoPlayer(file: File, modifier: Modifier) {
    var picture by remember { mutableStateOf<ImageBitmap?>(null) }
    var time by remember { mutableFloatStateOf(0f) }
    var on by remember { mutableStateOf(true) }
    var length by remember { mutableFloatStateOf(0f) }
    var moving by remember { mutableStateOf<Float?>(null) }
    var player by remember { mutableStateOf<Playing?>(null) }

    DisposableEffect(file) {
        var gone = false
        thread(isDaemon = true) {
            runCatching {
                val p = Playing(file, { picture = it }, { time = it.toFloat() }, { on = false; time = 0f })
                synchronized(file) { if (!gone) { player = p; length = p.facts.seconds.toFloat(); p.play(0.0) } }
            }
        }
        onDispose { synchronized(file) { gone = true; player?.stop() } }
    }
    fun toggle() { player?.let { if (on) it.stop() else it.play(time.toDouble()); on = !on } }

    Column(modifier) {
        Box(Modifier.weight(1f).fillMaxWidth().clickable(onClick = ::toggle), Alignment.Center) {
            picture?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(::toggle) { Icon(if (on) Icons.Pause else Icons.Play, if (on) "멈춤" else "재생", Modifier.size(20.dp), tint = Color.White) }
            Text(Want.clock((moving ?: time).toInt()), color = Color.White, fontSize = 12.sp)
            Slider(
                (moving ?: time).coerceIn(0f, length.coerceAtLeast(0.1f)), { moving = it }, Modifier.weight(1f).padding(horizontal = 10.dp),
                valueRange = 0f..length.coerceAtLeast(0.1f), colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White, inactiveTrackColor = Color.DarkGray),
                onValueChangeFinished = { moving?.let { time = it; player?.play(it.toDouble()); on = true }; moving = null },
            )
            Text(Want.clock(length.toInt()), color = Color.White, fontSize = 12.sp)
        }
    }
}
