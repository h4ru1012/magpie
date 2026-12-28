package com.h4ru.magpie.desktop

import com.h4ru.magpie.Gallery
import com.h4ru.magpie.Pages
import com.h4ru.magpie.Photos
import com.h4ru.magpie.Posts
import com.h4ru.magpie.TweetParser
import com.h4ru.magpie.Ytdlp
import com.h4ru.magpie.Updates
import com.h4ru.magpie.DownloadException
import com.h4ru.magpie.SaveException
import com.h4ru.magpie.Pace
import com.h4ru.magpie.mend
import com.h4ru.magpie.ui.Listener
import com.h4ru.magpie.Info
import com.h4ru.magpie.Links
import com.h4ru.magpie.Ready
import com.h4ru.magpie.Want
import com.h4ru.magpie.ready
import com.h4ru.magpie.finished
import com.h4ru.magpie.isSound
import com.h4ru.magpie.results
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine

/** [partial]: something of the post did not come. */
class Saved(val files: List<File>, val partial: Boolean)

/** Runs the yt-dlp program for one link and moves what it made into the save folder. */
object Engine {
    /**
     * [had]: files of an earlier try, which are not saved a second time.
     * [folder] is left behind when it fails, for the next try to go on with, and also when it does not.
     */
    suspend fun download(link: String, listener: Listener, want: Want, had: List<File> = emptyList(), folder: File? = null): Saved {
        Tools.ensure { text, p -> if (text.isNotEmpty()) { listener.state(text); listener.progress(p) } }
        val url = TweetParser.onX(link)
        // X locks accounts it finds suspicious, so the account is used only for what needs it.
        if (Login.forUrl(url) == Login.X && (Login.X.loggedIn || Settings.firefox)) {
            try { return attempt(url, listener, want, had, folder, useLogin = false) } catch (e: SaveException) { throw e } catch (_: DownloadException) {}
            kotlinx.coroutines.delay(Pace.wait(System.currentTimeMillis()))
        }
        return attempt(url, listener, want, had, folder, useLogin = true)
    }

    /** The login for yt-dlp or gallery-dl, which take it the same way: the one kept here, else Firefox's if that is wanted and [allowed]. */
    private fun account(cookies: File?, allowed: Boolean): List<String> =
        if (cookies != null) listOf("--cookies", cookies.path) else if (allowed && Settings.firefox) listOf("--cookies-from-browser", "firefox") else emptyList()

    /** Asks yt-dlp about [url] without downloading. Logins are not used for X. */
    suspend fun ask(url: String, options: List<String>): String {
        Tools.ensure { _, _ -> }
        val jar = File(Paths.work, "${Paths.runName()}.cookies")
        try {
            val login = Login.forUrl(url).takeIf { it != Login.X }
            val cookies = login?.let { Paths.cookieFile(it.domain) }?.takeIf { it.isFile }?.let { Paths.privately(jar, it.readBytes()) }
            return run(buildList {
                add(Tools.ytdlp.path); addAll(options); add("--encoding"); add("utf-8")
                if (Tools.quickjs.isFile) { add("--js-runtimes"); add("quickjs:${Tools.quickjs.path}") }
                addAll(account(cookies, Login.forUrl(url) != Login.X))
                add("--"); add(url)
            }) { true }.second
        } finally { jar.delete() }
    }

    suspend fun askGallery(url: String, options: List<String>): String {
        if (!Tools.ensureGallery { _, _ -> }) throw DownloadException("사진 받기 도구를 준비하지 못했습니다. 잠시 뒤 다시 시도해 주세요")
        val jar = File(Paths.work, "${Paths.runName()}.cookies")
        try {
            val login = Login.forUrl(url)
            val cookies = login?.let { Paths.cookieFile(it.domain) }?.takeIf { it.isFile }?.let { Paths.privately(jar, it.readBytes()) }
            if (cookies == null && login == Login.X && !Settings.firefox) throw DownloadException("X 로그인이 필요합니다. 로그인한 뒤 다시 시도해 주세요")
            if (login == Login.X) kotlinx.coroutines.delay(Pace.wait(System.currentTimeMillis()))
            return run(listOf(Tools.gallerydl.path) + options + account(cookies, true) + url, keep = 200_000) { true }.second
        } finally { jar.delete() }
    }

    /** Moves a file made here into [dir]. */
    suspend fun keep(file: File, dir: File, name: String): File = withContext(Dispatchers.IO) { store(listOf(Ready(file, name, "")), dir, emptyList()).single() }

    private suspend fun attempt(url: String, listener: Listener, want: Want, had: List<File>, folder: File?, useLogin: Boolean, live: Boolean = false): Saved {
        val sound = want.sound
        listener.state(if (sound) "소리 찾는 중" else "영상 찾는 중")
        listener.progress(null)
        // A recording cannot go on where it was.
        val given = folder.takeIf { !live }
        val work = (given ?: File(Paths.work, Paths.runName())).apply { mkdirs() }
        val id = work.name
        // yt-dlp rewrites the cookie file it is given, so every download gets its own copy.
        val jar = File(Paths.work, "${Paths.runName()}.cookies")
        try {
            val post = withContext(Dispatchers.IO) { Posts.load(url, want.height, sound, Desk::cookies) }
            post?.let { listener.title(it.title) }
            val login = Login.forUrl(url)
            val cookies = login?.let { Paths.cookieFile(it.domain) }?.takeIf { useLogin && it.isFile }?.let { Paths.privately(jar, it.readBytes()) }
            jar.deleteOnExit() // closing the app does not come to the finally below
            val cmd = buildList {
                add(Tools.ytdlp.path)
                addAll(Ytdlp.options(want, File(work, (post?.name ?: "%(extractor_key)s_%(id).60s") + "_%(autonumber)s.%(ext)s").path, live))
                if (!sound && Photos.inPages(url)) add("--dump-pages")
                Tools.ffmpeg?.let { add("--ffmpeg-location"); add(it.path) }
                if (Tools.quickjs.isFile) { add("--js-runtimes"); add("quickjs:${Tools.quickjs.path}") }
                addAll(account(cookies, useLogin))
                add("--encoding"); add("utf-8")
                add("--")
                addAll(post?.videos ?: listOf(url))
            }
            val pages = Pages()
            val infos = java.util.concurrent.ConcurrentHashMap<String, Info>()
            val (code, output) = if (post?.videos?.isEmpty() == true) 0 to "" else run(cmd, { p -> if (live) listener.recording { kill(p) } }) { line ->
                if (pages.take(line)) return@run false
                if (Ytdlp.more(line)) listener.cut(Ytdlp.MOST)
                if (live) Ytdlp.recorded(line)?.let { listener.state("녹화 중 $it"); return@run false }
                when (val l = Ytdlp.read(line)) {
                    is Ytdlp.Line.Title -> if (post == null) listener.title(l.text)
                    Ytdlp.Line.Merging -> { listener.state("영상과 소리 합치는 중"); listener.progress(null) }
                    Ytdlp.Line.Extracting -> { listener.state("소리만 꺼내는 중"); listener.progress(null) }
                    Ytdlp.Line.Cutting -> { listener.state("광고 구간을 빼는 중"); listener.progress(null) }
                    Ytdlp.Line.Splitting -> { listener.state("챕터별로 나누는 중"); listener.progress(null) }
                    is Ytdlp.Line.About -> { infos[l.number] = l.info; return@run false }
                    is Ytdlp.Line.Chapters -> { infos.computeIfPresent(l.number) { _, i -> i.copy(chapters = l.names) }; return@run false }
                    is Ytdlp.Line.Progress -> {
                        room(l)
                        listener.state("받는 중"); listener.progress(l.fraction) }
                    null -> {}
                }
                true
            }
            listener.recording(null)
            listener.progress(null)
            if (!live && want.live && Ytdlp.onAir(output)) {
                if (finished(work).none { !sound || isSound(it) }) return attempt(url, listener, want, had, folder, useLogin, live = true)
                // The other videos of a list are saved first: the recording may take hours.
                val first = save(url, id, infos, want, work, had, listener, code != 0)
                (first.files - had.toSet()).forEach { listener.kept(Desk.look(it.path)) }
                return try { attempt(url, listener, want, had, folder, useLogin, live = true).let { Saved(first.files + it.files, first.partial || it.partial) } } catch (e: DownloadException) {
                    System.err.println("recording: ${e.message}")
                    Saved(first.files, true)
                }
            }
            // Stopped by the user, or the broadcast broke off: what is there is kept.
            if (live) mend(work, sound) { args ->
                listener.state("녹화한 것을 정리하는 중")
                Ffmpeg.run(args).let { (c, o) -> if (c != 0) System.err.println(o); c }
            }
            if (live && finished(work).isNotEmpty()) return save(url, id, infos, want, work, had, listener, false)
            val photos = post?.photos?.takeIf { !sound } ?: Photos.find(pages.all, url)
            val about = post?.info ?: Photos.about(pages.all, url)
            if (about != null && (post != null || TweetParser.tweetId(url) != null)) infos.clear() // its title has the name in it once more
            val ok = code == 0 || photos.isNotEmpty() && Ytdlp.noVideo(output)
            var partial = !ok
            if (photos.isNotEmpty() && (ok || useLogin)) {
                val name = post?.name ?: TweetParser.tweetId(url)?.let { "Twitter_$it" } ?: ("Reddit_" + (Regex("comments/(\\w+)").find(url)?.groupValues?.get(1) ?: id.take(8)))
                val job = currentCoroutineContext()[Job]
                withContext(Dispatchers.IO) {
                    try {
                        val got = Photos.fetch(photos, work, name, { job?.ensureActive() }, post?.info?.url) { listener.state(if (photos.size == 1) "사진 받는 중" else "사진 받는 중 $it/${photos.size}") }
                        if (got.size < photos.size) partial = true
                    } catch (e: IOException) {
                        if (ok && finished(work).isEmpty()) throw DownloadException(e.message ?: "사진을 받지 못했습니다")
                        partial = true
                    }
                }
            }
            if (!ok) Ytdlp.less(output, want)?.let { return attempt(url, listener, it, had, folder, useLogin) }
            if (!ok) System.err.println("yt-dlp exit $code:\n$output")
            // Photos-only when video came through.
            val linked = Photos.linked(pages.all, url)
            if (!sound && post == null && photos.isEmpty() && Gallery.after(ok, output, url, linked)) {
                val why = try {
                    val r = gallery(linked ?: url, ok, want.rate, account(cookies, useLogin), work, listener, login?.label.takeIf { linked == null }) { name, i -> if (about == null) infos[name] = i }
                    partial = r.partial
                    r.why
                } catch (e: IOException) {
                    if (!ok && finished(work).isEmpty()) throw e
                    null // what is here must not be lost over this
                }
                if (!ok && finished(work).isEmpty()) throw DownloadException(why ?: Ytdlp.explain(output, url, login?.label), Ytdlp.errors(output))
            } else if (!ok && (finished(work).isEmpty() || !useLogin)) throw DownloadException(Ytdlp.explain(output, url, login?.label), Ytdlp.errors(output))
            if (Ytdlp.onAir(output) && finished(work).isEmpty()) throw DownloadException(Ytdlp.ON_AIR)
            return save(url, id, infos, want, work, had, listener, partial, about)
        } finally {
            jar.delete()
            if (given == null) remove(work)
        }
    }

    /** After a cancel the killed programs may hold their files for a moment. */
    fun remove(work: File) { for (i in 1..20) { if (work.deleteRecursively()) break; Thread.sleep(100) } }

    private suspend fun save(url: String, id: String, infos: Map<String, Info>, want: Want, work: File, had: List<File>, listener: Listener, partial: Boolean, about: Info? = null): Saved {
        var made = results(work, want.sound, !partial)
        if (made.isEmpty()) throw DownloadException(if (want.sound) "받을 소리가 없습니다" else "받을 사진이나 영상이 없습니다")
        if (want.pick && made.size > 1) made = listener.choose(made)
        listener.state("저장하는 중")
        (about ?: infos.entries.minByOrNull { it.key }?.value)?.let(listener::about)
        return withContext(Dispatchers.IO) { Saved(store(ready(made, infos, about ?: Info(Links.host(url)?.let(Links::domain).orEmpty(), id.takeLast(8), url = url), want, work), Settings.saveDir, had), partial) }
    }

    /** [why] nothing came, when gallery-dl can tell. */
    private class Photographed(val partial: Boolean, val why: String?)

    /** Runs gallery-dl into [work]. */
    private suspend fun gallery(url: String, photosOnly: Boolean, rate: Int, account: List<String>, work: File, listener: Listener, site: String?, told: (String, Info) -> Unit): Photographed {
        if (!Tools.ensureGallery { text, p -> listener.state(text); listener.progress(p) }) return Photographed(!photosOnly, null)
        listener.state("사진 찾는 중")
        listener.progress(null)
        var count = 0
        var here: Info? = null // of the file that comes next
        val (code, output) = run(listOf(Tools.gallerydl.path) + Gallery.options(work.path, photosOnly, null, rate) + account + url) { line ->
            Gallery.read(line, url)?.let { here = it; return@run false } // the words of a post are no message
            val at = Gallery.saved(line)
            if (at.startsWith(work.path)) { listener.state("사진 받는 중 ${++count}"); here?.let { told(File(at).name, it) } }
            true
        }
        if (count >= Gallery.MOST) listener.cut(Gallery.MOST)
        if (code != 0) System.err.println("gallery-dl exit $code:\n$output")
        return Photographed(Gallery.partial(code, photosOnly, count), Gallery.explain(output, site))
    }

    /** Runs a program and returns its exit code and last lines. [line] says whether a line is worth keeping. */
    internal suspend fun run(cmd: List<String>, started: (Process) -> Unit = {}, keep: Int = 40, line: (String) -> Boolean): Pair<Int, String> {
        val tail = ArrayDeque<String>()
        val p = ProcessBuilder(cmd).redirectErrorStream(true).apply {
            environment()["PYTHONIOENCODING"] = "utf-8"
            environment()["PYTHONUTF8"] = "1"
        }.start()
        started(p)
        try {
            val code = suspendCancellableCoroutine { cont ->
                // Cancel kills the process, which ends the read below.
                cont.invokeOnCancellation { kill(p) }
                thread(isDaemon = true, name = "tool") {
                    try {
                        p.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                            for (l in lines) if (line(l)) synchronized(tail) { if (tail.size > keep) tail.removeFirst(); tail.addLast(l) }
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
        val all = p.descendants().toList() + p.toHandle()
        all.forEach { it.destroyForcibly() }
        // The next try may write to the same files.
        all.forEach { runCatching { it.onExit().get(3, TimeUnit.SECONDS) } }
    }

    /** Better to stop now than at the end. */
    private fun room(p: Ytdlp.Line.Progress) {
        val total = p.total
        val dir = generateSequence(Settings.saveDir) { it.parentFile }.firstOrNull { it.isDirectory } ?: return
        // On one drive the file is only moved in the end, on another one it needs its whole size there.
        val apart = runCatching { Files.getFileStore(dir.toPath()) != Files.getFileStore(Paths.work.toPath()) }.getOrDefault(false)
        if (total > 0 && (Paths.work.usableSpace < p.left || apart && dir.usableSpace < total)) throw SaveException("남은 공간이 부족합니다 (${total / 1_000_000}MB 필요)")
    }

    /** All of [files] or none: a copy that broke off must not look like a video. */
    private fun store(files: List<Ready>, dir: File, had: List<File>): List<File> {
        val done = mutableListOf<File>()
        val all = mutableListOf<File>()
        val part = File(dir, ".magpie-${Paths.runName()}.part")
        try {
            dir.mkdirs()
            for (r in files) {
                val f = r.file
                val to = if (r.folder.isEmpty()) dir else File(dir, r.folder).apply { mkdirs() }
                val same = had.firstOrNull { it.isFile && it.length() == f.length() && Updates.sha256(it) == Updates.sha256(f) }
                if (same != null) { all += same; continue }
                Files.move(f.toPath(), part.toPath())
                // Two downloads may finish with the same name at the same moment.
                synchronized(this) { done += unique(to, r.name).also { Files.move(part.toPath(), it.toPath()); all += it } }
            }
            return all
        } catch (e: IOException) {
            val full = dir.isDirectory && dir.usableSpace < files.sumOf { it.file.length() }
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
