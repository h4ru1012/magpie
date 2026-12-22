package com.h4ru.magpie.desktop

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.json.JSONObject
import org.tukaani.xz.XZInputStream

/**
 * yt-dlp and ffmpeg, fetched from their official GitHub releases on first use and
 * kept in the app's data folder. yt-dlp updates itself once a day.
 */
object Tools {
    private val lock = Mutex()
    private val galleryLock = Mutex() // its own: a slow server there must not hold up other downloads
    private const val DAY_MS = 86_400_000L
    private const val HOUR_MS = 3_600_000L

    private val exe = if (Paths.windows) ".exe" else ""
    val ytdlp = File(Paths.tools, "yt-dlp$exe")
    private val ffmpegDir = File(Paths.tools, "ffmpeg")

    private val ytdlpUrl = "https://github.com/yt-dlp/yt-dlp/releases/latest/download/" + when {
        Paths.windows -> "yt-dlp.exe"
        Paths.arm -> "yt-dlp_linux_aarch64"
        else -> "yt-dlp_linux"
    }
    private val ffmpegUrl = "https://github.com/yt-dlp/FFmpeg-Builds/releases/download/latest/" + when {
        // The shared build: ffmpeg and ffprobe use the same DLLs (about half the size).
        Paths.windows -> "ffmpeg-master-latest-win64-gpl-shared.zip"
        Paths.arm -> "ffmpeg-master-latest-linuxarm64-gpl.tar.xz"
        else -> "ffmpeg-master-latest-linux64-gpl.tar.xz"
    }

    /** Runs the small script YouTube makes players solve. Pinned, so its checksum can be checked. */
    val quickjs = File(Paths.tools, "qjs$exe")
    private val quickjsFile = when {
        Paths.windows -> "qjs-windows-x86_64.exe" to "ff03398d74ea6e6bd3a8e58058f7003225abcac229d7d57775b7aaae812a49c7"
        Paths.arm -> "qjs-linux-aarch64" to "2c005c7171424a598d31c53c8dc4a0ae2e4958eb6fbb37908c885a307c78187c"
        else -> "qjs-linux-x86_64" to "85ded23b9fabe8c1644fc40a8d2bbdd71157affcbd807359c618cc717ee24d7d"
    }
    private val quickjsUrl = "https://github.com/quickjs-ng/quickjs/releases/download/v0.18.0/${quickjsFile.first}"
    private val quickjsSum = quickjsFile.second
    private var quickjsFailed = 0L

    /** The folder yt-dlp should look in for ffmpeg, or null to use the one on PATH. */
    var ffmpeg: File? = null
        private set

    suspend fun ensure(status: (String, Float?) -> Unit) = lock.withLock {
        withContext(Dispatchers.IO) {
            Paths.tools.mkdirs()
            if (!ytdlp.isFile) {
                fetch(ytdlpUrl, "받기 엔진(yt-dlp) 받는 중", status) { install(it.readBytes(), ytdlp) }
                Settings.updated = System.currentTimeMillis()
            }
            ffmpeg = when {
                File(ffmpegDir, "ffmpeg$exe").isFile -> ffmpegDir
                !Paths.windows && onPath("ffmpeg") -> null
                else -> {
                    fetch(ffmpegUrl, "영상 합치기 도구(ffmpeg) 받는 중", status, ::unpackFfmpeg)
                    ffmpegDir
                }
            }
            if (!quickjs.isFile && System.currentTimeMillis() - quickjsFailed > HOUR_MS) {
                // Without it yt-dlp still works, but YouTube may offer fewer formats.
                try {
                    fetch(quickjsUrl, "유튜브용 도구(QuickJS) 받는 중", status) {
                        val bytes = it.readBytes()
                        val sum = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { b -> "%02x".format(b) }
                        check(sum == quickjsSum) { "QuickJS 파일이 원본과 다릅니다" }
                        install(bytes, quickjs)
                    }
                } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    System.err.println("QuickJS: ${e.message}")
                    quickjsFailed = System.currentTimeMillis() // all downloads wait here: not again at each one
                }
            }
            if (System.currentTimeMillis() - Settings.updated > DAY_MS) {
                status("받기 엔진 업데이트 확인 중", null)
                // Sites change weekly; yt-dlp's official releases follow them.
                // The version already here still works: after a failure ask again in an hour and not at every download.
                Settings.updated = System.currentTimeMillis() - if (updateYtdlp()) 0 else DAY_MS - HOUR_MS
            }
            status("", null)
        }
    }

    /** All downloads wait for this, so it has an end, and a cancelled download does not wait for it. */
    private suspend fun updateYtdlp(): Boolean {
        val p = try {
            ProcessBuilder(ytdlp.path, "--ignore-config", "--socket-timeout", "10", "-U").redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
        } catch (_: IOException) { return false }
        try {
            repeat(3 * 60 * 5) {
                currentCoroutineContext().ensureActive()
                if (p.waitFor(200, TimeUnit.MILLISECONDS)) return p.exitValue() == 0
            }
            return false
        } finally {
            if (p.isAlive) { p.descendants().forEach { it.destroyForcibly() }; p.destroyForcibly() }
        }
    }

    private var galleryFailed = 0L

    val gallerydl = File(Paths.tools, "gallery-dl$exe")

    /** gallery-dl, for photo posts. Fetched when first needed. False where there is no build of it (Linux on ARM). */
    suspend fun ensureGallery(status: (String, Float?) -> Unit): Boolean = galleryLock.withLock {
        withContext(Dispatchers.IO) {
            if (Paths.arm) return@withContext false
            val fresh = System.currentTimeMillis() - Settings.galleryChecked < 7 * DAY_MS
            if (gallerydl.isFile && fresh) return@withContext true
            // Downloads queue up here, so they must not each wait for a server that does not answer.
            if (!gallerydl.isFile && System.currentTimeMillis() - galleryFailed < 5 * 60_000L) return@withContext false
            try {
                val latest = JSONObject(text("https://codeberg.org/api/v1/repos/mikf/gallery-dl/releases/latest")).getString("tag_name")
                if (!gallerydl.isFile || Settings.galleryVersion != latest) {
                    val base = "https://codeberg.org/mikf/gallery-dl/releases/download/$latest"
                    val name = if (Paths.windows) "gallery-dl.exe" else "gallery-dl.bin"
                    val sum = text("$base/SHA256SUMS").lines().first { it.trim().endsWith(" $name") }.trim().substringBefore(' ')
                    fetch("$base/$name", "사진 받기 도구(gallery-dl) 받는 중", status) {
                        val bytes = it.readBytes()
                        val got = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { b -> "%02x".format(b) }
                        check(got == sum) { "gallery-dl 파일이 원본과 다릅니다" }
                        install(bytes, gallerydl)
                    }
                    Settings.galleryVersion = latest
                }
                Settings.galleryChecked = System.currentTimeMillis()
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                System.err.println("gallery-dl: ${e.message}")
                // The one already here still works: ask again tomorrow and not at every download.
                if (gallerydl.isFile) Settings.galleryChecked = System.currentTimeMillis() - 6 * DAY_MS
                else galleryFailed = System.currentTimeMillis()
            }
            gallerydl.isFile
        }
    }

    private fun text(url: String): String {
        val c = open(url)
        try {
            check(c.responseCode == 200) { "HTTP ${c.responseCode}" }
            return c.inputStream.use { String(it.readAllBytes()) }
        } finally { c.disconnect() }
    }

    /** Gives up on a server that stays silent; java.net.http would wait for the body forever. */
    private fun open(url: String) = (URI(url).toURL().openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 30_000
        setRequestProperty("User-Agent", "Magpie")
    }

    fun version(): String? = runCatching {
        val p = ProcessBuilder(ytdlp.path, "--version").redirectErrorStream(true).start()
        p.inputStream.bufferedReader().readText().trim().also { p.waitFor() }
    }.getOrNull()

    /** Written beside the target and renamed, so a killed run never leaves half a program. */
    private fun install(bytes: ByteArray, target: File) {
        val tmp = File(target.path + ".new")
        tmp.writeBytes(bytes)
        tmp.setExecutable(true)
        Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    private fun onPath(name: String) = System.getenv("PATH").orEmpty().split(File.pathSeparatorChar)
        .any { File(it, name).canExecute() }

    private suspend fun fetch(url: String, label: String, status: (String, Float?) -> Unit, use: (InputStream) -> Unit) {
        status(label, null)
        val part = File(Paths.tools, url.substringAfterLast('/') + ".part")
        val c = open(url)
        if (c.responseCode != 200) throw IllegalStateException("$label 실패 (${c.responseCode})")
        val total = c.contentLengthLong
        var done = 0L
        c.inputStream.use { input ->
            part.outputStream().use { out ->
                val buf = ByteArray(1 shl 16)
                var shown = -1
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    done += n
                    if (total > 0 && (done * 100 / total).toInt() != shown) {
                        shown = (done * 100 / total).toInt()
                        status(label, done.toFloat() / total)
                    }
                }
            }
        }
        try {
            check(total < 0 || done == total) { "$label: 연결이 끊겼습니다" }
            status("$label (푸는 중)", null)
            part.inputStream().buffered().use(use)
        } finally {
            part.delete()
        }
    }

    /** Keeps only what is in bin/ (on Windows: the programs and their DLLs). */
    private fun unpackFfmpeg(input: InputStream) {
        val tmp = File(Paths.tools, "ffmpeg.tmp").apply { deleteRecursively(); mkdirs() }
        fun take(name: String, data: InputStream) {
            val base = name.substringAfterLast('/')
            val wanted = if (Paths.windows) base.endsWith(".exe") && base != "ffplay.exe" || base.endsWith(".dll") else base in setOf("ffmpeg", "ffprobe")
            if (name.substringBeforeLast('/').endsWith("bin") && wanted) {
                File(tmp, base).outputStream().use { data.copyTo(it) }
                File(tmp, base).setExecutable(true)
            }
        }
        if (Paths.windows) {
            ZipInputStream(input).use { zip ->
                generateSequence { zip.nextEntry }.filter { !it.isDirectory }.forEach { take(it.name, zip) }
            }
        } else {
            TarArchiveInputStream(XZInputStream(input)).use { tar ->
                generateSequence { tar.nextEntry }.filter { it.isFile }.forEach { take(it.name, tar) }
            }
        }
        check(File(tmp, "ffmpeg$exe").isFile) { "ffmpeg 압축 안에 실행 파일이 없습니다" }
        ffmpegDir.deleteRecursively()
        check(tmp.renameTo(ffmpegDir)) { "ffmpeg 폴더를 옮기지 못했습니다" }
    }
}
