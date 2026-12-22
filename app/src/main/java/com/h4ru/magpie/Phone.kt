package com.h4ru.magpie

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.media.ThumbnailUtils
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Size
import android.widget.MediaController
import android.widget.Toast
import android.widget.VideoView
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.edit
import com.h4ru.magpie.ui.Action
import com.h4ru.magpie.ui.Got
import com.h4ru.magpie.ui.Host
import com.h4ru.magpie.ui.Item
import com.h4ru.magpie.ui.Kept
import com.h4ru.magpie.ui.Library
import com.h4ru.magpie.ui.Listener
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.withContext

/**
 * Android. It belongs to the process and not to the screen, so closing or recreating the
 * activity does not stop anything; [KeepAliveService] keeps the process.
 */
class Phone private constructor(private val app: Context) : Host {
    override val scope = MainScope()
    private val settings = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val downloads = Downloads(app)
    private val sites = SiteEngine(app)
    val extractor = Extractor(app)
    val lib = Library(this)

    override fun get(key: String): String? = settings.all[key]?.toString() // some were kept as Boolean before 0.7
    override fun put(key: String, value: String) = settings.edit { putString(key, value) }
    override fun readHistory(): String? = settings.getString(HISTORY, null)
    override fun writeHistory(text: String) = settings.edit { putString(HISTORY, text) }

    override suspend fun download(item: Item, listener: Listener): Got {
        val tweet = TweetParser.tweetId(item.url)
        // Cutting and sound need ffmpeg, which works with yt-dlp only.
        return if (tweet != null && !item.sound && !item.want.cut && Extractor.works) tweet(item, tweet, listener) else site(item, listener)
    }

    private suspend fun tweet(item: Item, id: String, listener: Listener): Got {
        listener.state("사진·영상 찾는 중")
        val want = item.want
        val found = extractor.extract(id, want.height)
        val text = found.text.orEmpty().replace(Regex("https://t\\.co/\\w+"), "").trim()
        listOfNotNull(found.author?.let { "@$it" }, found.text?.replace('\n', ' ')).joinToString("  ").ifEmpty { null }?.let(listener::title)
        val info = Info("Twitter", id, text.lineSequence().first(), found.author.orEmpty(), TweetParser.date(id), text, "https://x.com/i/status/$id")
        val folder = info.folder(want.folders)
        val count = found.videos.size + found.photos.size
        fun name(i: Int) = info.fileName(downloads.name(id, found.author, i), want.naming)

        if (want.pick && count > 1 && item.files.isEmpty()) return picked(id, found, listener, want, info, ::name)
        // Files of a tweet are saved one after the other, always in the same order: go on after those from the last try.
        val files = item.files.filter { !it.made && it.kind != Kind.TEXT }.takeWhile(::exists).take(count).toMutableList()
        for (i in files.size until count) {
            listener.state(if (count == 1) "받는 중" else "받는 중 ${i + 1}/$count")
            val uri = found.videos.getOrNull(i)?.let { v -> downloads.save(name(i), folder, v) { listener.progress((i + it) / count) } }
                ?: downloads.savePhoto(name(i), folder, found.photos[i - found.videos.size])
            files += look(uri.toString())
            listener.kept(files.last())
        }
        if (want.text) files += texts(info, name(0), folder)
        return Got(files, false)
    }

    private suspend fun texts(info: Info, name: String, folder: String): Kept {
        val file = File(app.cacheDir, "about-${UUID.randomUUID()}.txt").apply { writeText(info.asText()) }
        try { return look(downloads.save(Ready(file, name.substringBeforeLast('.') + ".txt", folder)).toString()) } finally { file.delete() }
    }

    private suspend fun picked(id: String, found: ParseResult.Found, listener: Listener, want: Want, info: Info, name: (Int) -> String): Got {
        val dir = File(app.cacheDir, "pick/${UUID.randomUUID()}").apply { mkdirs() }
        try {
            val count = found.videos.size + found.photos.size
            val all = (0 until count).map { i ->
                listener.state("받는 중 ${i + 1}/$count")
                val url = found.videos.getOrNull(i)?.url ?: found.photos[i - found.videos.size]
                val file = File(dir, "${id}_%05d.".format(i + 1) + if (i < found.videos.size) "mp4" else downloads.photoType(url))
                downloads.fetch(url, file) { listener.progress((i + it) / count) }
                file
            }
            listener.progress(null)
            val chosen = listener.choose(all)
            listener.state("저장하는 중")
            val folder = info.folder(want.folders)
            val files = chosen.map { f -> look(downloads.save(Ready(f, name(all.indexOf(f)).substringBeforeLast('.') + "." + f.extension, folder)).toString()) }
            return Got(if (want.text) files + texts(info, name(0), folder) else files, false)
        } finally { dir.deleteRecursively() }
    }

    private suspend fun site(item: Item, listener: Listener): Got {
        val had = item.files.filter { !it.made }
        var got = emptyList<Kept>()
        val partial = sites.download(item.url, item.want, listener) { files ->
            // All or none, so that trying again does not save some of them twice.
            val all = mutableListOf<Kept>()
            val new = mutableListOf<Uri>()
            var saved = false
            try {
                files.forEach { r -> all += had.firstOrNull { downloads.same(Uri.parse(it.at), r.file) } ?: look(downloads.save(r).also { new += it }.toString()) }
                saved = true
            } finally { if (!saved) new.forEach(downloads::delete) }
            got = all
        }
        return Got(got, partial)
    }

    override suspend fun ask(url: String, options: List<String>): String = sites.ask(url, options)
    override suspend fun ffmpeg(args: List<String>, line: (String) -> Unit): Pair<Int, String> { sites.prepare(); return Ffmpeg.run(app, args, line) }
    override fun workDir() = File(app.cacheDir, "make/${UUID.randomUUID()}").apply { mkdirs() }

    override suspend fun <T> withPath(file: Kept, block: suspend (String) -> T): T {
        val dir = workDir()
        try {
            val copy = File(dir, "in." + file.name.substringAfterLast('.', "mp4"))
            withContext(Dispatchers.IO) { app.contentResolver.openInputStream(Uri.parse(file.at))!!.use { i -> copy.outputStream().use { i.copyTo(it, 256 * 1024) } } }
            return block(copy.path)
        } finally { dir.deleteRecursively() }
    }

    override suspend fun keep(item: Item, file: File, name: String): Kept = look(downloads.save(Ready(file, name, "")).toString())

    override fun look(at: String): Kept {
        val (name, bytes) = runCatching {
            app.contentResolver.query(Uri.parse(at), arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0).orEmpty() to it.getLong(1) else null
            }
        }.getOrNull() ?: ("" to 0L)
        val kind = if (name.isNotEmpty()) kindOf(name) else if ("/images/" in at) Kind.PHOTO else if ("/audio/" in at) Kind.SOUND else Kind.VIDEO
        return Kept(at, name, kind, bytes)
    }

    override fun exists(file: Kept) = downloads.exists(Uri.parse(file.at))
    override fun delete(file: Kept): Boolean { downloads.delete(Uri.parse(file.at)); return !exists(file) }
    override fun busy(on: Boolean) = if (on) KeepAliveService.start(app) else KeepAliveService.stop(app)

    override fun finished(item: Item) {
        if (item.error == null) say("${item.media.size}개를 저장했습니다" + if (item.partial) ". ${Library.PARTIAL}" else "") else say(item.error!!)
    }

    override fun say(text: String) = Toast.makeText(app, text, Toast.LENGTH_SHORT).show()

    private fun show(intent: Intent) = try { app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: ActivityNotFoundException) { say("열 수 있는 앱이 없습니다") }

    override fun open(file: Kept) = show(
        Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(file.at), Downloads.mime(file.name) ?: app.contentResolver.getType(Uri.parse(file.at)) ?: "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
    )

    // Through the chooser: the app that opens the link by itself is often the one it was shared from, or this one.
    override fun browse(url: String) = show(Intent(Intent.ACTION_VIEW, Uri.parse(url)))

    override fun copy(text: String) = app.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, text))
    override fun paste(): String? = app.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(app)?.toString()

    fun share(files: List<Kept>) {
        val uris = files.map { Uri.parse(it.at) }
        val types = files.map { (Downloads.mime(it.name) ?: "video/mp4").substringBefore('/') }.distinct()
        val send = (if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
            else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris)))
            .setType(if (types.size == 1) types[0] + "/*" else "*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // The receiving app may only read what is in the clip.
        send.clipData = ClipData.newRawUri(null, uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
        show(Intent.createChooser(send, null))
    }

    override suspend fun picture(file: Kept, size: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        val uri = Uri.parse(file.at)
        runCatching {
            if (size == 0) ImageDecoder.decodeBitmap(ImageDecoder.createSource(app.contentResolver, uri)) { d, info, _ ->
                val longest = maxOf(info.size.width, info.size.height)
                if (longest > 3000) d.setTargetSize(info.size.width * 3000 / longest, info.size.height * 3000 / longest)
            } else app.contentResolver.loadThumbnail(uri, Size(size, size), null)
        }.getOrNull()?.asImageBitmap()
    }

    override suspend fun picture(file: File, size: Int): ImageBitmap? = withContext(Dispatchers.IO) { thumbnail(file, size)?.asImageBitmap() }

    private fun thumbnail(file: File, size: Int): Bitmap? = runCatching {
        when (kindOf(file.name)) {
            Kind.PHOTO -> if (size == 0) BitmapFactory.decodeFile(file.path) else ThumbnailUtils.createImageThumbnail(file, Size(size, size), null)
            Kind.VIDEO -> ThumbnailUtils.createVideoThumbnail(file, Size(size, size), null)
            Kind.SOUND -> ThumbnailUtils.createAudioThumbnail(file, Size(size, size), null)
            Kind.TEXT -> null
        }
    }.getOrNull()

    @Composable override fun Player(file: Kept, modifier: Modifier) = AndroidView({ context ->
        VideoView(context).apply {
            setMediaController(MediaController(context).also { it.setAnchorView(this) })
            setVideoURI(Uri.parse(file.at))
            setOnErrorListener { _, _, _ -> say("이 기기에서 재생할 수 없는 형식입니다"); true }
            setOnPreparedListener { start() }
        }
    }, modifier, onRelease = { it.stopPlayback() })

    override fun actions(item: Item) = listOf(Action("공유") { share(item.files.filter(::exists)) })

    companion object {
        private const val HISTORY = "history"
        private var instance: Phone? = null

        /** Main thread only. */
        fun get(context: Context): Phone = instance ?: Phone(context.applicationContext).also { it.lib.restore(); instance = it }
    }
}
