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
                .addOption("--no-playlist")
                .addOption("--playlist-end", 20)
                .addOption("--no-mtime")
                .addOption("--restrict-filenames")
                .addOption("--match-filters", "!is_live")
                .addOption("-f", "bv*+ba/b")
                // At the chosen resolution prefer what every phone app can play.
                .addOption("-S", (maxHeight?.let { "res:$it" } ?: "res") + ",fps,vcodec:h264,acodec:aac")
                .addOption("--merge-output-format", "mp4")
                .addOption("--print", "before_dl:$MARK%(uploader,channel,extractor_key)s  %(title)s")
                .addOption("--no-simulate")
                .addOption("--no-quiet")
                .addOption("--progress")
                .addOption("--newline")
                .addOption("-o", "${work.absolutePath}/%(extractor_key)s_%(id).60s_%(autonumber)s.%(ext)s")
            writeCookies(url, cookies)?.let { request.addOption("--cookies", it.absolutePath) }

            try {
                runInterruptible(Dispatchers.IO) {
                    YoutubeDL.getInstance().execute(request, id) { percent, _, line -> report(line, percent, listener) }
                }
            } catch (e: YoutubeDLException) {
                Log.w("Magpie", "yt-dlp ${version()}: ${e.message}")
                throw ExtractException(explain(e.message.orEmpty(), url))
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
        when {
            line.startsWith(MARK) -> listener.title(line.removePrefix(MARK).trim())
            line.startsWith("[Merger]") -> { listener.state("영상과 소리 합치는 중"); listener.progress(null) }
            line.startsWith("[download]") && '%' in line -> { listener.state("받는 중"); listener.progress((percent / 100f).coerceIn(0f, 1f)) }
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
        private const val MARK = "MAGPIE|"
        private const val CHECKED = "checked"
        private const val DAY_MS = 86_400_000L

        internal fun explain(output: String, url: String): String {
            val error = output.lineSequence().lastOrNull { it.startsWith("ERROR:") }?.removePrefix("ERROR:")?.trim().orEmpty()
            val site = Site.of(url)?.label
            fun has(vararg words: String) = words.any { error.contains(it, true) }
            return when {
                has("Unsupported URL") -> "지원하지 않는 링크입니다"
                has("authentication is required", "log in", "login", "sign in", "cookies", "account") ->
                    if (site != null) "$site 로그인이 필요합니다. 아래에서 로그인한 뒤 다시 시도해 주세요" else "로그인이 필요한 영상이라 받을 수 없습니다"
                has("DRM") -> "복사 방지(DRM)가 걸린 영상이라 받을 수 없습니다"
                has("No video", "no media") -> "이 링크에는 영상이 없습니다"
                has("private") -> "비공개 영상입니다"
                has("unavailable", "removed", "deleted") -> "삭제됐거나 볼 수 없는 영상입니다"
                has("Unable to download", "timed out", "resolve", "Connection") -> "사이트에 연결하지 못했습니다. 잠시 뒤 다시 시도해 주세요"
                error.isNotEmpty() -> "받지 못했습니다: ${error.take(160)}"
                else -> "받지 못했습니다"
            }
        }
    }
}
