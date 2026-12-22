package com.h4ru.magpie.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.decodeToImageBitmap
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Small pictures for the list. ffmpeg reads photos and videos alike. */
object Thumbs {
    suspend fun of(file: File): ImageBitmap? = withContext(Dispatchers.IO) {
        // One second in avoids black openings. Photos and very short videos have nothing there, and photos allow no -ss at all.
        frame(file, "-ss", "1") ?: frame(file)
    }

    private fun frame(file: File, vararg seek: String): ImageBitmap? = runCatching {
        val ffmpeg = Tools.ffmpeg?.let { File(it, "ffmpeg").path } ?: "ffmpeg"
        val p = ProcessBuilder(
            ffmpeg, "-v", "error", "-nostdin", *seek, "-i", file.path, "-frames:v", "1",
            "-vf", "scale=132:132:force_original_aspect_ratio=increase,crop=132:132", "-f", "image2pipe", "-c:v", "png", "-",
        ).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        val bytes = p.inputStream.readAllBytes()
        if (!p.waitFor(10, TimeUnit.SECONDS)) p.destroyForcibly()
        bytes.takeIf { it.isNotEmpty() }?.decodeToImageBitmap()
    }.getOrNull()
}
