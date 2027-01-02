package com.h4ru.magpie.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import com.h4ru.magpie.Convert
import com.h4ru.magpie.Info
import com.h4ru.magpie.Kind
import com.h4ru.magpie.DownloadException
import com.h4ru.magpie.Links
import com.h4ru.magpie.Report
import com.h4ru.magpie.Places
import com.h4ru.magpie.Want
import com.h4ru.magpie.Ytdlp
import com.h4ru.magpie.kindOf
import com.h4ru.magpie.postOf
import com.h4ru.magpie.together
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** A saved file. [at] is a path on the desktop and a content address on Android. */
data class Kept(val at: String, val name: String, val kind: Kind, val bytes: Long, /** Made here from another file. */ val made: Boolean = false) {
    fun json(): JSONObject = JSONObject().put("at", at).put("name", name).put("kind", kind.name).put("bytes", bytes).put("made", made)
}

/** What one download brought. [partial]: something of the post did not come. */
class Got(val files: List<Kept>, val partial: Boolean)

/** How a download tells what it does. */
interface Listener {
    fun state(text: String)
    fun title(text: String)
    fun progress(fraction: Float?)
    /** What is known about the post. */
    fun about(info: Info) {}
    /** This file is saved whatever happens to the others. */
    fun kept(file: Kept) {}
    /** A broadcast is being recorded until [stop] is called; null when that is over. */
    fun recording(stop: (() -> Unit)?) {}
    /** Only the first [most] of a list were asked for, and there may be more. */
    fun cut(most: Int) {}
    /** Lets the user pick from [files]; without a user all are kept. */
    suspend fun choose(files: List<File>): List<File> = files
}

class Choice(val files: List<File>, val answer: CompletableDeferred<List<File>>)

/** One link in the list. */
class Item(val url: String, want: Want) {
    var want by mutableStateOf(want)
    var title by mutableStateOf<String?>(null)
    var state by mutableStateOf("")
    var progress by mutableStateOf<Float?>(null)
    var files by mutableStateOf<List<Kept>>(emptyList())
    var error by mutableStateOf<String?>(null)
    var partial by mutableStateOf(false)
    /** Not 0: a list was cut off after so many. */
    var most by mutableStateOf(0)
    var running by mutableStateOf(false)
    var fav by mutableStateOf(false)
    var tags by mutableStateOf<List<String>>(emptyList())
    /** Whose post it is, null when nobody said so (or before 1.1). */
    var account by mutableStateOf<String?>(null)
    /** The beginning of the post's own words, to be found by. */
    var words = ""
    /** When it was added, 0 when not known (before 0.7). */
    var added = 0L
    /** From a subscription: nobody may be there to try again. */
    var auto = false
    /** The name of that subscription. */
    var sub: String? = null
    /** Files a backup knows that are not on this device, for [Library.adopt]. */
    var lost: List<Kept> = emptyList()
    /** What the program that failed said, for [Report]. */
    var said = ""
    /** It waits for a broadcast to begin or for its time, and goes on doing so when the app is started again. */
    var waits = false
    /** The site said when its broadcast begins: that does not wait for the night or the charger. */
    var airs = false
    /** It waits for the night or the charger: nothing has to be kept running for it. */
    var asleep by mutableStateOf(false)
    /** The user does not want to wait for that. */
    var now = false
    /** Stopped by the user, to go on later. */
    var paused by mutableStateOf(false)
    /** The folder its pieces are in, while there are some; see [Host.pieces]. */
    var work: String? = null
    /** Bytes of those pieces. */
    var left by mutableStateOf(0L)
    /** When it was last started. */
    var tried = 0L
    var stop by mutableStateOf<(() -> Unit)?>(null)
    var choice by mutableStateOf<Choice?>(null)
    var job: Job? = null
    /** What is being made from its files now. */
    var making by mutableStateOf<String?>(null)
    var makingJob: Job? = null

    val key = Links.key(url)
    val site = Links.host(url)?.let(Links::domain).orEmpty()
    /** Found in the save folder, and nobody knows where it came from. */
    val linked = Links.host(url) != null
    val platform = Places.platform(url)
    val author get() = account ?: if (linked) Places.author(url, title) else null
    val sound get() = want.sound
    val shown get() = title ?: url
    val media get() = files.filter { it.kind != Kind.TEXT }
}

/** What Android and the desktop do in their own ways. */
interface Host {
    val scope: CoroutineScope
    fun get(key: String): String?
    fun put(key: String, value: String)
    fun readHistory(): String?
    fun writeHistory(text: String)

    /** Downloads and saves. [Item.files] has those of an earlier try, which are not saved a second time. */
    suspend fun download(item: Item, listener: Listener): Got
    /** What yt-dlp says with [options] about [url]. */
    suspend fun ask(url: String, options: List<String>): String

    /** What gallery-dl says. */
    suspend fun askGallery(url: String, options: List<String>): String

    /** The user's own for [domain], as a browser sends them. */
    fun cookies(domain: String): String? = null

    /** Exit code and output. */
    suspend fun ffmpeg(args: List<String>, line: (String) -> Unit): Pair<Int, String>
    /** Bytes in the folder [Item.work], where [download] keeps what it has until all is there. */
    fun pieces(work: String): Long = 0
    fun forget(work: String) {}
    /** Removes what earlier runs left, except the folders in [keep]. */
    fun tidy(keep: Set<String>) {}
    /** A new folder that nobody else uses. */
    fun workDir(): File
    /** Gives programs a real file for [file]. */
    suspend fun <T> withPath(file: Kept, block: suspend (String) -> T): T
    /** Saves something made here next to the item's files. */
    suspend fun keep(item: Item, file: File, name: String): Kept

    fun look(at: String): Kept
    fun exists(file: Kept): Boolean
    /** The same for two addresses of one file, as far as that can be found out. */
    fun id(file: Kept): String = file.at
    /** Whether [a] and [b] are surely two files, so that one stays when the other is deleted. */
    fun apart(a: Kept, b: Kept): Boolean = id(a) != id(b)
    /** Android: kept where only this app can get at it. */
    fun secret(file: Kept): Boolean = false
    /** The same for files with the same content, null when it cannot be read. */
    suspend fun hash(file: Kept): String?
    /** Whether [Want.hidden] means anything here. */
    val hides: Boolean get() = false
    /** Whether [delete] only moves to the recycle bin. */
    val trash: Boolean get() = false
    /** False when it is still there. */
    fun delete(file: Kept): Boolean
    /** Whether it is being charged, null where that is not known. */
    fun charging(): Boolean? = null
    /** Called when something begins to wait for [Start]. */
    fun waiting() {}
    /** The app, its system and its tools, for [Report]. */
    suspend fun about(): String = ""

    /** Where [Library.autoBackup] writes to, for the user to read; null when there is no such folder. */
    val backupFolder: String? get() = null
    fun chooseBackup() {}
    fun endBackup() {}
    /** Writes [text] as [name] there and keeps only the newest [Library.BACKUPS] of those. False when that failed. */
    suspend fun writeBackup(name: String, text: String): Boolean = false

    /** Called when the first download starts and when the last one ends. */
    fun busy(on: Boolean) {}
    fun finished(item: Item) {}
    /** The same for what subscriptions brought, when there is more than one. */
    fun gathered(items: List<Item>) = say(Library.gatheredText(items))
    fun say(text: String)

    /** Media in the save folder and in the app's own that are not among [known]. */
    suspend fun strays(known: List<Kept>): List<Kept> = emptyList()
    /** Android: asks to be allowed to see them first. [then] comes in any case. */
    fun beforeStrays(then: () -> Unit) = then()
    /** Android: lets the user allow what [delete] was refused. True when the files are gone. */
    suspend fun insist(files: List<Kept>): Boolean = false

    /** Logins that are there now. */
    fun logins(): List<Account> = emptyList()
    /** Opens the login of [Account.domain], although there is one. */
    fun login(domain: String) {}

    fun open(file: Kept)
    fun browse(url: String)
    fun copy(text: String)
    fun paste(): String?
    /** Lets the user say where to write [Library.backup] to. */
    fun export(name: String)
    /** Lets the user choose a file for [Library.importBackup]. */
    fun import()
    suspend fun picture(file: Kept, size: Int): ImageBitmap?
    /** For a file that is not saved yet. */
    suspend fun picture(file: File, size: Int): ImageBitmap?
    @Composable fun Player(file: Kept, modifier: Modifier, play: Playback)
    /** Writes the picture [input] to [out] as JPG. */
    suspend fun jpeg(input: String, out: File): Boolean = ffmpeg(Convert.jpeg(input, out.path)) {}.first == 0
    /** Actions only this system has, for one or for several, the first of them being the one shown at once. */
    fun actions(items: List<Item>): List<Action>
}

enum class Sort(val label: String) {
    NEW("최신순"), OLD("오래된 순"), SIZE("큰 것부터"), NAME("이름순");

    /** [items] come with the newest first. What is being downloaded stays on top. */
    fun of(items: List<Item>): List<Item> = when (this) {
        NEW -> items
        OLD -> items.asReversed()
        SIZE -> items.sortedByDescending { i -> i.files.sumOf { it.bytes } }
        NAME -> items.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.shown })
    }.let { all -> if (this == NEW) all else all.sortedByDescending { it.running } }
}

/** When downloads may start. */
enum class Start(val label: String) { ANY("바로"), NIGHT("밤에만 (새벽 1시~7시)"), POWER("충전 중에만") }

/** Values kept between runs that the screen follows. */
class Prefs(private val host: Host) {
    private inner class Value<T>(private val key: String, private val text: (T) -> String, first: T) {
        private var value by mutableStateOf(first)
        operator fun getValue(o: Any?, p: Any?): T = value
        operator fun setValue(o: Any?, p: Any?, v: T) { value = v; host.put(key, text(v)) }
    }

    private fun flag(key: String, first: Boolean = false) = Value(key, Boolean::toString, host.get(key)?.toBoolean() ?: first)
    private fun number(key: String, first: Int) = Value(key, Int::toString, host.get(key)?.toIntOrNull() ?: first)

    var want by Value("want", { it.json().toString() }, host.get("want")?.let { runCatching { Want.of(JSONObject(it)) }.getOrNull() }
        ?: Want(sound = host.get("sound") == "true", height = if (host.get("best") == "true" || host.get("full") == "true") null else 1080)) // up to 0.6.3
    var ask by flag("ask")
    var parallel by number("parallel", 3)
    var retry by flag("retry", true)
    var grid by flag("grid")
    var sort by Value("sort", Sort::name, Sort.entries.firstOrNull { it.name == host.get("sort") } ?: Sort.NEW)
    /** Desktop: download links as soon as they are copied. */
    var clip by flag("clip")
    /** Desktop: closing the window leaves the app in the tray. */
    var tray by flag("tray")
    /** Desktop: take links from the browser extension. */
    var extension by flag("extension")
    /** Android: wait for a network that costs nothing. */
    var wifi by flag("wifi")
    var start by Value("start", Start::name, Start.entries.firstOrNull { it.name == host.get("start") } ?: Start.ANY)
    /** Android: ask for the fingerprint. */
    var lock by flag("lock")

    fun backup(): JSONObject = JSONObject().put("want", want.json()).put("ask", ask).put("parallel", parallel).put("retry", retry).put("grid", grid).put("sort", sort.name).put("clip", clip).put("wifi", wifi).put("start", start.name)

    fun restore(o: JSONObject) {
        o.optJSONObject("want")?.let { want = Want.of(it) }
        ask = o.optBoolean("ask", ask); parallel = o.optInt("parallel", parallel).coerceIn(1, 5); retry = o.optBoolean("retry", retry)
        sort = Sort.entries.firstOrNull { it.name == o.optString("sort") } ?: sort
        // Not every device knows whether it is charged.
        Start.entries.firstOrNull { it.name == o.optString("start") && (it != Start.POWER || host.charging() != null) }?.let { start = it }
        grid = o.optBoolean("grid", grid); clip = o.optBoolean("clip", clip); wifi = o.optBoolean("wifi", wifi)
    }
}

/** The download list. It belongs to the process and not to a window. */
class Library(val host: Host) {
    private val list = mutableStateListOf<Item>()
    /** As they are now. Several threads change the list, and one that goes through it must not meet that. */
    val items: List<Item> get() = list.toList()
    /** Nothing would be lost if the app ended now. */
    val idle get() = items.none { it.running && !it.asleep || it.making != null }
    val prefs = Prefs(host)
    private val slots = Slots { prefs.parallel } // sites block who asks for much at once

    /** Links that wait until the user has said how to download them. */
    val asking get() = asks.firstOrNull().orEmpty()
    private var asks by mutableStateOf<List<List<String>>>(emptyList())
    /** Links that were downloaded before, and how they were to be downloaded now. */
    val again get() = agains.firstOrNull()
    private var agains by mutableStateOf<List<Pair<List<String>, Want>>>(emptyList())

    /** One question after the other: a new one must not push out the one on the screen. */
    @Synchronized fun ask(links: List<String>) { if (links !in asks) asks = asks + listOf(links) }
    @Synchronized fun asked() { asks = asks.drop(1) }
    @Synchronized fun answered() { agains = agains.drop(1) }

    /** False when there is no link in [text]. */
    fun offer(text: String, ask: Boolean = prefs.ask): Boolean {
        if (Links.onlyLinks(text)) return Links.list(text).also { get(it, ask) }.isNotEmpty()
        val found = Links.found(text)
        if (found.size > 1) synchronized(this) { if (found to ask !in finds) finds = finds + (found to ask) } else get(found.map { it.url }, ask)
        return found.isNotEmpty()
    }

    /** Links in a text with other words, for the user to choose from. */
    val found get() = finds.firstOrNull()?.first
    private var finds by mutableStateOf<List<Pair<List<Links.Found>, Boolean>>>(emptyList())

    /** The user's answer to [found]. */
    fun chosen(links: List<String>) {
        val ask = synchronized(this) { finds.firstOrNull()?.second.also { finds = finds.drop(1) } } ?: return
        get(links, ask)
    }

    private fun get(links: List<String>, ask: Boolean) {
        // A whole account is never downloaded without asking what of it, whatever came along with it.
        val (lists, posts) = links.partition(Links::isList)
        if (posts.isNotEmpty()) { if (ask) ask(posts) else take(posts, prefs.want) }
        lists.forEach { ask(listOf(it)) }
    }

    /** Downloads what is new of [links] and asks about the rest. */
    @Synchronized fun take(links: List<String>, want: Want) {
        val (old, new) = links.partition { l -> has(l, want) }
        add(new, want)
        if (old.isNotEmpty() && (old to want) !in agains) agains = agains + (old to want)
    }

    fun has(link: String, want: Want = prefs.want): Boolean = Links.key(link).let { key ->
        items.any { it.key == key && it.sound == want.sound && !it.want.cut && !want.cut && !it.running && !it.paused && it.error == null && !it.partial && it.files.any(host::exists) }
    }

    @Synchronized fun add(links: List<String>, want: Want, auto: Boolean = false, sub: String? = null) = links.asReversed().forEach { link ->
        val key = Links.key(link)
        val old = items.firstOrNull { it.key == key && it.sound == want.sound && it.want.from == want.from && it.want.to == want.to && (it.running || it.paused || it.error != null || it.partial) }
        if (old?.running == true) return@forEach
        // A try that failed goes on where it was.
        if (old != null) { list.remove(old); if (!want.continues(old.want)) drop(old); old.want = want }
        val item = old ?: Item(link, want).apply { added = System.currentTimeMillis() }
        item.auto = auto
        item.sub = sub
        list.add(0, item)
        start(item)
    }

    /** Starts again what subscriptions were downloading, and what was waiting for its time, when the app was ended. */
    fun resume() = items.filter { (it.auto || it.waits) && it.error == CUT }.forEach(::start)

    private fun open(item: Item): Boolean = item.now || item.airs || when (prefs.start) {
        Start.ANY -> true
        Start.NIGHT -> night(java.time.LocalTime.now().hour)
        Start.POWER -> host.charging() != false
    }

    /** Returns when downloads may start. */
    private suspend fun untilOpen(item: Item) {
        if (open(item)) return
        item.state = if (prefs.start == Start.NIGHT) "새벽 1시를 기다리는 중" else "충전을 기다리는 중"
        item.waits = true
        item.asleep = true
        save()
        host.waiting()
        if (idle) host.busy(false)
        // By the clock and not by one long delay: a phone that sleeps does not count.
        try { while (!open(item)) delay(2000) } finally { item.asleep = false }
        // It still [Item.waits] until it is here: the app may be ended in the middle of the night.
        host.busy(true)
    }

    /** What the user can send along when [item] does not work. */
    suspend fun report(item: Item) = Report.of(host.about(), item.url, item.error.orEmpty(), item.said)

    /** Writes a backup once a week, when there is a folder for it. */
    suspend fun autoBackup(time: Long = System.currentTimeMillis(), now: Boolean = false) = backing.withLock {
        // Choosing a folder and coming back to the app ask for one at the same time.
        if (host.backupFolder == null || !now && time - (host.get(BACKED)?.toLongOrNull() ?: 0) < WEEK) return@withLock
        val day = java.time.Instant.ofEpochMilli(time).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString().replace("-", "")
        val done = host.writeBackup("magpie-backup-$day.json", backup())
        // The folder may be on a drive that is not there now: ask again tomorrow.
        host.put(BACKED, "${if (done) time else time - WEEK + 86_400_000L}")
        if (!done) host.say("자동 백업을 저장하지 못했습니다. 설정에서 백업 폴더를 확인해 주세요")
    }

    private val backing = Mutex()

    /** After another folder was chosen: the first backup is made at once. */
    fun backupNow() = host.scope.launch { autoBackup(now = true); if ((host.get(BACKED)?.toLongOrNull() ?: 0) > System.currentTimeMillis() - 60_000) host.say("백업을 저장했습니다. 이제 일주일마다 저장합니다") }

    /** What did not come and was not stopped by the user. */
    val failed get() = items.filter { !it.running && it.making == null && it.error != null && it.error != STOPPED }
    /** The oldest first, as they were asked for. */
    fun retryAll() = failed.asReversed().forEach(::start)

    private val fresh = mutableListOf<Item>()

    /** Tells about all that subscriptions brought at once, when the last of it is there. */
    @Synchronized fun tell() {
        if (fresh.isEmpty() || subs.looking || items.any { it.auto && it.running }) return
        val all = fresh.toList()
        fresh.clear()
        if (all.size == 1) host.finished(all[0]) else host.gathered(all)
    }

    @Synchronized fun start(item: Item) {
        if (item.running) return
        item.error = null
        item.said = ""
        item.now = false
        item.paused = false
        item.tried = System.currentTimeMillis()
        if (item.work == null) item.work = UUID.randomUUID().toString()
        item.most = 0
        item.state = "차례 기다리는 중"
        item.running = true
        save()
        host.busy(true)
        val listener = object : Listener {
            override fun state(text: String) { item.state = text }
            override fun title(text: String) { item.title = text }
            override fun progress(fraction: Float?) { item.progress = fraction }
            override fun about(info: Info) {
                info.author.trim().removePrefix("@").ifEmpty { null }?.let { item.account = it }
                item.words = listOf(info.title, info.text).filter { it.isNotBlank() }.distinct().joinToString("\n").take(WORDS)
            }
            override fun kept(file: Kept) = change(item) { files += file }
            override fun cut(most: Int) { item.most = most }
            override fun recording(stop: (() -> Unit)?) { item.stop = stop }
            override suspend fun choose(files: List<File>): List<File> = slots.outside {
                val c = Choice(files, CompletableDeferred())
                item.state = "저장할 것을 골라 주세요"
                item.choice = c
                try { c.answer.await() } finally { item.choice = null }
            }
        }
        item.job = host.scope.launch {
            try {
                var tries = 0
                while (true) try {
                    untilOpen(item)
                    // Its turn may come when the night is over or the charger is gone.
                    val got = slots.use(item) { if (open(item)) host.download(item, listener) else null } ?: continue
                    // Not from the start of the download: something may have been made in the meantime.
                    change(item) {
                        files = if (got.partial) (files + got.files).distinctBy { it.at } else got.files + files.filter { it.made }
                        partial = got.partial
                        lost = emptyList()
                    }
                    break
                } catch (e: Exception) {
                    if (e !is CancellationException && item.want.live && Ytdlp.upcoming(e.message.orEmpty())) {
                        item.progress = null
                        item.state = e.message + ". 기다렸다가 녹화합니다"
                        item.waits = true
                        item.airs = true
                        save()
                        val until = System.currentTimeMillis() + Ytdlp.again(e.message!!) * 60_000L
                        while (System.currentTimeMillis() < until) delay(5000)
                        continue
                    }
                    if (e is CancellationException || !prefs.retry || tries >= RETRY.size || !Ytdlp.passing(e.message.orEmpty())) throw e
                    val minutes = RETRY[tries++]
                    item.progress = null
                    item.state = "연결이 안 돼 ${minutes}분 뒤 다시 시도합니다"
                    delay(minutes * 60_000L)
                }
            } catch (e: CancellationException) {
                item.error = if (closing) CUT else if (item.paused) null else STOPPED
            } catch (e: Exception) {
                e.printStackTrace()
                item.said = ((e as? DownloadException)?.said ?: "$e").take(1500)
                item.error = e.message ?: "받지 못했습니다"
                logins.failed(item.url, item.error!!)
            } finally {
                // While it still counts as running, or another that ends now would tell of all but this one.
                if (!closing) { item.waits = false; item.airs = false }
                val gathers = item.auto && !item.paused && item.error != STOPPED
                if (gathers) synchronized(this@Library) { fresh += item }
                item.progress = null
                item.stop = null
                val broken = item.paused || item.error.let { it != null && !Ytdlp.full(it) }
                item.left = item.work?.takeIf { broken }?.let(host::pieces) ?: 0
                if (item.left == 0L) drop(item)
                // Last: from here on it may be started again, with a folder of its own that is not to be dropped.
                item.running = false
                save()
                if (gathers) { if (!closing) tell() }
                else if (!item.paused) host.finished(item)
                if (idle) host.busy(false)
            }
        }
    }

    /** Stops [item] so that it can go on later where it was. */
    @Synchronized fun pause(item: Item) { if (item.running) { item.paused = true; item.job?.cancel() } }

    /** The how manyth in the queue [item] is, 0 when it is not waiting. */
    fun place(item: Item) = slots.place(item)
    fun move(item: Item, front: Boolean) = slots.move(item, front)

    /** Removes what is there of a download that did not end. */
    private fun drop(item: Item) { item.work?.let(host::forget); item.work = null; item.left = 0 }

    @Synchronized fun remove(item: Item) { drop(item); list.remove(item); save() }

    /** Also removes the files. Those that cannot be removed stay in the list. */
    fun removeWithFiles(items: List<Item>) = host.scope.launch {
        var left = withContext(Dispatchers.IO) { items.flatMap(::delete) }
        if (left.isNotEmpty() && host.insist(left)) left = withContext(Dispatchers.IO) { items.flatMap(::delete) }
        if (left.isNotEmpty()) host.say("지우지 못한 파일이 있습니다")
    }

    private fun delete(item: Item): List<Kept> {
        // After [CopiesDialog] items may share a file: the other one still needs it.
        val left = item.files.filter { !shared(it, item) && host.exists(it) && !host.delete(it) }
        if (left.isEmpty()) remove(item) else { item.files = left; save() }
        return left
    }

    /** Files that were saved once and are not in the list: it was cleared, or the app is new here. */
    suspend fun strays() = host.strays(items.flatMap { it.files })

    /** Takes [files], the newest first, into the list. Returns how many posts they were. */
    @Synchronized fun adopt(files: List<Kept>): Int {
        var rest = files
        var n = 0
        for (i in items) {
            val back = i.lost.mapNotNull { l -> rest.firstOrNull { it.name == l.name && it.bytes == l.bytes } }.distinct()
            if (back.isEmpty()) continue
            i.files += back
            i.lost = i.lost.filter { l -> back.none { it.name == l.name } }
            rest = rest - back.toSet()
            n++
        }
        for ((post, own) in rest.groupBy { together(it.name) }) {
            if (own.all { it.kind == Kind.TEXT }) continue
            val sorted = own.sortedWith(compareBy({ it.kind == Kind.TEXT }, { it.name }))
            val sound = own.none { it.kind != Kind.SOUND && it.kind != Kind.TEXT }
            val link = postOf(own[0].name)
            val old = link?.let(Links::key)?.let { key -> items.firstOrNull { it.key == key && it.sound == sound && !it.running && it.files.none(host::exists) } }
            if (old != null) { old.files = sorted; old.error = null; old.partial = false }
            else list.add(Item(link ?: "file:$post", Want(sound = sound, hidden = own.all(host::secret))).apply { title = post.takeIf { link == null } ?: sorted[0].name.substringBeforeLast('.'); this.files = sorted })
            n++
        }
        save()
        return n
    }

    /** Whether an item other than [item] has [file] too. */
    fun shared(file: Kept, item: Item) = items.any { i -> i !== item && i.files.any { it.at == file.at || it.name == file.name && it.bytes == file.bytes && !host.apart(it, file) } }

    /** Files that can be reached through this list only. */
    fun secret(item: Item) = item.files.any { host.secret(it) && host.exists(it) }

    /** What [clear] takes away. */
    fun clears(i: Item) = !i.running && !i.fav && i.making == null && i.files.none(host::secret)

    @Synchronized fun clear() { items.filter(::clears).forEach { drop(it); list.remove(it) }; save() }

    private var closing = false

    /** The app ends: what subscriptions were downloading goes on the next time, see [resume]. */
    fun close() { closing = true; items.forEach { it.job?.cancel(); it.makingJob?.cancel() } }

    @Synchronized fun change(item: Item, change: Item.() -> Unit) { item.change(); save() }

    fun items() = JSONArray(items.map(::json))
    @Synchronized fun save() = host.writeHistory(items().toString())
    val subs = Subs(this)
    val places = Positions(host)
    val logins = Logins(host)

    private fun json(i: Item) = JSONObject().put("url", i.url).put("want", i.want.json()).put("title", i.title).put("partial", i.partial).put("most", i.most)
        // Read again only when the app was closed in the middle.
        .put("error", if (i.running) CUT else i.error)
        .put("waits", i.waits.takeIf { it }).put("airs", i.airs.takeIf { it }).put("said", i.said.ifEmpty { null }).put("account", i.account).put("words", i.words.ifEmpty { null })
        .put("fav", i.fav).put("tags", JSONArray(i.tags)).put("added", i.added).put("auto", i.auto)
        .put("paused", i.paused).put("work", i.work).put("tried", i.tried).put("sub", i.sub).put("lost", JSONArray(i.lost.map(Kept::json)))
        .put("files", JSONArray(i.files.map(Kept::json)))

    fun restore() {
        load()
        host.tidy(items.mapNotNull { it.work }.toSet())
    }

    private fun load() {
        val all = host.readHistory()?.let { runCatching { JSONArray(it) }.getOrNull() } ?: return
        list.addAll(read(all))
        // Forgotten by the user: it takes up room.
        for (i in list) if (!i.paused && System.currentTimeMillis() - i.tried > KEPT) drop(i)
        for (i in list) { i.left = i.work?.let(host::pieces) ?: 0; if (i.left == 0L) i.work = null }
    }

    /** Puts [more] below what is there. */
    @Synchronized fun addSaved(more: List<Item>) { list.addAll(more); save() }

    fun read(all: JSONArray): List<Item> = (0 until all.length()).mapNotNull { n -> all.optJSONObject(n)?.let(::item) }

    private fun item(o: JSONObject): Item? {
        fun s(key: String) = o.opt(key)?.takeIf { it != JSONObject.NULL }?.toString()?.ifEmpty { null }
        val url = s("url") ?: return null
        return Item(url, o.optJSONObject("want")?.let(Want::of) ?: Want(sound = o.optBoolean("sound"))).apply {
            title = s("title")
            error = s("error") ?: s("state").takeIf { o.optBoolean("failed") } // Android up to 0.6.3
            partial = o.optBoolean("partial")
            most = o.optInt("most")
            fav = o.optBoolean("fav")
            added = o.optLong("added")
            auto = o.optBoolean("auto")
            paused = o.optBoolean("paused") && error == null
            work = s("work")?.takeIf(FOLDER::matches)
            tried = o.optLong("tried")
            sub = s("sub")
            waits = o.optBoolean("waits")
            airs = o.optBoolean("airs")
            said = s("said").orEmpty()
            account = s("account")
            words = s("words").orEmpty()
            tags = strings(o.optJSONArray("tags"))
            files = files(o.optJSONArray("files"))
            lost = files(o.optJSONArray("lost"))
        }
    }

    private fun files(a: JSONArray?) = a?.let { (0 until it.length()).mapNotNull { n -> file(it.opt(n)) } }.orEmpty()

    private fun file(o: Any?): Kept? = when (o) {
        is String -> host.look(o)
        is JSONObject -> o.optString("name").let { name -> Kept(o.optString("at"), name, Kind.entries.firstOrNull { it.name == o.optString("kind") } ?: kindOf(name), o.optLong("bytes"), o.optBoolean("made")) }
        else -> null
    }

    private fun strings(a: JSONArray?) = a?.let { (0 until it.length()).map(it::optString) }.orEmpty()

    companion object {
        /** So many are kept in the folder for them. */
        const val BACKUPS = 5
        val BACKUP = Regex("""magpie-backup-\d{8}\.json""")
        private const val BACKED = "backed"
        private const val WEEK = 7 * 86_400_000L
        fun night(hour: Int) = hour in 1..6
        const val PARTIAL = "일부는 받지 못했습니다"
        fun cutText(most: Int) = "앞의 ${most}개까지만 받았습니다. 더 있을 수 있습니다"
        fun gatheredText(items: List<Item>): String {
            val (bad, good) = items.partition { it.error != null }
            val from = items.map { it.sub ?: it.site }.distinct().size
            return if (good.isEmpty()) "구독 ${from}개에서 ${bad.size}개를 받지 못했습니다"
            else "구독 ${from}개에서 새로 ${good.size}개를 받았습니다" + if (bad.isEmpty()) "" else ". ${bad.size}개는 받지 못했습니다"
        }
        private const val STOPPED = "받기를 취소했습니다"
        private const val CUT = "받는 중에 앱이 꺼졌습니다. 다시 시도해 주세요"
        private val RETRY = listOf(1, 5, 20)
        /** All words of all posts are written with every change. */
        private const val WORDS = 500
        private const val KEPT = 14 * 86_400_000L
        /** Nothing else may come from a file: the folder gets deleted. */
        private val FOLDER = Regex("[0-9a-f-]{36}")
    }
}

/** What of the list is shown. */
data class Filter(val text: String = "", val kind: Kind? = null, val site: String? = null, val tag: String? = null, val fav: Boolean = false, val failed: Boolean = false, val author: String? = null) {
    val on get() = this != Filter()

    fun has(i: Item): Boolean {
        if (kind != null && i.files.none { it.kind == kind } || site != null && i.site != site || tag != null && tag !in i.tags || author != null && i.author != author || fav && !i.fav || failed && i.error == null && !i.partial) return false
        // Every word has to be somewhere.
        return text.split(' ').filter(String::isNotEmpty).all { w -> i.shown.contains(w, true) || i.url.contains(w, true) || i.author?.contains(w, true) == true || i.words.contains(w, true) || i.tags.any { it.contains(w, true) } }
    }
}
