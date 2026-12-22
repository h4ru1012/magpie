package com.h4ru.magpie.desktop

import com.h4ru.magpie.Gallery
import com.h4ru.magpie.Pages
import com.h4ru.magpie.Photos
import com.h4ru.magpie.TweetParser
import com.h4ru.magpie.Ytdlp
import com.h4ru.magpie.Updates
import com.h4ru.magpie.finished
import com.h4ru.magpie.isSound
import com.h4ru.magpie.withoutCopies
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.concurrent.thread
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine

open class DownloadException(message: String) : Exception(message)

/** The files came but could not be put into the save folder. Asking the site again does not help. */
class SaveException(message: String) : DownloadException(message)

/** [partial]: something of the post did not come. */
class Saved(val files: List<File>, val partial: Boolean)

/** Runs the yt-dlp program for one link and moves what it made into the save folder. */
object Engine {
    interface Listener {
        fun state(text: String)
        fun title(text: String)
        fun progress(fraction: Float?)
    }

    /** With [sound] only the sound is kept. [had]: files of an earlier try, which are not saved a second time. */
    suspend fun download(url: String, listener: Listener, sound: Boolean = false, had: List<File> = emptyList()): Saved {
        Tools.ensure { text, p -> if (text.isNotEmpty()) { listener.state(text); listener.progress(p) } }
        // X locks accounts it finds suspicious, so the account is used only for what needs it.
        if (Login.forUrl(url) == Login.X && (Login.X.loggedIn || Settings.firefox)) {
            try { return attempt(url, listener, sound, had, useLogin = false) } catch (e: SaveException) { throw e } catch (_: DownloadException) {}
        }
        return attempt(url, listener, sound, had, useLogin = true)
    }

    private suspend fun attempt(url: String, listener: Listener, sound: Boolean, had: List<File>, useLogin: Boolean): Saved {
        listener.state(if (sound) "소리 찾는 중" else "영상 찾는 중")
        listener.progress(null)
        val id = Paths.runName()
        val work = File(Paths.work, id).apply { mkdirs() }
        // yt-dlp rewrites the cookie file it is given, so every download gets its own copy.
        val jar = File(Paths.work, "$id.cookies")
        try {
            val login = Login.forUrl(url)
            val cookies = login?.let { Paths.cookieFile(it.domain) }?.takeIf { useLogin && it.isFile }?.let { Paths.privately(jar, it.readBytes()) }
            jar.deleteOnExit() // closing the app does not come to the finally below
            val cmd = buildList {
                add(Tools.ytdlp.path)
                addAll(Ytdlp.options(if (Settings.best) null else 1080, File(work, "%(extractor_key)s_%(id).60s_%(autonumber)s.%(ext)s").path, sound))
                if (!sound && Photos.inPages(url)) add("--dump-pages")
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
                    Ytdlp.Line.Extracting -> { listener.state("소리만 꺼내는 중"); listener.progress(null) }
                    is Ytdlp.Line.Progress -> { listener.state("받는 중"); listener.progress(l.fraction) }
                    null -> {}
                }
                true
            }
            listener.progress(null)
            val photos = Photos.find(pages.all, url)
            val ok = code == 0 || photos.isNotEmpty() && Ytdlp.noVideo(output)
            var partial = !ok
            if (photos.isNotEmpty() && (ok || useLogin)) {
                val name = TweetParser.tweetId(url)?.let { "Twitter_$it" } ?: ("Reddit_" + (Regex("comments/(\\w+)").find(url)?.groupValues?.get(1) ?: id.take(8)))
                val job = currentCoroutineContext()[Job]
                withContext(Dispatchers.IO) {
                    try {
                        val got = Photos.fetch(photos, work, name, { job?.ensureActive() }) { listener.state(if (photos.size == 1) "사진 받는 중" else "사진 받는 중 $it/${photos.size}") }
                        if (got.size < photos.size) partial = true
                    } catch (e: IOException) {
                        if (ok && finished(work).isEmpty()) throw DownloadException(e.message ?: "사진을 받지 못했습니다")
                        partial = true
                    }
                }
            }
            if (!ok) System.err.println("yt-dlp exit $code:\n$output")
            // Photos-only when video came through.
            val linked = Photos.linked(pages.all, url)
            if (!sound && photos.isEmpty() && Gallery.after(ok, output, url, linked)) {
                val why = try {
                    val r = gallery(linked ?: url, ok, cookies, work, listener, login?.label.takeIf { linked == null })
                    partial = r.partial
                    r.why
                } catch (e: IOException) {
                    if (!ok && finished(work).isEmpty()) throw e
                    null // what is here must not be lost over this
                }
                if (!ok && finished(work).isEmpty()) throw DownloadException(why ?: Ytdlp.explain(output, url, login?.label))
            } else if (!ok && (finished(work).isEmpty() || !useLogin)) throw DownloadException(Ytdlp.explain(output, url, login?.label))
            val made = withoutCopies(finished(work).filter { !sound || isSound(it) })
            if (made.isEmpty()) throw DownloadException((if (sound) "받을 소리가 없습니다" else "받을 사진이나 영상이 없습니다") + " (생방송은 받을 수 없습니다)")
            listener.state("저장하는 중")
            return withContext(Dispatchers.IO) { Saved(store(made, Settings.saveDir, had), partial) }
        } finally {
            jar.delete()
            // After a cancel the killed programs may hold their files for a moment.
            for (i in 1..20) { if (work.deleteRecursively()) break; Thread.sleep(100) }
        }
    }

    /** [why] nothing came, when gallery-dl can tell. */
    private class Photographed(val partial: Boolean, val why: String?)

    /** Runs gallery-dl into [work]. */
    private suspend fun gallery(url: String, photosOnly: Boolean, cookies: File?, work: File, listener: Listener, site: String?): Photographed {
        if (!Tools.ensureGallery { text, p -> listener.state(text); listener.progress(p) }) return Photographed(!photosOnly, null)
        listener.state("사진 찾는 중")
        listener.progress(null)
        var count = 0
        val (code, output) = run(listOf(Tools.gallerydl.path) + Gallery.options(work.path, photosOnly, cookies?.path) + url) { line ->
            if (line.startsWith(work.path)) listener.state("사진 받는 중 ${++count}")
            true
        }
        if (code != 0) System.err.println("gallery-dl exit $code:\n$output")
        return Photographed(Gallery.partial(code, photosOnly, count), Gallery.explain(output, site))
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

    /** All of [files] or none: a copy that broke off must not look like a video. */
    private fun store(files: List<File>, dir: File, had: List<File>): List<File> {
        val done = mutableListOf<File>()
        val all = mutableListOf<File>()
        val part = File(dir, ".magpie-${Paths.runName()}.part")
        try {
            dir.mkdirs()
            for (f in files) {
                val same = had.firstOrNull { it.isFile && it.length() == f.length() && Updates.sha256(it) == Updates.sha256(f) }
                if (same != null) { all += same; continue }
                f.copyTo(part)
                // Two downloads may finish with the same name at the same moment.
                synchronized(this) { done += unique(dir, f.name).also { Files.move(part.toPath(), it.toPath()); all += it } }
                f.delete()
            }
            return all
        } catch (e: IOException) {
            val full = dir.isDirectory && dir.usableSpace < files.sumOf { it.length() }
            part.delete()
            done.forEach { it.delete() }
            throw SaveException(if (full) "저장 폴더에 남은 공간이 부족합니다" else "저장 폴더에 쓰지 못했습니다: ${e.message}")
        }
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
