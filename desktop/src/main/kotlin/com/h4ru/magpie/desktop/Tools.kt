package com.h4ru.magpie.desktop

import java.io.File
import java.io.InputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.tukaani.xz.XZInputStream

/**
 * yt-dlp and ffmpeg, fetched from their official GitHub releases on first use and
 * kept in the app's data folder. yt-dlp updates itself once a day.
 */
object Tools {
    private val lock = Mutex()
    private val http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build()
    private const val DAY_MS = 86_400_000L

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
            if (!quickjs.isFile) {
                // Without it yt-dlp still works, but YouTube may offer fewer formats.
                runCatching {
                    fetch(quickjsUrl, "유튜브용 도구(QuickJS) 받는 중", status) {
                        val bytes = it.readBytes()
                        val sum = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { b -> "%02x".format(b) }
                        check(sum == quickjsSum) { "QuickJS 파일이 원본과 다릅니다" }
                        install(bytes, quickjs)
                    }
                }.onFailure { System.err.println("QuickJS: ${it.message}") }
            }
            if (System.currentTimeMillis() - Settings.updated > DAY_MS) {
                status("받기 엔진 업데이트 확인 중", null)
                // Sites change weekly; yt-dlp's official releases follow them.
                runCatching {
                    val p = ProcessBuilder(ytdlp.path, "-U").redirectErrorStream(true).start()
                    p.inputStream.readAllBytes()
                    if (p.waitFor() == 0) Settings.updated = System.currentTimeMillis()
                }
            }
            status("", null)
        }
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

    private fun fetch(url: String, label: String, status: (String, Float?) -> Unit, use: (InputStream) -> Unit) {
        status(label, null)
        val part = File(Paths.tools, "download.part")
        val res = http.send(HttpRequest.newBuilder(URI(url)).build(), HttpResponse.BodyHandlers.ofInputStream())
        if (res.statusCode() != 200) throw IllegalStateException("$label 실패 (${res.statusCode()})")
        val total = res.headers().firstValueAsLong("content-length").orElse(-1)
        res.body().use { input ->
            part.outputStream().use { out ->
                val buf = ByteArray(1 shl 16)
                var done = 0L
                var shown = -1
                while (true) {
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
