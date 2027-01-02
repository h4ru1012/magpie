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
import androidx.compose.runtime.LaunchedEffect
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
import com.h4ru.magpie.Facts
import com.h4ru.magpie.Want
import com.h4ru.magpie.ui.Icons
import com.h4ru.magpie.ui.Playback
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine
import kotlin.concurrent.thread

/** The ffmpeg program that came with the app or, on Linux, may be the system's. */
object Ffmpeg {
    val program get() = Tools.ffmpeg?.let { File(it, "ffmpeg").path } ?: "ffmpeg"

    /** Exit code and last lines. */
    suspend fun run(args: List<String>, line: (String) -> Unit = {}): Pair<Int, String> = Engine.run(listOf(program, "-hide_banner", "-nostdin", "-y") + args) { line(it); true }

    fun facts(file: File): Facts {
        val p = ProcessBuilder(program, "-hide_banner", "-nostdin", "-i", file.path).redirectErrorStream(true).start()
        return Facts.read(String(output(p) ?: throw IOException("${file.name} does not answer")))
    }

    /**
     * All that [p] writes, null when that takes longer than [seconds]. It is read on a thread of its own:
     * a program that waits for a drive that is gone may not even end when it is killed.
     */
    fun output(p: Process, seconds: Long = 10): ByteArray? {
        val all = CompletableFuture<ByteArray>()
        thread(isDaemon = true, name = "output") { all.complete(runCatching { p.inputStream.readAllBytes() }.getOrDefault(ByteArray(0))) }
        return try { all.get(seconds, TimeUnit.SECONDS) } catch (_: TimeoutException) { null } finally { p.destroyForcibly() }
    }
}

/** Plays with two ffmpeg programs, one for the pictures and one for the sound. The sound is the clock. */
private class Playing(val file: File, private val show: (ImageBitmap) -> Unit, private val at: (Double) -> Unit, private val ended: () -> Unit) {
    val facts = Ffmpeg.facts(file)
    @Volatile private var run: Run? = null

    private inner class Run(val from: Double, val speed: Float) {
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
                    val input = program("-vn", "-af", "atempo=$speed", "-f", "s16le", "-ar", "44100", "-ac", "2")?.inputStream ?: return@thread l.close()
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
            fun now() = from + speed * (line?.takeIf { it.isOpen }?.let { it.microsecondPosition / 1e6 } ?: ((System.nanoTime() - began) / 1e9))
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
            val input = DataInputStream((program("-an", "-vf", "setpts=PTS/$speed,fps=$fps,scale=$w:$h", "-pix_fmt", "bgra", "-f", "rawvideo") ?: return).inputStream.buffered(w * h * 4))
            val bytes = ByteArray(w * h * 4)
            var n = 0L
            while (!over) {
                try { input.readFully(bytes) } catch (_: java.io.EOFException) { break }
                val time = from + n++ / fps * speed
                val wait = (time - now()) / speed
                if (wait > 0) Thread.sleep((wait * 1000).toLong().coerceAtMost(1000)) else if (wait < -0.15) continue // late: skip it
                if (over) return
                val bitmap = org.jetbrains.skia.Bitmap().apply { allocN32Pixels(w, h, true); installPixels(bytes) }
                show(org.jetbrains.skia.Image.makeFromBitmap(bitmap).toComposeImageBitmap())
                bitmap.close()
                at(time)
            }
        }
    }

    fun play(from: Double, speed: Float) { stop(); run = Run(from, speed).also { it.start() } }
    fun stop() { run?.stop(); run = null }

    private companion object { val FORMAT = AudioFormat(44100f, 16, 2, true, false) }
}

@Composable
fun VideoPlayer(file: File, modifier: Modifier, play: Playback) {
    var picture by remember { mutableStateOf<ImageBitmap?>(null) }
    var time by remember { mutableFloatStateOf(play.from.toFloat()) }
    var on by remember { mutableStateOf(true) }
    var length by remember { mutableFloatStateOf(0f) }
    var moving by remember { mutableStateOf<Float?>(null) }
    var player by remember { mutableStateOf<Playing?>(null) }

    DisposableEffect(file) {
        var gone = false
        thread(isDaemon = true) {
            runCatching {
                lateinit var p: Playing
                var jumping = false // until then pictures from before may still come
                fun go(to: Double) { time = to.toFloat(); p.play(to, play.speed); jumping = false }
                p = Playing(file, { picture = it }, { t ->
                    if (!jumping) { time = t.toFloat(); play.at = t; play.jump()?.let { to -> jumping = true; thread(isDaemon = true) { synchronized(file) { if (!gone && on) go(to) else jumping = false } } } }
                }) {
                    play.whole?.let { to -> synchronized(file) { if (!gone && on) go(to) } } ?: run { on = false; time = 0f; play.at = 0.0; play.ended() }
                }
                synchronized(file) { if (!gone) { player = p; length = p.facts.seconds.toFloat(); play.length = p.facts.seconds; if (on) p.play(play.from, play.speed) } }
            }
        }
        // A window that goes to the tray keeps all that is in it.
        val quiet = { synchronized(file) { on = false; player?.stop(); Unit } }
        Desk.quiet = quiet
        onDispose { synchronized(file) { gone = true; player?.stop() }; if (Desk.quiet === quiet) Desk.quiet = null }
    }
    fun toggle() { player?.let { if (on) it.stop() else it.play(time.toDouble(), play.speed); on = !on } }
    var speed by remember { mutableFloatStateOf(play.speed) }
    LaunchedEffect(play.speed) { if (speed != play.speed) { speed = play.speed; if (on) player?.play(time.toDouble(), speed) } }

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
                onValueChangeFinished = { moving?.let { time = it; play.at = it.toDouble(); player?.play(it.toDouble(), play.speed); on = true }; moving = null },
            )
            Text(Want.clock(length.toInt()), color = Color.White, fontSize = 12.sp)
        }
    }
}
