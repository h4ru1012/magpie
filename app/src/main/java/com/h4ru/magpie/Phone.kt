package com.h4ru.magpie

import android.os.BatteryManager
import android.media.MediaPlayer
import com.h4ru.magpie.ui.Playback
import com.h4ru.magpie.ui.Start
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.media.ThumbnailUtils
import android.media.MediaMetadataRetriever
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Size
import android.widget.MediaController
import android.widget.Toast
import android.widget.VideoView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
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
    /** The screen, while there is one. */
    var screen: MainActivity? = null

    /** How many of the app's own pages are shown. While one gives way to another it is never 0. */
    private var pages = 0
    fun shown() { pages++ }
    fun gone() { if (--pages == 0) screen?.leave() }

    /** The folder the user chose, as Android's address of it. */
    var tree by mutableStateOf(settings.getString(TREE, null)?.let(Uri::parse))
        private set

    fun chooseTree(uri: Uri?) {
        uri?.let { app.contentResolver.takePersistableUriPermission(it, READ_WRITE) }
        // Files in a folder used before can be opened only as long as that folder is allowed.
        val used = lib.items.flatMap { it.files }.map { it.at }
        for (p in app.contentResolver.persistedUriPermissions) if (p.uri != uri && p.uri != backupTree && used.none { it.startsWith("${p.uri}/") }) runCatching { app.contentResolver.releasePersistableUriPermission(p.uri, READ_WRITE) }
        tree = uri
        downloads.tree = uri
        settings.edit { putString(TREE, uri?.toString()) }
    }

    init { downloads.tree = tree }

    private var backupTree by mutableStateOf(settings.getString(BACKUPS, null)?.let(Uri::parse))
    override val backupFolder: String? get() = backupTree?.let { it.lastPathSegment?.substringAfterLast(':')?.ifEmpty { null } ?: "고른 폴더" }
    override fun chooseBackup() { screen?.chooseBackup() }
    override fun endBackup() {
        val old = backupTree ?: return
        backupTree = null
        settings.edit { remove(BACKUPS) }
        if (old != tree && lib.items.none { i -> i.files.any { it.at.startsWith("$old/") } }) runCatching { app.contentResolver.releasePersistableUriPermission(old, READ_WRITE) }
    }

    fun backupTo(uri: Uri) {
        app.contentResolver.takePersistableUriPermission(uri, READ_WRITE)
        if (uri != backupTree) endBackup()
        backupTree = uri
        settings.edit { putString(BACKUPS, "$uri") }
        lib.backupNow()
    }

    override suspend fun writeBackup(name: String, text: String): Boolean = backupTree?.let { downloads.backup(it, name, text, Library.BACKUP, Library.BACKUPS) } ?: false

    /** Whether it is plugged in: a phone that spares its battery stops charging before it is full. */
    override fun charging(): Boolean = (app.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
    override fun waiting() = WatchJob.later(app, lib.prefs.start == Start.NIGHT, lib.prefs.wifi)
    override suspend fun about() = "까치 ${Updater.version(app)} · Android ${Build.VERSION.RELEASE} · yt-dlp ${sites.version() ?: "준비 전"}"

    /** From the notification: what can go on later does, and a recording is saved as far as it is. */
    fun pauseAll() = lib.items.filter { it.running && !it.asleep && it.choice == null }.forEach { i -> i.stop?.invoke() ?: lib.pause(i) }

    override fun get(key: String): String? = settings.all[key]?.toString() // some were kept as Boolean before 0.7
    override fun put(key: String, value: String) = settings.edit { putString(key, value) }
    override fun readHistory(): String? = settings.getString(HISTORY, null)
    override fun writeHistory(text: String) = settings.edit { putString(HISTORY, text) }

    private val network = app.getSystemService(ConnectivityManager::class.java)

    /** Whether the network now costs nothing. */
    private fun free(): Boolean = network.activeNetwork != null && !network.isActiveNetworkMetered

    /** Returns when the Wi-Fi is really gone: from one access point to the next there is none for a moment. Without any network nothing is paid, so that may last longer. */
    private suspend fun untilLost() {
        var gone = 0
        while (gone < 15) {
            delay(2000)
            gone = if (!lib.prefs.wifi || free()) 0 else gone + if (network.activeNetwork == null) 1 else 5
        }
    }

    override suspend fun download(item: Item, listener: Listener): Got {
        while (true) {
            while (lib.prefs.wifi && !free()) { listener.progress(null); listener.state("와이파이를 기다리는 중"); delay(3000) }
            var lost = false
            var stop: (() -> Unit)? = null
            val ears = object : Listener by listener { override fun recording(stop: (() -> Unit)?) { stopping(stop); listener.recording(stop) }; private fun stopping(s: (() -> Unit)?) { stop = s } }
            try {
                return coroutineScope {
                    val watch = launch {
                        untilLost()
                        // What was recorded cannot be had again.
                        stop?.let { it(); return@launch }
                        lost = true
                        this@coroutineScope.cancel("와이파이가 끊겼습니다")
                    }
                    get(item, ears).also { watch.cancel() }
                }
            } catch (e: CancellationException) { currentCoroutineContext().ensureActive(); if (!lost) throw e } // else wait for the next one
        }
    }

    private suspend fun get(item: Item, listener: Listener): Got {
        val tweet = TweetParser.tweetId(item.url)
        // Cutting and sound need ffmpeg, which works with yt-dlp only.
        return if (tweet != null && !item.sound && !item.want.cut && Extractor.works) tweet(item, tweet, listener) else site(item, listener)
    }

    private suspend fun tweet(item: Item, id: String, listener: Listener): Got {
        listener.state("사진·영상 찾는 중")
        val want = item.want
        if (Session.loggedIn()) delay(Pace.wait(System.currentTimeMillis()))
        val found = extractor.extract(id, want.height)
        listOfNotNull(found.author?.let { "@$it" }, found.text?.replace('\n', ' ')).joinToString("  ").ifEmpty { null }?.let(listener::title)
        val info = TweetParser.about(found, id).also(listener::about)
        val folder = info.folder(want.folders)
        val place = Place(folder, want.hidden)
        val count = found.videos.size + found.photos.size
        fun name(i: Int) = info.fileName(downloads.name(id, found.author, i), want.naming, i + 1)

        if (want.pick && count > 1 && item.files.isEmpty()) return picked(id, found, listener, want, info, folder(item), ::name)
        // Files of a tweet are saved one after the other, always in the same order: go on after those from the last try.
        val files = item.files.filter { !it.made && it.kind != Kind.TEXT }.takeWhile(::exists).take(count).toMutableList()
        for (i in files.size until count) {
            listener.state(if (count == 1) "받는 중" else "받는 중 ${i + 1}/$count")
            val uri = found.videos.getOrNull(i)?.let { v ->
                // By way of a file here, which the next try can go on with.
                val file = File(folder(item), "$i.mp4")
                downloads.fetch(v.url, file, want.rate) { listener.progress((i + it) / count) }
                downloads.save(Ready(file, name(i), folder), want.hidden).also { file.delete() }
            }
                ?: downloads.savePhoto(name(i), place, found.photos[i - found.videos.size], want.rate)
            files += look(uri.toString())
            listener.kept(files.last())
        }
        files += covers(found, want, place, ::name)
        if (want.text) files += texts(info, name(0), folder, want.hidden)
        return Got(files, false)
    }

    /** The post does not fail over these. */
    private suspend fun covers(found: ParseResult.Found, want: Want, place: Place, name: (Int) -> String): List<Kept> = if (!want.cover) emptyList() else found.videos.mapIndexedNotNull { i, v ->
        val thumb = v.thumb ?: return@mapIndexedNotNull null
        listOf(thumb.substringBefore('?') + "?name=orig", thumb).firstNotNullOfOrNull { u ->
            try { look(downloads.savePhoto(name(i).substringBeforeLast('.') + "_표지", place, u, want.rate).toString()) } catch (_: java.io.IOException) { null } catch (e: ExtractException) { if (e is SaveException) throw e; null }
        }
    }

    private suspend fun texts(info: Info, name: String, folder: String, hidden: Boolean): Kept {
        val file = File(app.cacheDir, "about-${UUID.randomUUID()}.txt").apply { writeText(info.asText()) }
        try { return look(downloads.save(Ready(file, name.substringBeforeLast('.') + ".txt", folder), hidden).toString()) } finally { file.delete() }
    }

    private suspend fun picked(id: String, found: ParseResult.Found, listener: Listener, want: Want, info: Info, dir: File, name: (Int) -> String): Got {
        val count = found.videos.size + found.photos.size
        val all = (0 until count).map { i ->
            listener.state("받는 중 ${i + 1}/$count")
            val url = found.videos.getOrNull(i)?.url ?: found.photos[i - found.videos.size]
            val file = File(dir, "${id}_%05d.".format(i + 1) + if (i < found.videos.size) "mp4" else downloads.photoType(url))
            downloads.fetch(url, file, want.rate) { listener.progress((i + it) / count) }
            file
        }
        listener.progress(null)
        val chosen = listener.choose(all)
        listener.state("저장하는 중")
        val folder = info.folder(want.folders)
        // All or none, as in [site].
        val files = mutableListOf<Kept>()
        var saved = false
        try {
            chosen.forEach { f -> files += look(downloads.save(Ready(f, name(all.indexOf(f)).substringBeforeLast('.') + "." + f.extension, folder), want.hidden).toString()) }
            files += covers(found, want, Place(folder, want.hidden), name)
            if (want.text) files += texts(info, name(0), folder, want.hidden)
            saved = true
        } finally { if (!saved) files.forEach { downloads.delete(Uri.parse(it.at)) } }
        return Got(files, false)
    }

    private suspend fun site(item: Item, listener: Listener): Got {
        val had = item.files.filter { !it.made }
        var got = emptyList<Kept>()
        val partial = sites.download(item.url, item.want, listener, folder(item)) { files ->
            // All or none, so that trying again does not save some of them twice.
            val all = mutableListOf<Kept>()
            val new = mutableListOf<Uri>()
            var saved = false
            try {
                files.forEach { r -> all += had.firstOrNull { downloads.same(Uri.parse(it.at), r.file) } ?: look(downloads.save(r, item.want.hidden).also { new += it }.toString()) }
                saved = true
            } finally { if (!saved) new.forEach(downloads::delete) }
            new.forEach { listener.kept(look(it.toString())) } // more may come, and that may fail
            got = got + all
        }
        return Got(got, partial)
    }

    override fun cookies(domain: String): String? = Session.cookies(domain)
    override suspend fun ask(url: String, options: List<String>): String = sites.ask(url, options)
    override suspend fun askGallery(url: String, options: List<String>): String = sites.askGallery(url, options)
    override suspend fun hash(file: Kept): String? = downloads.hash(Uri.parse(file.at))
    override suspend fun ffmpeg(args: List<String>, line: (String) -> Unit): Pair<Int, String> { sites.prepare(); return Ffmpeg.run(app, args, line) }
    private fun folder(item: Item) = File(app.work, item.work!!).apply { mkdirs() }
    override fun pieces(work: String) = File(app.work, work).walk().filter { it.isFile }.sumOf { it.length() }
    override fun forget(work: String) { File(app.work, work).deleteRecursively() }
    override fun tidy(keep: Set<String>) {
        app.work.listFiles().orEmpty().filter { it.name !in keep }.forEach { it.deleteRecursively() }
        for (n in listOf("work", "pick", "make")) File(app.cacheDir, n).deleteRecursively() // where it was before 0.7
    }
    /** By Android itself, which reads what phones take, HEIC too. */
    override suspend fun jpeg(input: String, out: File) = withContext(Dispatchers.IO) {
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(File(input))) { d, _, _ -> d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE; d.setTargetColorSpace(android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB)) }
        // What was transparent would be black.
        val flat = if (!bitmap.hasAlpha()) bitmap else Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888).also { android.graphics.Canvas(it).apply { drawColor(android.graphics.Color.WHITE); drawBitmap(bitmap, 0f, 0f, null) } }
        out.outputStream().use { flat.compress(Bitmap.CompressFormat.JPEG, 95, it) }
    }

    override fun workDir() = File(app.work, "make/${UUID.randomUUID()}").apply { mkdirs() }

    override suspend fun <T> withPath(file: Kept, block: suspend (String) -> T): T {
        val dir = workDir()
        try {
            val copy = File(dir, "in." + file.name.substringAfterLast('.', "mp4"))
            withContext(Dispatchers.IO) { app.contentResolver.openInputStream(Uri.parse(file.at))!!.use { i -> copy.outputStream().use { i.copyTo(it, 256 * 1024) } } }
            return block(copy.path)
        } finally { dir.deleteRecursively() }
    }

    override suspend fun keep(item: Item, file: File, name: String): Kept = look(downloads.save(Ready(file, name, ""), item.want.hidden).toString())

    override fun look(at: String): Kept {
        val (name, bytes) = runCatching {
            app.contentResolver.query(Uri.parse(at), arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0).orEmpty() to it.getLong(1) else null
            }
        }.getOrNull() ?: ("" to 0L)
        val kind = if (name.isNotEmpty()) kindOf(name) else if ("/images/" in at) Kind.PHOTO else if ("/audio/" in at) Kind.SOUND else Kind.VIDEO
        return Kept(at, name, kind, bytes)
    }

    override fun secret(file: Kept) = downloads.hidden(file.at) != null
    override fun exists(file: Kept) = downloads.exists(Uri.parse(file.at))
    override fun id(file: Kept) = downloads.id(Uri.parse(file.at))
    override fun apart(a: Kept, b: Kept) = downloads.apart(Uri.parse(a.at), Uri.parse(b.at))
    override fun delete(file: Kept): Boolean { downloads.delete(Uri.parse(file.at)); return !exists(file) }
    override fun busy(on: Boolean) = if (on) KeepAliveService.start(app) else KeepAliveService.stop(app)

    override val hides get() = true

    override suspend fun strays(known: List<Kept>): List<Kept> = withContext(Dispatchers.IO) {
        // One that is in the list by an address that no longer works counts as missing, so that it can be had back by the other.
        val have = known.map { it.at }.toSet()
        val ids = known.filter(::exists).map(::id).toSet()
        downloads.all().filter { it.bytes > 0 && "${it.at}" !in have && downloads.id(it.at) !in ids && (isMedia(it.name) || it.name.endsWith(".txt")) }.map { Kept(it.at.toString(), it.name, kindOf(it.name), it.bytes) }
    }

    override fun beforeStrays(then: () -> Unit) { screen?.allowMedia(then) ?: then() }

    /** The answer to [insist]'s question. */
    var insisted: CompletableDeferred<Boolean>? = null

    /** What an earlier install of the app saved belongs to nobody, and Android asks the user about it. */
    override suspend fun insist(files: List<Kept>): Boolean {
        val media = files.map { Uri.parse(it.at) }.filter { it.authority == MediaStore.AUTHORITY }
        val screen = screen
        if (Build.VERSION.SDK_INT < 30 || media.isEmpty() || screen == null) return false
        val answer = CompletableDeferred<Boolean>().also { insisted = it }
        if (runCatching { screen.insist(MediaStore.createDeleteRequest(app.contentResolver, media).intentSender) }.isFailure) return false
        return answer.await()
    }

    override fun logins() = Session.accounts()
    override fun login(domain: String) {
        val screen = screen ?: return
        Session.end(domain)
        screen.startActivity(Site.entries.firstOrNull { it.domain == domain }?.let { WebActivity.login(screen, it) } ?: WebActivity.login(screen))
    }

    override fun gathered(items: List<Item>) { if (screen?.seen != true) Notices.gathered(this, app, items) else say(Library.gatheredText(items)) }

    override fun finished(item: Item) {
        if (screen?.seen != true) Notices.done(this, app, item)
        else if (item.error == null) say("${item.media.size}개를 저장했습니다" + if (item.partial) ". ${Library.PARTIAL}" else if (item.most > 0) ". ${Library.cutText(item.most)}" else "") else say(item.error!!)
    }

    override fun say(text: String) = Toast.makeText(app, text, Toast.LENGTH_SHORT).show()

    private fun show(intent: Intent) = try { app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: ActivityNotFoundException) { say("열 수 있는 앱이 없습니다") }

    override fun open(file: Kept) = show(viewing(file))

    fun viewing(file: Kept): Intent =
        Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(file.at), Downloads.mime(file.name) ?: app.contentResolver.getType(Uri.parse(file.at)) ?: "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    // Through the chooser: the app that opens the link by itself is often the one it was shared from, or this one.
    override fun browse(url: String) = show(Intent(Intent.ACTION_VIEW, Uri.parse(url)))

    override fun copy(text: String) = app.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, text))
    override fun paste(): String? = app.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(app)?.toString()

    override fun export(name: String) { screen?.export(name) }
    override fun import() { screen?.import() }

    fun sharing(files: List<Kept>): Intent {
        val uris = files.map { Uri.parse(it.at) }
        val types = files.map { (Downloads.mime(it.name) ?: "video/mp4").substringBefore('/') }.distinct()
        val send = (if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
            else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris)))
            .setType(if (types.size == 1) types[0] + "/*" else "*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // The receiving app may only read what is in the clip.
        send.clipData = ClipData.newRawUri(null, uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
        return Intent.createChooser(send, null)
    }

    override suspend fun picture(file: Kept, size: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        val uri = Uri.parse(file.at)
        downloads.hidden(file.at)?.let { return@withContext thumbnail(it, size)?.asImageBitmap() }
        runCatching {
            if (size == 0) whole(ImageDecoder.createSource(app.contentResolver, uri)) else app.contentResolver.loadThumbnail(uri, Size(size, size), null)
        }.recoverCatching { frame(uri, kindOf(file.name), size) }.getOrNull()?.asImageBitmap()
    }

    /** A picture to fill the screen. Android ends an app that draws one of more than 100 MB. */
    private fun whole(source: ImageDecoder.Source): Bitmap = ImageDecoder.decodeBitmap(source) { d, info, _ ->
        val longest = maxOf(info.size.width, info.size.height)
        if (longest > 3000) d.setTargetSize((info.size.width * 3000 / longest).coerceAtLeast(1), (info.size.height * 3000 / longest).coerceAtLeast(1))
    }

    /** For files in a folder of the user's own, for which Android keeps no thumbnail. */
    private fun frame(uri: Uri, kind: Kind, size: Int): Bitmap? = if (kind == Kind.PHOTO) {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(app.contentResolver, uri)) { d, info, _ ->
            d.setTargetSampleSize(maxOf(1, minOf(info.size.width, info.size.height) / (if (size == 0) 3000 else size)))
        }
    } else MediaMetadataRetriever().use { m ->
        m.setDataSource(app, uri)
        val side = if (size == 0) 1600 else size
        m.embeddedPicture?.let { BitmapFactory.decodeByteArray(it, 0, it.size) } ?: m.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, side, side)
    }

    override suspend fun picture(file: File, size: Int): ImageBitmap? = withContext(Dispatchers.IO) { thumbnail(file, size)?.asImageBitmap() }

    private fun thumbnail(file: File, size: Int): Bitmap? = runCatching {
        when (kindOf(file.name)) {
            Kind.PHOTO -> if (size == 0) whole(ImageDecoder.createSource(file)) else ThumbnailUtils.createImageThumbnail(file, Size(size, size), null)
            Kind.VIDEO -> ThumbnailUtils.createVideoThumbnail(file, Size(size, size), null)
            Kind.SOUND -> ThumbnailUtils.createAudioThumbnail(file, Size(size, size), null)
            Kind.TEXT -> null
        }
    }.getOrNull()

    @Composable override fun Player(file: Kept, modifier: Modifier, play: Playback) {
        var view by remember { mutableStateOf<VideoView?>(null) }
        var media by remember { mutableStateOf<MediaPlayer?>(null) }
        AndroidView({ context ->
            VideoView(context).apply {
                setMediaController(MediaController(context).also { it.setAnchorView(this) })
                setVideoURI(Uri.parse(file.at))
                setOnErrorListener { _, _, _ -> say("이 기기에서 재생할 수 없는 형식입니다"); true }
                setOnPreparedListener { m ->
                    // The app comes back to the screen: the video is opened anew and goes on where it was.
                    play.length = m.duration / 1000.0
                    (if (play.at > 0) play.at else play.from).let { if (it > 0) seekTo((it * 1000).toInt()) }
                    media = m
                    start()
                }
                setOnCompletionListener { play.whole?.let { seekTo((it * 1000).toInt()); start() } ?: run { play.at = 0.0; play.ended() } }
                view = this
            }
        }, modifier, onRelease = { media = null; it.stopPlayback() })
        LaunchedEffect(media, play.speed) {
            val m = media ?: return@LaunchedEffect
            // Setting it also starts a video that stands still.
            while (runCatching { !m.isPlaying }.getOrDefault(true)) delay(200)
            runCatching { m.playbackParams = m.playbackParams.setSpeed(play.speed) }
        }
        LaunchedEffect(media) {
            while (media != null) {
                view?.let { v ->
                    if (v.isPlaying) play.at = v.currentPosition / 1000.0
                    play.jump()?.let { v.seekTo((it * 1000).toInt()) }
                }
                delay(200)
            }
        }
    }

    override fun actions(items: List<Item>): List<Action> {
        val inside = items.all { i -> i.files.any { downloads.hidden(it.at) != null } }
        return listOf(
            // All the addresses go to the other app in one message, which Android limits.
            Action("공유") { items.flatMap { it.files }.filter(::exists).let { if (it.isEmpty()) say("파일을 옮겼거나 지웠습니다") else if (it.size > 200) say("한 번에 200개까지 공유할 수 있습니다") else show(sharing(it)) } },
            Action(if (inside) "갤러리로 꺼내기" else "비공개로 옮기기", more = true) { move(items, !inside) },
        )
    }

    /** Copies first and deletes after that, so that nothing gets lost in between. */
    private fun move(items: List<Item>, hide: Boolean) {
        val all = items.filter { it.making == null && !it.running }
        if (all.isEmpty()) return
        all.forEach { it.making = "옮기는 중" }
        busy(true)
        val job = scope.launch {
            try {
                val stuck = mutableListOf<Kept>()
                for (item in all) {
                    for (f in item.files) {
                        if (!exists(f) || (downloads.hidden(f.at) != null) == hide) continue
                        val new = withPath(f) { look(downloads.save(Ready(File(it), f.name, ""), hide).toString()) }
                        // Kept in the list one by one: the next one may fail.
                        lib.change(item) { files = files.map { if (it.at == f.at) new.copy(made = f.made) else it } }
                        if (!lib.shared(f, item) && !delete(f)) stuck += f
                    }
                    lib.change(item) { want = want.copy(hidden = hide) }
                    item.making = null
                }
                say(if (stuck.isNotEmpty() && !insist(stuck)) "옮겼지만 원래 파일 ${stuck.size}개를 지우지 못했습니다" else if (hide) "비공개로 옮겼습니다. 앱을 지우면 이 파일도 사라집니다" else "갤러리로 옮겼습니다")
            } catch (e: CancellationException) { throw e } catch (e: Exception) { say("옮기지 못했습니다: ${e.message}") } finally {
                all.forEach { it.making = null }
                if (lib.idle) busy(false)
            }
        }
        all.forEach { it.makingJob = job }
    }

    fun plan() = WatchJob.plan(app, lib.subs.all.isNotEmpty() || backupTree != null, lib.prefs.wifi)

    companion object {
        private const val HISTORY = "history"
        private const val TREE = "tree"
        private const val BACKUPS = "backupTree"
        private const val READ_WRITE = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        private var instance: Phone? = null

        /** Main thread only. */
        fun get(context: Context): Phone = instance ?: Phone(context.applicationContext).also { it.lib.restore(); instance = it }
    }
}
