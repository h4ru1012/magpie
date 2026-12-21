package com.h4ru.magpie

import android.content.Context
import android.util.Log
import android.webkit.CookieManager
import android.webkit.MimeTypeMap
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLException
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class LocalFile(val file: File, val mime: String)

/** Everything that is not X goes through yt-dlp, which runs inside the app. */
class SiteEngine(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("engine", Context.MODE_PRIVATE)
    private val setup = Mutex()
    private var ready = false

    interface Listener {
        fun state(text: String)
        fun title(text: String)
        fun progress(fraction: Float?)
    }

    /** Downloads into a private folder, hands the files to [store], then removes the folder. */
    suspend fun download(url: String, maxHeight: Int?, listener: Listener, store: suspend (List<LocalFile>) -> Unit) {
        prepare(listener)
        listener.state("영상 찾는 중")
        val id = UUID.randomUUID().toString()
        val work = File(app.cacheDir, "work/$id")
        work.mkdirs()
        val cookies = File(app.cacheDir, "work/$id.cookies")
        try {
            val request = YoutubeDLRequest(url)
            for ((option, argument) in Ytdlp.pairs(Ytdlp.options(maxHeight, "${work.absolutePath}/%(extractor_key)s_%(id).60s_%(autonumber)s.%(ext)s"))) {
                if (argument == null) request.addOption(option) else request.addOption(option, argument)
            }
            writeCookies(url, cookies)?.let { request.addOption("--cookies", it.absolutePath) }

            try {
                runInterruptible(Dispatchers.IO) {
                    YoutubeDL.getInstance().execute(request, id) { percent, _, line -> report(line, percent, listener) }
                }
            } catch (e: YoutubeDLException) {
                Log.w("Magpie", "yt-dlp ${version()}: ${e.message}")
                throw ExtractException(Ytdlp.explain(e.message.orEmpty(), url))
            } catch (e: YoutubeDL.CanceledException) {
                throw ExtractException("받기를 취소했습니다")
            }

            val files = work.listFiles().orEmpty().filter { it.isFile && it.length() > 0 }.sortedBy { it.name }
                .mapNotNull { f -> mime(f)?.let { LocalFile(f, it) } }
            if (files.isEmpty()) throw ExtractException("받을 영상이 없습니다 (생방송은 받을 수 없습니다)")
            listener.state("저장하는 중")
            listener.progress(null)
            store(files)
        } finally {
            YoutubeDL.getInstance().destroyProcessById(id)
            work.deleteRecursively()
            cookies.delete()
        }
    }

    private suspend fun prepare(listener: Listener) = setup.withLock {
        withContext(Dispatchers.IO) {
            if (!ready) {
                listener.state("받기 엔진 준비 중 (처음 한 번만 오래 걸립니다)")
                File(app.cacheDir, "work").deleteRecursively() // left over from a killed run
                try {
                    YoutubeDL.getInstance().init(app)
                    FFmpeg.getInstance().init(app)
                } catch (e: Exception) {
                    throw ExtractException("받기 엔진을 시작하지 못했습니다: ${e.message}")
                }
                ready = true
            }
            // Sites change weekly; yt-dlp's official releases follow them.
            val now = System.currentTimeMillis()
            if (now - prefs.getLong(CHECKED, 0) > DAY_MS) {
                listener.state("받기 엔진 업데이트 중")
                try {
                    YoutubeDL.getInstance().updateYoutubeDL(app, YoutubeDL.UpdateChannel._STABLE)
                    prefs.edit().putLong(CHECKED, now).apply()
                } catch (_: Exception) {
                    // Offline or rate limited: the version already here may still work.
                }
            }
        }
    }

    fun version(): String? = if (ready) YoutubeDL.getInstance().versionName(app) else null

    private fun report(line: String, percent: Float, listener: Listener) {
        when (val l = Ytdlp.read(line)) {
            is Ytdlp.Line.Title -> listener.title(l.text)
            Ytdlp.Line.Merging -> { listener.state("영상과 소리 합치는 중"); listener.progress(null) }
            is Ytdlp.Line.Progress -> { listener.state("받는 중"); listener.progress((percent / 100f).coerceIn(0f, 1f)) }
            null -> {}
        }
    }

    private fun writeCookies(url: String, file: File): File? {
        val site = Site.of(url) ?: return null
        val header = CookieManager.getInstance().getCookie("https://www.${site.domain}") ?: return null
        file.writeText(Links.cookieFile(site.domain, header, System.currentTimeMillis() / 1000 + 86_400))
        return file
    }

    private fun mime(f: File): String? = when (val ext = f.extension.lowercase()) {
        "mkv" -> "video/x-matroska"
        "opus" -> "audio/ogg"
        else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
    }?.takeIf { it.startsWith("video/") || it.startsWith("audio/") }

    companion object {
        private const val CHECKED = "checked"
        private const val DAY_MS = 86_400_000L
    }
}
