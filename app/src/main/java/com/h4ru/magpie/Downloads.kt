package com.h4ru.magpie

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.system.ErrnoException
import android.system.OsConstants
import android.webkit.CookieManager
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** For what is being downloaded, chosen or converted. Not the cache: when space runs out Android empties that at any moment. */
val Context.work get() = File(noBackupFilesDir, "work")

/** Where a file goes: a folder below the save folder, or [hidden] in the app. */
class Place(val folder: String, val hidden: Boolean)

/**
 * Saves into Movies/Magpie, photos into Pictures/Magpie. Android's DownloadManager is not used: X's video host sends
 * no ETag, and without one DownloadManager gives up (error 1008) at the first interruption.
 */
class Downloads(private val context: Context) {
    private val resolver = context.contentResolver
    private val private = File(context.filesDir, "private")

    /** The folder the user chose to save into, null for Android's own. */
    var tree: Uri? = null

    fun name(tweetId: String, author: String?, index: Int): String =
        listOf(author ?: "x", tweetId, "${index + 1}").joinToString("_").replace(Regex("[^A-Za-z0-9_-]"), "_") + ".mp4"

    suspend fun savePhoto(name: String, place: Place, url: String, rate: Int): Uri {
        val type = photoType(url)
        return store(name.removeSuffix(".mp4") + ".$type", if (type == "jpg") "image/jpeg" else "image/$type", place) { fetch(url, it, rate) {} }
    }

    fun photoType(url: String) = url.substringAfter("format=", "jpg").substringBefore('&')

    /** Into a file of the app. Goes on with what an earlier try left there. [rate]: see [Want.rate]. */
    suspend fun fetch(url: String, to: File, rate: Int, onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        if (to.isFile) return@withContext
        val part = File(to.path + ".part")
        FileOutputStream(part, true).use { fetch(url, it, rate, onProgress) }
        if (!part.renameTo(to)) throw IOException(to.name)
    }

    suspend fun save(ready: Ready, hidden: Boolean): Uri =
        store(ready.name, mime(ready.name) ?: "application/octet-stream", Place(ready.folder, hidden)) { out -> ready.file.inputStream().use { it.copyTo(out, 256 * 1024) } }

    /** Whether [uri] was saved from the same bytes. */
    suspend fun same(uri: Uri, file: File): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            resolver.openFileDescriptor(uri, "r")?.use { it.statSize } == file.length() &&
                resolver.openInputStream(uri)?.use(Updates::sha256) == Updates.sha256(file)
        }.getOrDefault(false)
    }

    fun exists(uri: Uri): Boolean = runCatching { resolver.openFileDescriptor(uri, "r")?.use { true } }.getOrNull() ?: false

    fun delete(uri: Uri) { runCatching { if (DocumentsContract.isDocumentUri(context, uri)) DocumentsContract.deleteDocument(resolver, uri) else resolver.delete(uri, null, null) } }

    /** The file behind the address of a private one. */
    fun hidden(at: String): File? = if (at.startsWith("content://com.h4ru.magpie.files/")) File(private, Uri.parse(at).lastPathSegment.orEmpty()) else null

    suspend fun hash(uri: Uri): String? = withContext(Dispatchers.IO) { runCatching { resolver.openInputStream(uri)?.use(Updates::sha256) }.getOrNull() }

    private val saving = mutableSetOf<String>()

    /**
     * Android gives two unfinished files of one name that start in the same second the same place, so
     * the second would overwrite the first. Names in use here are therefore numbered.
     */
    private suspend fun store(name: String, mime: String, place: Place, write: suspend (FileOutputStream) -> Unit): Uri {
        val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        val free = synchronized(saving) {
            generateSequence(1) { it + 1 }.map { if (it == 1) name else "${name.substring(0, dot)}_$it${name.substring(dot)}" }.first(saving::add)
        }
        try { return write(free, mime, place, write) } catch (e: IOException) { throw e.full() ?: e } finally { synchronized(saving) { saving -= free } }
    }

    private fun IOException.full() = if ((cause as? ErrnoException)?.errno == OsConstants.ENOSPC) SaveException("남은 공간이 부족합니다") else null

    private suspend fun write(name: String, mime: String, place: Place, write: suspend (FileOutputStream) -> Unit): Uri = withContext(Dispatchers.IO) {
        if (place.hidden) return@withContext inPrivate(name, write)
        tree?.let { return@withContext inTree(it, name, mime, place.folder, write) }
        val sub = place.folder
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

    /** In the app's own storage, which no gallery and no other app sees. It goes when the app is uninstalled. */
    private suspend fun inPrivate(name: String, write: suspend (FileOutputStream) -> Unit): Uri {
        private.mkdirs()
        val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        val to = synchronized(saving) {
            generateSequence(1) { it + 1 }.map { File(private, if (it == 1) name else "${name.substring(0, dot)} ($it)${name.substring(dot)}") }.first(File::createNewFile)
        }
        var saved = false
        try { FileOutputStream(to).use { write(it) }; saved = true } finally { if (!saved) to.delete() }
        return FileProvider.getUriForFile(context, "com.h4ru.magpie.files", to)
    }

    private suspend fun inTree(tree: Uri, name: String, mime: String, sub: String, write: suspend (FileOutputStream) -> Unit): Uri {
        val uri = try {
            var dir = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            synchronized(saving) {
                for (part in sub.split('/').filter { it.isNotEmpty() }) {
                    dir = children(tree, dir).firstOrNull { it.name == part && it.folder }?.at
                        ?: DocumentsContract.createDocument(resolver, dir, DocumentsContract.Document.MIME_TYPE_DIR, part) ?: throw IOException(part)
                }
            }
            DocumentsContract.createDocument(resolver, dir, mime, name) ?: throw IOException(name)
        } catch (e: Exception) { throw SaveException("고른 저장 폴더에 쓸 수 없습니다. 설정에서 폴더를 다시 골라 주세요") }
        var saved = false
        try {
            resolver.openFileDescriptor(uri, "rw")!!.use { fd -> FileOutputStream(fd.fileDescriptor).use { write(it) } }
            saved = true
            return uri
        } finally { if (!saved) delete(uri) }
    }

    /** Writes [text] as [name] into [tree] and removes all but the newest [most] of the files that [mine] fits. */
    suspend fun backup(tree: Uri, name: String, text: String, mine: Regex, most: Int): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val dir = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            val to = children(tree, dir).firstOrNull { it.name == name }?.at ?: DocumentsContract.createDocument(resolver, dir, "application/json", name) ?: throw IOException(name)
            resolver.openOutputStream(to, "wt")!!.use { it.write(text.toByteArray()) }
            children(tree, dir).filter { !it.folder && mine.matches(it.name) }.sortedByDescending { it.name }.drop(most).forEach { delete(it.at) }
        }.onFailure { android.util.Log.w("Magpie", "backup: $it") }.isSuccess
    }

    /** A file, or a folder in [tree]. */
    class Found(val at: Uri, val name: String, val folder: Boolean, val bytes: Long, val time: Long)

    /** All that was saved, private files too, the newest first. */
    suspend fun all(): List<Found> = withContext(Dispatchers.IO) {
        fun media(collection: Uri, folder: String): List<Found> = runCatching {
            resolver.query(collection, arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_ADDED), "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?", arrayOf("$folder/Magpie/%"), null)?.use { c ->
                generateSequence { if (c.moveToNext()) Found(ContentUris.withAppendedId(collection, c.getLong(0)), c.getString(1).orEmpty(), false, c.getLong(2), c.getLong(3) * 1000) else null }.toList()
            }
        }.getOrNull().orEmpty()
        fun inside(tree: Uri, dir: Uri, deep: Int): List<Found> = children(tree, dir).flatMap { if (!it.folder) listOf(it) else if (deep > 0) inside(tree, it.at, deep - 1) else emptyList() }
        val volume = MediaStore.VOLUME_EXTERNAL_PRIMARY
        val all = media(MediaStore.Video.Media.getContentUri(volume), Environment.DIRECTORY_MOVIES) + media(MediaStore.Images.Media.getContentUri(volume), Environment.DIRECTORY_PICTURES) +
            media(MediaStore.Audio.Media.getContentUri(volume), Environment.DIRECTORY_MUSIC) +
            tree?.let { t -> runCatching { inside(t, DocumentsContract.buildDocumentUriUsingTree(t, DocumentsContract.getTreeDocumentId(t)), 2) }.getOrNull() }.orEmpty() +
            private.listFiles().orEmpty().filter { it.name !in saving }.map { Found(FileProvider.getUriForFile(context, "com.h4ru.magpie.files", it), it.name, false, it.length(), it.lastModified()) }
        // The chosen folder may be one of the others, or in it.
        all.sortedByDescending { it.time }.groupBy { id(it.at) }.values.map { same -> same.firstOrNull { it.at.authority == MediaStore.AUTHORITY } ?: same[0] }
    }

    /** What file [uri] leads to: Android's own number of it, which is the same however it is addressed, or else what is known. */
    fun id(uri: Uri): String {
        val media = if (uri.authority == MediaStore.AUTHORITY) uri else if (!DocumentsContract.isDocumentUri(context, uri)) return "$uri"
            else runCatching { MediaStore.getMediaUri(context, uri) }.getOrNull() ?: return "document:${uri.authority}:${DocumentsContract.getDocumentId(uri)}"
        return "media:${media.lastPathSegment}"
    }

    /** False when they are one file, or when that cannot be told: a document without a number may be any of those with one. */
    fun apart(a: Uri, b: Uri): Boolean {
        val (x, y) = id(a) to id(b)
        return x != y && (hidden("$a") != null || hidden("$b") != null || x.substringBeforeLast(':', "") == y.substringBeforeLast(':', ""))
    }

    private fun children(tree: Uri, dir: Uri): List<Found> {
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED)
        return resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(dir)), columns, null, null, null)?.use { c ->
            generateSequence { if (c.moveToNext()) Found(DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)), c.getString(1).orEmpty(), c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR, if (c.isNull(3)) 0 else c.getLong(3), if (c.isNull(4)) 0 else c.getLong(4)) else null }.toList()
        }.orEmpty()
    }

    private suspend fun fetch(url: String, out: FileOutputStream, rate: Int, onProgress: (Float) -> Unit) {
        var done = out.channel.size()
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
                    if (code == 416 && done > 0) { done = 0; out.channel.truncate(0); throw IOException("HTTP 416") } // what is here is not a part of it
                    if (code in 400..499 && code != 408 && code != 429) throw ExtractException("서버가 거절했습니다 ($code)")
                    when (code) {
                        206 -> c.getHeaderField("Content-Range")?.substringAfterLast('/')?.toLongOrNull()?.let { total = it }
                        200 -> { done = 0; out.channel.truncate(0); total = c.contentLengthLong }
                        else -> throw IOException("HTTP $code")
                    }
                    out.channel.position(done)
                    val buffer = ByteArray(64 * 1024)
                    val from = done
                    val began = System.nanoTime()
                    c.inputStream.use { input ->
                        while (true) {
                            kotlin.coroutines.coroutineContext.ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            // Not the network's fault: trying again would not help.
                            try { out.write(buffer, 0, n) } catch (e: IOException) {
                                throw e.full() ?: SaveException("파일을 저장하지 못했습니다: ${e.message}")
                            }
                            done += n
                            if (total > 0) onProgress(done.toFloat() / total)
                            Pace.rest(done - from, (System.nanoTime() - began) / 1_000_000, rate).let { if (it > 0) delay(it) }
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
