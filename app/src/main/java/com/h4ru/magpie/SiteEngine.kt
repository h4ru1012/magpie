package com.h4ru.magpie

import android.content.Context
import android.util.Log
import android.webkit.CookieManager
import com.h4ru.magpie.ui.Listener
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLException
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Everything that is not X goes through yt-dlp, which runs inside the app. */
class SiteEngine(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("engine", Context.MODE_PRIVATE)
    private val gallery = GalleryRunner(app)
    private val setup = Mutex()
    private var ready = false
    private var running = 0

    /** Counts who uses yt-dlp: an update replaces the files a run still reads from. */
    private suspend fun <T> using(listener: Listener, block: suspend () -> T): T {
        setup.withLock { prepareNow(listener); running++ }
        try { return block() } finally { withContext(NonCancellable) { setup.withLock { running-- } } }
    }

    /** Downloads into [folder], which the caller removes or keeps for the next try, and hands the files to [store], in two parts when one of them is a broadcast. True when something of the post did not come. */
    suspend fun download(link: String, want: Want, listener: Listener, folder: File, store: suspend (List<Ready>) -> Unit): Boolean = using(listener) {
        val url = TweetParser.onX(link)
        // X locks accounts it finds suspicious, so the account is used only for what needs it.
        if (TweetParser.tweetId(url) != null && Session.loggedIn()) {
            try { return@using attempt(url, want, false, listener, folder, store) } catch (e: SaveException) { throw e } catch (_: ExtractException) { currentCoroutineContext().ensureActive() }
            delay(Pace.wait(System.currentTimeMillis()))
        }
        attempt(url, want, true, listener, folder, store)
    }

    private suspend fun attempt(url: String, want: Want, useLogin: Boolean, listener: Listener, folder: File, store: suspend (List<Ready>) -> Unit, live: Boolean = false): Boolean {
        val sound = want.sound
        listener.state(if (sound) "소리 찾는 중" else "사진·영상 찾는 중")
        // A recording cannot go on where it was.
        val work = if (live) File(app.work, UUID.randomUUID().toString()) else folder
        val id = work.name
        work.mkdirs()
        quit(id) // of an app that was ended
        val cookies = File(app.work, "$id.cookies")
        try {
            val post = withContext(Dispatchers.IO) { Posts.load(url, want.height, sound, Session::cookies) }
            post?.let { listener.title(it.title) }
            val request = YoutubeDLRequest(post?.videos ?: listOf(url))
            for ((option, argument) in Ytdlp.pairs(Ytdlp.options(want, "${work.absolutePath}/${post?.name ?: "%(extractor_key)s_%(id).60s"}_%(autonumber)s.%(ext)s", live))) {
                if (argument == null) request.addOption(option) else request.addOption(option, argument)
            }
            if (useLogin) writeCookies(url, cookies)?.let { request.addOption("--cookies", it.absolutePath) }

            if (!sound && Photos.inPages(url)) request.addOption("--dump-pages")

            val pages = Pages()
            var error: String? = null
            val infos = ConcurrentHashMap<String, Info>()
            var skipped = false // it is on air
            var stopped = false
            var tooBig: Long? = null
            var last = "" // what it complained of while recording
            if (live) listener.recording { stopped = true; quit(id) }
            try {
                if (post?.videos?.isEmpty() != true) runInterruptible(Dispatchers.IO) {
                    // ffmpeg tells how long the recording is where errors go.
                    YoutubeDL.getInstance().execute(request, id, live) { percent, _, line ->
                        if (pages.take(line)) return@execute
                        if (Ytdlp.onAir(line)) skipped = true
                        if (Ytdlp.more(line)) listener.cut(Ytdlp.MOST)
                        if (live && "ERROR" in line) last = line
                        if (live) Ytdlp.recorded(line)?.let { listener.state("녹화 중 $it"); return@execute }
                        when (val l = Ytdlp.read(line)) {
                            is Ytdlp.Line.About -> infos[l.number] = l.info
                            is Ytdlp.Line.Chapters -> infos.computeIfPresent(l.number) { _, i -> i.copy(chapters = l.names) }
                            is Ytdlp.Line.Progress -> {
                                if (l.left > app.noBackupFilesDir.usableSpace) { tooBig = l.total; quit(id) }
                                report(line, percent, listener)
                            }
                            is Ytdlp.Line.Title -> if (post == null) listener.title(l.text)
                            else -> report(line, percent, listener)
                        }
                    }
                }
            } catch (e: YoutubeDLException) {
                Log.w("Magpie", "yt-dlp ${version()}: ${e.message}")
                error = if (live) last else e.message.orEmpty()
            } catch (e: YoutubeDL.CanceledException) {
                tooBig?.let { throw SaveException("남은 공간이 부족합니다 (${it / 1_000_000}MB 필요)") }
                if (!stopped) throw ExtractException("받기를 취소했습니다")
                error = ""
            }
            listener.recording(null)
            listener.progress(null)
            val about = post?.info ?: Photos.about(pages.all, url)
            if (about != null && (post != null || TweetParser.tweetId(url) != null)) infos.clear() // its title has the name in it once more
            val other = about ?: Info(Links.host(url)?.let(Links::domain).orEmpty(), id.takeLast(8), url = url)
            suspend fun keep(found: List<File>) {
                val files = if (want.pick && found.size > 1) listener.choose(found) else found
                listener.state("저장하는 중")
                listener.progress(null)
                (about ?: infos.entries.minByOrNull { it.key }?.value)?.let(listener::about)
                store(withContext(Dispatchers.IO) { ready(files, infos, other, want, work) })
            }
            if (skipped && want.live) {
                // The other videos of a list are saved first: the recording may take hours.
                val here = whole(work, sound, error == null)
                if (here.isEmpty()) return attempt(url, want, useLogin, listener, folder, store, live = true)
                keep(here)
                return try { attempt(url, want, useLogin, listener, folder, store, live = true) || error != null } catch (e: ExtractException) {
                    Log.w("Magpie", "recording: ${e.message}")
                    true
                }
            }
            if (skipped && finished(work).isEmpty()) throw ExtractException(Ytdlp.ON_AIR)
            // Stopped by the user, or the broadcast broke off: what is there is kept.
            if (live) mend(work, sound) { args ->
                listener.state("녹화한 것을 정리하는 중")
                Ffmpeg.run(app, args).let { (code, said) -> if (code != 0) Log.w("Magpie", said.takeLast(1500)); code }
            }
            if (live && finished(work).isNotEmpty()) error = null
            // The video is worth more than its subtitles.
            error?.let { e -> Ytdlp.less(e, want)?.let { return attempt(url, it, useLogin, listener, folder, store) } }

            val photos = post?.photos?.takeIf { !sound } ?: Photos.find(pages.all, url)
            val ok = error == null || photos.isNotEmpty() && Ytdlp.noVideo(error)
            var partial = !ok
            if (photos.isNotEmpty()) {
                val name = post?.name ?: ("Reddit_" + (Regex("comments/(\\w+)").find(url)?.groupValues?.get(1) ?: id.take(8)))
                val job = currentCoroutineContext()[Job]
                try {
                    val got = runInterruptible(Dispatchers.IO) {
                        Photos.fetch(photos, work, name, { job?.ensureActive() }, post?.info?.url) {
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
            if (!sound && !live && post == null && photos.isEmpty() && Gallery.after(ok, error.orEmpty(), url, linked)) {
                listener.state("사진 찾는 중")
                var count = 0
                var here: Info? = null // of the file that comes next
                val said = try {
                    val (code, said) = gallery.run(Gallery.options(work.path, ok, cookies.takeIf { it.isFile }?.path, want.rate) + (linked ?: url)) {
                        Gallery.read(it, linked ?: url)?.let { i -> here = i }
                        val at = Gallery.saved(it)
                        if (at.startsWith(work.path) && about == null) here?.let { i -> infos[File(at).name] = i }
                        if (at.startsWith(work.path)) listener.state("사진 받는 중 ${++count}")
                    }
                    partial = Gallery.partial(code, ok, count)
                    if (count >= Gallery.MOST) listener.cut(Gallery.MOST)
                    said
                } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    if (!ok && finished(work).isEmpty()) throw e
                    "$e" // what is here must not be lost over this
                }
                if (count == 0) Log.w("Magpie", "gallery-dl: ${said.takeLast(1500)}")
                if (!ok && finished(work).isEmpty()) throw ExtractException(Gallery.explain(said, site.takeIf { linked == null }) ?: Ytdlp.explain(error.orEmpty(), url, site), Ytdlp.errors(error.orEmpty()))
            } else if (!ok && finished(work).isEmpty()) throw ExtractException(Ytdlp.explain(error.orEmpty(), url, site), Ytdlp.errors(error.orEmpty()))

            val files = whole(work, sound, !partial)
            if (files.isEmpty()) throw ExtractException(if (sound) "받을 소리가 없습니다" else "받을 사진이나 영상이 없습니다")
            keep(files)
            return partial
        } finally {
            quit(id)
            if (live) work.deleteRecursively()
            cookies.delete()
        }
    }

    private suspend fun whole(work: File, sound: Boolean, end: Boolean) = withContext(Dispatchers.IO) { results(work, sound, end) }.filter { Downloads.mime(it.name) != null }

    /** Ends yt-dlp and the ffmpeg it started, which would go on without it. The folder named [id] is in the command line of both. */
    private fun quit(id: String) {
        YoutubeDL.getInstance().destroyProcessById(id)
        for (p in File("/proc").listFiles().orEmpty()) { // Android shows only the app's own
            val pid = p.name.toIntOrNull() ?: continue
            if (runCatching { id in File(p, "cmdline").readText() }.getOrDefault(false)) android.os.Process.killProcess(pid)
        }
    }

    suspend fun prepare() = setup.withLock { prepareNow(silent) }

    private val silent = object : Listener {
        override fun state(text: String) {}
        override fun title(text: String) {}
        override fun progress(fraction: Float?) {}
    }

    /** Asks yt-dlp about [url] without downloading. */
    suspend fun ask(url: String, options: List<String>): String = using(silent) {
        val id = UUID.randomUUID().toString()
        val cookies = File(app.work, "$id.cookies").apply { parentFile!!.mkdirs() }
        try {
            val request = YoutubeDLRequest(url)
            for ((option, argument) in Ytdlp.pairs(options)) if (argument == null) request.addOption(option) else request.addOption(option, argument)
            writeCookies(url, cookies)?.let { request.addOption("--cookies", it.absolutePath) }
            try { runInterruptible(Dispatchers.IO) { YoutubeDL.getInstance().execute(request, id, null) }.out } catch (e: YoutubeDLException) { e.message.orEmpty() }
        } finally {
            quit(id)
            cookies.delete()
        }
    }

    suspend fun askGallery(url: String, options: List<String>): String {
        prepare()
        val cookies = File(app.work, "${UUID.randomUUID()}.cookies").apply { parentFile!!.mkdirs() }
        try {
            val login = writeCookies(url, cookies)
            if (Links.galleryOnly(url) && "bsky.app" !in url && !Session.loggedIn()) throw ExtractException("X 로그인이 필요합니다. 로그인한 뒤 다시 시도해 주세요")
            if (login != null && Links.galleryOnly(url) && "bsky.app" !in url) delay(Pace.wait(System.currentTimeMillis()))
            return gallery.run(options + (login?.let { listOf("--cookies", it.path) } ?: emptyList()) + url) {}.second
        } finally { cookies.delete() }
    }

    /** Only while [setup] is held. */
    private suspend fun prepareNow(listener: Listener) {
        withContext(Dispatchers.IO) {
            if (!ready) {
                listener.state("받기 엔진 준비 중 (처음 한 번만 오래 걸립니다)")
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
            if (running == 0 && now - prefs.getLong(CHECKED, 0) > DAY_MS) {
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
            Ytdlp.Line.Cutting -> { listener.state("광고 구간을 빼는 중"); listener.progress(null) }
            Ytdlp.Line.Splitting -> { listener.state("챕터별로 나누는 중"); listener.progress(null) }
            Ytdlp.Line.Extracting -> { listener.state("소리만 꺼내는 중"); listener.progress(null) }
            is Ytdlp.Line.Progress -> { listener.state("받는 중"); listener.progress((percent / 100f).coerceIn(0f, 1f)) }
            else -> {}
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

    companion object {
        private const val CHECKED = "checked"
        private const val DAY_MS = 86_400_000L
        private const val HOUR_MS = 3_600_000L
    }
}
