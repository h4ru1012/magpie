package com.h4ru.magpie.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.decodeToImageBitmap
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Pictures of files. ffmpeg reads photos and videos alike. */
object Thumbs {
    private val few = Semaphore(4)

    /** A square of [size] dots, or the whole picture for 0. */
    suspend fun of(file: File, size: Int): ImageBitmap? = few.withPermit {
        withContext(Dispatchers.IO) {
            // One second in avoids black openings. Photos and very short videos have nothing there, and photos allow no -ss at all.
            frame(file, size, "-ss", "1") ?: frame(file, size)
        }
    }

    private fun frame(file: File, size: Int, vararg seek: String): ImageBitmap? = runCatching {
        val scale = if (size == 0) "scale='min(2560,iw)':'min(2560,ih)':force_original_aspect_ratio=decrease"
            else "scale=$size:$size:force_original_aspect_ratio=increase,crop=$size:$size"
        val p = ProcessBuilder(
            Ffmpeg.program, "-v", "error", "-nostdin", *seek, "-i", file.path, "-frames:v", "1",
            "-vf", scale, "-f", "image2pipe", "-c:v", "png", "-",
        ).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        val bytes = p.inputStream.readAllBytes()
        if (!p.waitFor(10, TimeUnit.SECONDS)) p.destroyForcibly()
        bytes.takeIf { it.isNotEmpty() }?.decodeToImageBitmap()
    }.getOrNull()
}
