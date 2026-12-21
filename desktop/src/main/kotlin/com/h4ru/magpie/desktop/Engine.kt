package com.h4ru.magpie.desktop

import com.h4ru.magpie.Ytdlp
import java.io.File
import java.util.UUID
import kotlin.concurrent.thread
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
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
                Tools.ffmpeg?.let { add("--ffmpeg-location"); add(it.path) }
                if (Tools.quickjs.isFile) { add("--js-runtimes"); add("quickjs:${Tools.quickjs.path}") }
                if (cookies != null) { add("--cookies"); add(cookies.path) }
                else if (useLogin && Settings.firefox) { add("--cookies-from-browser"); add("firefox") }
                add("--encoding"); add("utf-8")
                add("--")
                add(url)
            }
            val tail = ArrayDeque<String>()
            val p = ProcessBuilder(cmd).redirectErrorStream(true).apply {
                environment()["PYTHONIOENCODING"] = "utf-8"
                environment()["PYTHONUTF8"] = "1"
            }.start()
            val code = try {
                suspendCancellableCoroutine { cont ->
                    // Cancel kills the process, which ends the read below.
                    cont.invokeOnCancellation { kill(p) }
                    thread(isDaemon = true, name = "yt-dlp") {
                        try {
                            p.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                                for (line in lines) {
                                    synchronized(tail) { if (tail.size > 40) tail.removeFirst(); tail.addLast(line) }
                                    when (val l = Ytdlp.read(line)) {
                                        is Ytdlp.Line.Title -> listener.title(l.text)
                                        Ytdlp.Line.Merging -> { listener.state("영상과 소리 합치는 중"); listener.progress(null) }
                                        is Ytdlp.Line.Progress -> { listener.state("받는 중"); listener.progress(l.fraction) }
                                        null -> {}
                                    }
                                }
                            }
                            cont.resume(p.waitFor())
                        } catch (e: Exception) {
                            if (cont.isActive) cont.resumeWithException(e)
                        }
                    }
                }
            } finally {
                kill(p)
            }
            if (code != 0) {
                System.err.println("yt-dlp exit $code:\n" + tail.joinToString("\n"))
                throw DownloadException(Ytdlp.explain(synchronized(tail) { tail.joinToString("\n") }, url, login?.label))
            }
            val made = work.listFiles().orEmpty().filter { it.isFile && it.length() > 0 && !it.name.endsWith(".part") }.sortedBy { it.name }
            if (made.isEmpty()) throw DownloadException("받을 영상이 없습니다 (생방송은 받을 수 없습니다)")
            listener.state("저장하는 중")
            val dir = Settings.saveDir.apply { mkdirs() }
            return made.map { f -> unique(dir, f.name).also { f.copyTo(it); f.delete() } }
        } finally {
            jar.delete()
            // After a cancel the killed programs may hold their files for a moment.
            for (i in 1..20) { if (work.deleteRecursively()) break; Thread.sleep(100) }
        }
    }

    /** yt-dlp may have started ffmpeg: stop that too. */
    private fun kill(p: Process) {
        if (!p.isAlive) return
        p.descendants().forEach { it.destroyForcibly() }
        p.destroyForcibly()
    }

    private fun unique(dir: File, name: String): File {
        var f = File(dir, name)
        var i = 2
        while (f.exists()) f = File(dir, "${name.substringBeforeLast('.')} ($i).${name.substringAfterLast('.')}").also { i++ }
        return f
    }
}
