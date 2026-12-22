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
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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
    private val gallery = GalleryRunner(app)
    private val setup = Mutex()
    private var ready = false

    interface Listener {
        fun state(text: String)
        fun title(text: String)
        fun progress(fraction: Float?)
    }

    /** Downloads into a private folder, hands the files to [store], then removes the folder. True when something of the post did not come. */
    suspend fun download(url: String, maxHeight: Int?, sound: Boolean, listener: Listener, store: suspend (List<LocalFile>) -> Unit): Boolean {
        prepare(listener)
        // X locks accounts it finds suspicious, so the account is used only for what needs it.
        if (TweetParser.tweetId(url) != null && Session.loggedIn()) {
            try { return attempt(url, maxHeight, sound, false, listener, store) } catch (_: ExtractException) { currentCoroutineContext().ensureActive() }
        }
        return attempt(url, maxHeight, sound, true, listener, store)
    }

    private suspend fun attempt(url: String, maxHeight: Int?, sound: Boolean, useLogin: Boolean, listener: Listener, store: suspend (List<LocalFile>) -> Unit): Boolean {
        listener.state(if (sound) "소리 찾는 중" else "사진·영상 찾는 중")
        val id = UUID.randomUUID().toString()
        val work = File(app.cacheDir, "work/$id")
        work.mkdirs()
        val cookies = File(app.cacheDir, "work/$id.cookies")
        try {
            val request = YoutubeDLRequest(url)
            for ((option, argument) in Ytdlp.pairs(Ytdlp.options(maxHeight, "${work.absolutePath}/%(extractor_key)s_%(id).60s_%(autonumber)s.%(ext)s", sound))) {
                if (argument == null) request.addOption(option) else request.addOption(option, argument)
            }
            if (useLogin) writeCookies(url, cookies)?.let { request.addOption("--cookies", it.absolutePath) }

            if (!sound && Photos.inPages(url)) request.addOption("--dump-pages")

            val pages = Pages()
            var error: String? = null
            try {
                runInterruptible(Dispatchers.IO) {
                    YoutubeDL.getInstance().execute(request, id) { percent, _, line -> if (!pages.take(line)) report(line, percent, listener) }
                }
            } catch (e: YoutubeDLException) {
                Log.w("Magpie", "yt-dlp ${version()}: ${e.message}")
                error = e.message.orEmpty()
            } catch (e: YoutubeDL.CanceledException) {
                throw ExtractException("받기를 취소했습니다")
            }
            listener.progress(null)

            val photos = Photos.find(pages.all, url)
            val ok = error == null || photos.isNotEmpty() && Ytdlp.noVideo(error)
            var partial = !ok
            if (photos.isNotEmpty()) {
                val name = "Reddit_" + (Regex("comments/(\\w+)").find(url)?.groupValues?.get(1) ?: id.take(8))
                val job = currentCoroutineContext()[Job]
                try {
                    val got = runInterruptible(Dispatchers.IO) {
                        Photos.fetch(photos, work, name, { job?.ensureActive() }) {
                            listener.state(if (photos.size == 1) "사진 받는 중" else "사진 받는 중 $it/${photos.size}")
                        }
                    }
                    if (got.size < photos.size) partial = true
                } catch (e: IOException) {
                    if (ok && finished(work).isEmpty()) throw ExtractException(e.message ?: "사진을 받지 못했습니다")
                    partial = true
                }
            }
            val site = Site.of(url)?.label ?: "X".takeIf { TweetParser.tweetId(url) != null }
            // Photos-only when video came through.
            val linked = Photos.linked(pages.all, url)
            if (!sound && photos.isEmpty() && Gallery.after(ok, error.orEmpty(), url, linked)) {
                listener.state("사진 찾는 중")
                var count = 0
                val said = try {
                    val (code, said) = gallery.run(Gallery.options(work.path, ok, cookies.takeIf { it.isFile }?.path) + (linked ?: url)) {
                        if (it.startsWith(work.path)) listener.state("사진 받는 중 ${++count}")
                    }
                    partial = Gallery.partial(code, ok, count)
                    said
                } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    if (!ok && finished(work).isEmpty()) throw e
                    "$e" // what is here must not be lost over this
                }
                if (count == 0) Log.w("Magpie", "gallery-dl: ${said.takeLast(1500)}")
                if (!ok && finished(work).isEmpty()) throw ExtractException(Gallery.explain(said, site.takeIf { linked == null }) ?: Ytdlp.explain(error.orEmpty(), url, site))
            } else if (!ok && finished(work).isEmpty()) throw ExtractException(Ytdlp.explain(error.orEmpty(), url, site))

            val files = withContext(Dispatchers.IO) { withoutCopies(finished(work).filter { !sound || isSound(it) }) }
                .mapNotNull { f -> mime(f)?.let { LocalFile(f, it) } }
            if (files.isEmpty()) throw ExtractException((if (sound) "받을 소리가 없습니다" else "받을 사진이나 영상이 없습니다") + " (생방송은 받을 수 없습니다)")
            listener.state("저장하는 중")
            listener.progress(null)
            store(files)
            return partial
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
                val done = try {
                    if (answers()) { YoutubeDL.getInstance().updateYoutubeDL(app, YoutubeDL.UpdateChannel._STABLE); true } else false
                } catch (_: Exception) { false }
                // Offline or rate limited: the version already here may still work. Ask again in an hour and not at every download.
                prefs.edit().putLong(CHECKED, if (done) now else now - DAY_MS + HOUR_MS).apply()
            }
        }
    }

    /** The library asks the same address without any time limit, and all downloads wait for it. */
    private fun answers(): Boolean {
        val c = URL("https://api.github.com/repos/yt-dlp/yt-dlp/releases/latest").openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 10_000
        try { return c.responseCode == 200 && c.inputStream.use { it.readBytes() }.isNotEmpty() } finally { c.disconnect() }
    }

    fun version(): String? = if (ready) YoutubeDL.getInstance().versionName(app) else null

    private fun report(line: String, percent: Float, listener: Listener) {
        when (val l = Ytdlp.read(line)) {
            is Ytdlp.Line.Title -> listener.title(l.text)
            Ytdlp.Line.Merging -> { listener.state("영상과 소리 합치는 중"); listener.progress(null) }
            Ytdlp.Line.Extracting -> { listener.state("소리만 꺼내는 중"); listener.progress(null) }
            is Ytdlp.Line.Progress -> { listener.state("받는 중"); listener.progress((percent / 100f).coerceIn(0f, 1f)) }
            null -> {}
        }
    }

    private fun writeCookies(url: String, file: File): File? {
        // Any site opened in the app's login window may have left cookies.
        val host = Links.host(url) ?: return null
        val site = Site.of(url)
        val home = Links.home(host).let { if (it == host) host else "www.$it" }
        val header = CookieManager.getInstance().getCookie(site?.let { "https://www.${it.domain}" } ?: "https://$home") ?: return null
        file.writeText(Links.cookieFile(site?.domain ?: Links.domain(host), header, System.currentTimeMillis() / 1000 + 86_400))
        return file
    }

    private fun mime(f: File): String? = when (val ext = f.extension.lowercase()) {
        "mkv" -> "video/x-matroska"
        "opus" -> "audio/ogg"
        "m4a" -> "audio/mp4"
        else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
    }?.takeIf { it.startsWith("video/") || it.startsWith("audio/") || it.startsWith("image/") }

    companion object {
        private const val CHECKED = "checked"
        private const val DAY_MS = 86_400_000L
        private const val HOUR_MS = 3_600_000L
    }
}
