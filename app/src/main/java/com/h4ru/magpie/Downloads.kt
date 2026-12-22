package com.h4ru.magpie

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.webkit.CookieManager
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Saves into Movies/Magpie, photos into Pictures/Magpie. Android's DownloadManager is not used: X's video host sends
 * no ETag, and without one DownloadManager gives up (error 1008) at the first interruption.
 */
class Downloads(context: Context) {
    private val resolver = context.contentResolver

    fun name(tweetId: String, author: String?, index: Int): String =
        listOf(author ?: "x", tweetId, "${index + 1}").joinToString("_").replace(Regex("[^A-Za-z0-9_-]"), "_") + ".mp4"

    suspend fun save(name: String, folder: String, video: Video, onProgress: (Float) -> Unit): Uri =
        store(name, "video/mp4", folder) { fetch(video.url, it, onProgress) }

    suspend fun savePhoto(name: String, folder: String, url: String): Uri {
        val type = photoType(url)
        return store(name.removeSuffix(".mp4") + ".$type", if (type == "jpg") "image/jpeg" else "image/$type", folder) { fetch(url, it) {} }
    }

    fun photoType(url: String) = url.substringAfter("format=", "jpg").substringBefore('&')

    /** Into a file of the app, to be looked at before it is saved. */
    suspend fun fetch(url: String, to: File, onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) { FileOutputStream(to).use { fetch(url, it, onProgress) } }

    suspend fun save(ready: Ready): Uri =
        store(ready.name, mime(ready.name) ?: "application/octet-stream", ready.folder) { out -> ready.file.inputStream().use { it.copyTo(out, 256 * 1024) } }

    /** Whether [uri] was saved from the same bytes. */
    suspend fun same(uri: Uri, file: File): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            resolver.openFileDescriptor(uri, "r")?.use { it.statSize } == file.length() &&
                resolver.openInputStream(uri)?.use(Updates::sha256) == Updates.sha256(file)
        }.getOrDefault(false)
    }

    fun exists(uri: Uri): Boolean = runCatching { resolver.openFileDescriptor(uri, "r")?.use { true } }.getOrNull() ?: false

    fun delete(uri: Uri) { runCatching { resolver.delete(uri, null, null) } }

    private val saving = mutableSetOf<String>()

    /**
     * Android gives two unfinished files of one name that start in the same second the same place, so
     * the second would overwrite the first. Names in use here are therefore numbered.
     */
    private suspend fun store(name: String, mime: String, folder: String, write: suspend (FileOutputStream) -> Unit): Uri {
        val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        val free = synchronized(saving) {
            generateSequence(1) { it + 1 }.map { if (it == 1) name else "${name.substring(0, dot)}_$it${name.substring(dot)}" }.first(saving::add)
        }
        try { return write(free, mime, folder, write) } finally { synchronized(saving) { saving -= free } }
    }

    private suspend fun write(name: String, mime: String, sub: String, write: suspend (FileOutputStream) -> Unit): Uri = withContext(Dispatchers.IO) {
        val volume = MediaStore.VOLUME_EXTERNAL_PRIMARY
        val (folder, collection) = when (mime.substringBefore('/')) {
            "audio" -> Environment.DIRECTORY_MUSIC to MediaStore.Audio.Media.getContentUri(volume)
            "image" -> Environment.DIRECTORY_PICTURES to MediaStore.Images.Media.getContentUri(volume)
            "text" -> Environment.DIRECTORY_DOCUMENTS to MediaStore.Files.getContentUri(volume)
            else -> Environment.DIRECTORY_MOVIES to MediaStore.Video.Media.getContentUri(volume)
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/Magpie" + if (sub.isEmpty()) "" else "/$sub")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: throw IOException("저장 공간에 파일을 만들 수 없습니다")
        var saved = false
        try {
            resolver.openFileDescriptor(uri, "rw")!!.use { fd -> FileOutputStream(fd.fileDescriptor).use { write(it) } }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            saved = true
            uri
        } finally {
            if (!saved) resolver.delete(uri, null, null)
        }
    }

    private suspend fun fetch(url: String, out: FileOutputStream, onProgress: (Float) -> Unit) {
        var done = 0L
        var total = -1L
        var failures = 0
        while (total < 0 || done < total) {
            val before = done
            try {
                val c = URL(url).openConnection() as HttpURLConnection
                try {
                    c.connectTimeout = 15_000
                    c.readTimeout = 20_000
                    c.setRequestProperty("Accept-Encoding", "identity")
                    // Only cookies X itself set for the video host, if any.
                    CookieManager.getInstance().getCookie(url)?.let { c.setRequestProperty("Cookie", it) }
                    if (done > 0) c.setRequestProperty("Range", "bytes=$done-")
                    val code = c.responseCode
                    if (code in 400..499 && code != 408 && code != 429) throw ExtractException("서버가 거절했습니다 ($code)")
                    when (code) {
                        206 -> Unit
                        200 -> { done = 0; out.channel.truncate(0); total = c.contentLengthLong }
                        else -> throw IOException("HTTP $code")
                    }
                    out.channel.position(done)
                    val buffer = ByteArray(64 * 1024)
                    c.inputStream.use { input ->
                        while (true) {
                            kotlin.coroutines.coroutineContext.ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                            done += n
                            if (total > 0) onProgress(done.toFloat() / total)
                        }
                    }
                    if (total < 0) total = done // The server did not say; end of stream is the end.
                } finally {
                    c.disconnect()
                }
                if (done < total) throw IOException("연결이 끊겼습니다")
            } catch (e: IOException) {
                failures = if (done > before) 1 else failures + 1
                if (failures > MAX_FAILURES) throw IOException("네트워크가 끊겨 받지 못했습니다", e)
                delay(failures * 2_000L)
            }
        }
    }

    companion object {
        private const val MAX_FAILURES = 6

        /** Null for what is neither picture, sound, film nor text. */
        fun mime(name: String): String? = when (val ext = name.substringAfterLast('.', "").lowercase()) {
            "mkv" -> "video/x-matroska"
            "opus" -> "audio/ogg"
            "m4a" -> "audio/mp4"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
        }?.takeIf { m -> listOf("video/", "audio/", "image/", "text/plain").any(m::startsWith) }
    }
}
