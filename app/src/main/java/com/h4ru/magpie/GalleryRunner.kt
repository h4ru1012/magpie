package com.h4ru.magpie

import android.content.Context
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Runs gallery-dl with the Python that comes with yt-dlp. It is plain Python, so its
 * packages are fetched from PyPI (checked against the listed SHA-256) when first needed.
 */
class GalleryRunner(private val app: Context) {
    private val prefs = app.getSharedPreferences("gallery", Context.MODE_PRIVATE)
    private val packages = File(app.noBackupFilesDir, "gallery-dl")
    private val python = File(app.noBackupFilesDir, "youtubedl-android/packages/python/usr")

    private val setup = Mutex()
    private var running = 0
    private var failed = 0L

    /** Returns the exit code and all output. The caller has prepared yt-dlp, which unpacks Python. */
    suspend fun run(arguments: List<String>, line: (String) -> Unit): Pair<Int, String> {
        // One at a time, and never replacing the packages another run is using.
        setup.withLock {
            if (running == 0) runInterruptible(Dispatchers.IO) { prepare() }
            running++
        }
        try { return start(arguments, line) } finally { withContext(NonCancellable) { setup.withLock { running-- } } }
    }

    private suspend fun start(arguments: List<String>, line: (String) -> Unit): Pair<Int, String> {
        val p = ProcessBuilder(listOf(File(app.applicationInfo.nativeLibraryDir, "libpython.so").path, "-m", "gallery_dl") + arguments)
            .redirectErrorStream(true).directory(app.cacheDir).apply {
                environment().putAll(mapOf(
                    "LD_LIBRARY_PATH" to File(python, "lib").path,
                    "PYTHONHOME" to python.path,
                    "PYTHONPATH" to packages.path,
                    "PYTHONUTF8" to "1",
                    "SSL_CERT_FILE" to File(python, "etc/tls/cert.pem").path,
                    "HOME" to packages.path,
                    "TMPDIR" to app.cacheDir.path,
                ))
            }.start()
        val out = StringBuilder()
        try {
            // Cancelling closes nothing by itself; ending the process ends the read.
            val code = runInterruptible(Dispatchers.IO) {
                val reader = p.inputStream.bufferedReader()
                while (true) {
                    if (!reader.ready() && p.isAlive) { Thread.sleep(50); continue }
                    val l = reader.readLine() ?: break
                    if (!l.startsWith(Ytdlp.INFO)) out.appendLine(l) // the words of a post are no message
                    line(l)
                }
                p.waitFor()
            }
            return code to out.toString()
        } finally {
            p.destroy()
        }
    }

    private fun prepare() {
        val now = System.currentTimeMillis()
        val there = File(packages, "gallery_dl").isDirectory
        if (there && now - prefs.getLong("checked", 0) < 7 * 86_400_000L) return
        // Downloads queue up here, so they must not each wait for a server that does not answer.
        if (!there && now - failed < 5 * 60_000L) throw ExtractException("사진 받기 도구를 준비하지 못했습니다. 몇 분 뒤 다시 시도해 주세요")
        try {
            packages.mkdirs()
            for (name in PACKAGES) {
                val info = JSONObject(String(get("https://pypi.org/pypi/$name/json")))
                val version = info.getJSONObject("info").getString("version")
                if (there && prefs.getString(name, null) == version) continue
                val urls = info.getJSONArray("urls")
                val wheel = (0 until urls.length()).map { urls.getJSONObject(it) }.first { it.getString("filename").endsWith("-none-any.whl") }
                val file = File(app.cacheDir, "$name.whl")
                file.writeBytes(get(wheel.getString("url")))
                try {
                    if (Updates.sha256(file) != wheel.getJSONObject("digests").getString("sha256")) throw IOException("$name 파일이 원본과 다릅니다")
                    unpack(file)
                } finally { file.delete() }
                prefs.edit().putString(name, version).apply()
            }
            prefs.edit().putLong("checked", now).apply()
        } catch (e: IOException) {
            // The one already here still works: ask again tomorrow.
            if (there) prefs.edit().putLong("checked", now - 6 * 86_400_000L).apply() else failed = System.currentTimeMillis()
            if (!there) throw ExtractException("사진 받기 도구를 준비하지 못했습니다 (${e.message})")
        }
    }

    /** Beside the old one first: a full disk must not leave half a package. */
    private fun unpack(wheel: File) {
        val fresh = File(app.noBackupFilesDir, "gallery-dl.new")
        try {
            fresh.deleteRecursively()
            extract(wheel, fresh)
            for (f in fresh.listFiles().orEmpty()) {
                val to = File(packages, f.name)
                to.deleteRecursively() // files of an older version must not stay behind
                // Not an IOException, after which the old packages would count as whole: the next run tries again.
                if (!f.renameTo(to)) throw ExtractException("사진 받기 도구를 준비하지 못했습니다. 다시 시도해 주세요")
            }
        } finally { fresh.deleteRecursively() }
    }

    private fun extract(wheel: File, into: File) {
        ZipInputStream(wheel.inputStream().buffered()).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                val out = File(into, e.name)
                if (!out.canonicalPath.startsWith(into.canonicalPath + "/")) throw IOException("이상한 압축 파일")
                if (e.isDirectory) { out.mkdirs(); continue }
                out.parentFile!!.mkdirs()
                out.outputStream().use { zip.copyTo(it) }
            }
        }
    }

    private fun get(url: String): ByteArray {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        try {
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            return c.inputStream.use { it.readBytes() }
        } finally { c.disconnect() }
    }

    private companion object { val PACKAGES = listOf("charset-normalizer", "certifi", "idna", "urllib3", "requests", "gallery-dl") }
}
