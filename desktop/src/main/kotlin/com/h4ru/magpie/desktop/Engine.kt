package com.h4ru.magpie.desktop

import com.h4ru.magpie.Gallery
import com.h4ru.magpie.Pages
import com.h4ru.magpie.Photos
import com.h4ru.magpie.TweetParser
import com.h4ru.magpie.Ytdlp
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.concurrent.thread
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine

class DownloadException(message: String) : Exception(message)

/** Runs the yt-dlp program for one link and moves what it made into the save folder. */
object Engine {
    interface Listener {
        fun state(text: String)
        fun title(text: String)
        fun progress(fraction: Float?)
    }

    suspend fun download(url: String, listener: Listener): List<File> {
        Tools.ensure { text, p -> if (text.isNotEmpty()) { listener.state(text); listener.progress(p) } }
        // X locks accounts it finds suspicious, so the account is used only for what needs it.
        if (Login.forUrl(url) == Login.X && (Login.X.loggedIn || Settings.firefox)) {
            try { return attempt(url, listener, useLogin = false) } catch (_: DownloadException) {}
        }
        return attempt(url, listener, useLogin = true)
    }

    private suspend fun attempt(url: String, listener: Listener, useLogin: Boolean): List<File> {
        listener.state("영상 찾는 중")
        listener.progress(null)
        val id = UUID.randomUUID().toString()
        val work = File(Paths.work, id).apply { mkdirs() }
        // yt-dlp rewrites the cookie file it is given, so every download gets its own copy.
        val jar = File(Paths.work, "$id.cookies")
        try {
            val login = Login.forUrl(url)
            val cookies = login?.let { Paths.cookieFile(it.domain) }?.takeIf { useLogin && it.isFile }?.copyTo(jar)
            val cmd = buildList {
                add(Tools.ytdlp.path)
                addAll(Ytdlp.options(if (Settings.best) null else 1080, File(work, "%(extractor_key)s_%(id).60s_%(autonumber)s.%(ext)s").path))
                if (Photos.inPages(url)) add("--dump-pages")
                Tools.ffmpeg?.let { add("--ffmpeg-location"); add(it.path) }
                if (Tools.quickjs.isFile) { add("--js-runtimes"); add("quickjs:${Tools.quickjs.path}") }
                if (cookies != null) { add("--cookies"); add(cookies.path) }
                else if (useLogin && Settings.firefox) { add("--cookies-from-browser"); add("firefox") }
                add("--encoding"); add("utf-8")
                add("--")
                add(url)
            }
            val pages = Pages()
            val (code, output) = run(cmd) { line ->
                if (pages.take(line)) return@run false
                when (val l = Ytdlp.read(line)) {
                    is Ytdlp.Line.Title -> listener.title(l.text)
                    Ytdlp.Line.Merging -> { listener.state("영상과 소리 합치는 중"); listener.progress(null) }
                    is Ytdlp.Line.Progress -> { listener.state("받는 중"); listener.progress(l.fraction) }
                    null -> {}
                }
                true
            }
            listener.progress(null)
            val photos = Photos.find(pages.all, url)
            val ok = code == 0 || photos.isNotEmpty() && Ytdlp.noVideo(output)
            if (photos.isNotEmpty() && ok) {
                val name = TweetParser.tweetId(url)?.let { "Twitter_$it" } ?: ("Reddit_" + (Regex("comments/(\\w+)").find(url)?.groupValues?.get(1) ?: id.take(8)))
                val job = currentCoroutineContext()[Job]
                withContext(Dispatchers.IO) {
                    try {
                        Photos.fetch(photos, work, name, { job?.ensureActive() }) { listener.state(if (photos.size == 1) "사진 받는 중" else "사진 받는 중 $it/${photos.size}") }
                    } catch (e: IOException) { throw DownloadException(e.message ?: "사진을 받지 못했습니다") }
                }
            }
            if (!ok) System.err.println("yt-dlp exit $code:\n$output")
            // Photos: always try gallery-dl after yt-dlp (photos-only when video came through).
            if (photos.isEmpty() && (ok || Gallery.after(output, url))) {
                val why = gallery(url, ok, cookies, work, listener, login?.label)
                if (!ok && work.listFiles().isNullOrEmpty()) throw DownloadException(why ?: Ytdlp.explain(output, url, login?.label))
            } else if (!ok) throw DownloadException(Ytdlp.explain(output, url, login?.label))
            val made = dedup(work.listFiles().orEmpty().filter { it.isFile && it.length() > 0 && !it.name.endsWith(".part") }).sortedBy { it.name }
            if (made.isEmpty()) throw DownloadException("받을 사진이나 영상이 없습니다 (생방송은 받을 수 없습니다)")
            listener.state("저장하는 중")
            val dir = Settings.saveDir.apply { mkdirs() }
            return made.map { f -> unique(dir, f.name).also { f.copyTo(it); f.delete() } }
        } finally {
            jar.delete()
            // After a cancel the killed programs may hold their files for a moment.
            for (i in 1..20) { if (work.deleteRecursively()) break; Thread.sleep(100) }
        }
    }

    /** Runs gallery-dl into [work]. Returns why nothing came, when it can tell. */
    private suspend fun gallery(url: String, photosOnly: Boolean, cookies: File?, work: File, listener: Listener, site: String?): String? {
        if (!Tools.ensureGallery { text, p -> listener.state(text); listener.progress(p) }) return null
        listener.state("사진 찾는 중")
        listener.progress(null)
        var count = 0
        val (code, output) = run(listOf(Tools.gallerydl.path) + Gallery.options(work.path, photosOnly, cookies?.path) + url) { line ->
            if (line.startsWith(work.path)) listener.state("사진 받는 중 ${++count}")
            true
        }
        if (code != 0) System.err.println("gallery-dl exit $code:\n$output")
        return Gallery.explain(output, site)
    }

    /** Runs a program and returns its exit code and last lines. [line] says whether a line is worth keeping. */
    private suspend fun run(cmd: List<String>, line: (String) -> Boolean): Pair<Int, String> {
        val tail = ArrayDeque<String>()
        val p = ProcessBuilder(cmd).redirectErrorStream(true).apply {
            environment()["PYTHONIOENCODING"] = "utf-8"
            environment()["PYTHONUTF8"] = "1"
        }.start()
        try {
            val code = suspendCancellableCoroutine { cont ->
                // Cancel kills the process, which ends the read below.
                cont.invokeOnCancellation { kill(p) }
                thread(isDaemon = true, name = "tool") {
                    try {
                        p.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                            for (l in lines) if (line(l)) synchronized(tail) { if (tail.size > 40) tail.removeFirst(); tail.addLast(l) }
                        }
                        cont.resume(p.waitFor())
                    } catch (e: Exception) {
                        if (cont.isActive) cont.resumeWithException(e)
                    }
                }
            }
            return code to synchronized(tail) { tail.joinToString("\n") }
        } finally {
            kill(p)
        }
    }

    /** yt-dlp may have started ffmpeg: stop that too. */
    private fun kill(p: Process) {
        if (!p.isAlive) return
        p.descendants().forEach { it.destroyForcibly() }
        p.destroyForcibly()
    }

    private fun dedup(files: List<File>): List<File> {
        val seen = mutableMapOf<Long, MutableList<File>>()
        for (f in files) seen.getOrPut(f.length()) { mutableListOf() }.add(f)
        val keep = mutableSetOf<File>()
        for ((_, group) in seen) {
            if (group.size == 1) { keep += group[0]; continue }
            val unique = mutableListOf<ByteArray>()
            for (f in group) {
                val head = f.inputStream().use { it.readNBytes(8192) }
                if (unique.none { it.contentEquals(head) }) { keep += f; unique += head } else f.delete()
            }
        }
        return files.filter { it in keep }
    }

    private fun unique(dir: File, name: String): File {
        var f = File(dir, name)
        var i = 2
        val dot = name.lastIndexOf('.')
        while (f.exists()) {
            val numbered = if (dot > 0) "${name.substring(0, dot)} ($i)${name.substring(dot)}" else "$name ($i)"
            f = File(dir, numbered)
            i++
        }
        return f
    }
}
