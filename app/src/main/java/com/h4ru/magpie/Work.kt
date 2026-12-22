package com.h4ru.magpie

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject

/** One shared link. [tweetId] is set for X; everything else goes to [SiteEngine]. */
class Item(val url: String, val tweetId: String?, val sound: Boolean) {
    var job: Job? = null
    var title by mutableStateOf(url)
    var state by mutableStateOf("차례 기다리는 중")
    var progress by mutableStateOf<Float?>(null)
    var busy by mutableStateOf(true)
    var failed by mutableStateOf(false)
    var files by mutableStateOf<List<Uri>>(emptyList())
    /** Some of the post did not come. */
    var partial by mutableStateOf(false)
}

/**
 * The download list. It belongs to the process and not to the screen, so closing or
 * recreating the activity does not stop anything; [KeepAliveService] keeps the process.
 */
class Work private constructor(private val app: Context) {
    val items = mutableStateListOf<Item>()
    private val scope = MainScope()
    private val prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val downloads = Downloads(app)
    private val sites = SiteEngine(app)
    val extractor = Extractor(app)
    private val slots = Semaphore(3) // sites block who asks for much at once

    var fullQuality by mutableStateOf(prefs.getBoolean(FULL, false))
        private set

    fun toggleQuality() {
        fullQuality = !fullQuality
        prefs.edit { putBoolean(FULL, fullQuality) }
    }

    /** Keep only the sound of what is added from now on. */
    var sound by mutableStateOf(prefs.getBoolean(SOUND, false))
        private set

    fun toggleSound() {
        sound = !sound
        prefs.edit { putBoolean(SOUND, sound) }
    }

    fun add(text: String): Boolean {
        val links = Links.list(text)
        if (links.size < 2) return add(text, sound)
        links.forEach { add(it, sound) }
        return true
    }

    fun add(text: String, sound: Boolean): Boolean {
        val tweetId = TweetParser.tweetId(text)
        val url = if (tweetId != null) "https://x.com/i/status/$tweetId" else Links.first(text)
        if (url == null) {
            toast("링크를 찾을 수 없습니다")
            return false
        }
        if (items.any { it.url == url && it.sound == sound && it.busy }) return true
        // Files of a tweet are saved one after the other, always in the same order: keep those from the last try.
        val old = items.firstOrNull { it.url == url && it.sound == sound && (it.failed || it.partial) }
        val kept = old?.files.orEmpty().takeWhile(downloads::exists)
        items.remove(old)
        val item = Item(url, tweetId, sound)
        if (old != null) item.title = old.title
        item.files = kept
        items.add(0, item)
        persist()
        KeepAliveService.start(app)
        item.job = scope.launch {
            try {
                slots.withPermit {
                    item.state = "사진·영상 찾는 중"
                    if (tweetId != null && !sound) fetchTweet(item, tweetId) else fetchSite(item)
                }
                item.state = "저장됨 ${item.files.size}개"
                item.progress = null
                item.busy = false
                persist()
                toast("${item.files.size}개를 저장했습니다" + if (item.partial) ". $PARTIAL" else "")
            } catch (e: CancellationException) {
                item.fail("받기를 취소했습니다")
                persist()
                throw e
            } catch (e: Exception) {
                item.fail(e.message ?: "알 수 없는 오류")
                persist()
                toast(item.state)
            } finally {
                if (items.none { it.busy }) KeepAliveService.stop(app)
            }
        }
        return true
    }

    private suspend fun fetchTweet(item: Item, tweetId: String) {
        val found = extractor.extract(tweetId)
        item.title = listOfNotNull(found.author?.let { "@$it" }, found.text?.replace('\n', ' ')).joinToString("  ")
            .ifEmpty { item.title }
        val count = found.videos.size + found.photos.size
        found.videos.forEachIndexed { i, video ->
            if (i < item.files.size) return@forEachIndexed
            item.state = if (count == 1) "받는 중" else "받는 중 ${i + 1}/$count"
            item.files += downloads.save(downloads.name(tweetId, found.author, i), video) {
                item.progress = (i + it) / count
            }
            persist()
        }
        found.photos.forEachIndexed { n, photo ->
            val i = found.videos.size + n
            if (i < item.files.size) return@forEachIndexed
            item.state = if (count == 1) "받는 중" else "받는 중 ${i + 1}/$count"
            item.files += downloads.savePhoto(downloads.name(tweetId, found.author, i), photo)
            item.progress = (i + 1f) / count
            persist()
        }
    }

    private suspend fun fetchSite(item: Item) {
        val listener = object : SiteEngine.Listener {
            override fun state(text: String) { item.state = text }
            override fun title(text: String) { item.title = text }
            override fun progress(fraction: Float?) { item.progress = fraction }
        }
        val had = item.files
        item.partial = sites.download(item.url, if (fullQuality) null else 1080, item.sound, listener) { files ->
            // All or none, so that trying again does not save some of them twice.
            val all = mutableListOf<Uri>()
            val new = mutableListOf<Uri>()
            var saved = false
            try {
                files.forEach { f -> all += had.firstOrNull { downloads.same(it, f.file) } ?: downloads.save(f).also { new += it } }
                saved = true
            } finally { if (!saved) new.forEach(downloads::delete) }
            item.files = all
        }
        if (item.partial) item.files = (had + item.files).distinct()
    }

    fun clear() { items.removeAll { !it.busy }; persist() }

    fun remove(item: Item) { items.remove(item); persist() }

    private fun Item.fail(message: String) {
        state = message
        progress = null
        busy = false
        failed = true
    }

    private fun toast(text: String) = Toast.makeText(app, text, Toast.LENGTH_SHORT).show()

    private fun persist() {
        val arr = JSONArray()
        for (item in items) {
            arr.put(JSONObject().apply {
                put("url", item.url)
                put("tweetId", item.tweetId ?: JSONObject.NULL)
                put("title", item.title)
                // Read again only when the app was killed in the middle.
                put("state", if (item.busy) "받는 중에 앱이 꺼졌습니다. 다시 시도해 주세요" else item.state)
                put("failed", item.failed || item.busy)
                put("partial", item.partial)
                put("sound", item.sound)
                put("files", JSONArray(item.files.map { it.toString() }))
            })
        }
        prefs.edit { putString(HISTORY, arr.toString()) }
    }

    private fun restore() {
        val json = prefs.getString(HISTORY, null) ?: return
        val arr = runCatching { JSONArray(json) }.getOrNull() ?: return
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val url = o.optString("url").ifEmpty { continue }
            val tweetId = o.opt("tweetId")?.takeIf { it != JSONObject.NULL }?.toString()
            val item = Item(url, tweetId, o.optBoolean("sound", false)).apply {
                title = o.optString("title", url)
                state = o.optString("state", "")
                failed = o.optBoolean("failed", false)
                partial = o.optBoolean("partial", false)
                busy = false
                files = o.optJSONArray("files")?.let { a ->
                    (0 until a.length()).mapNotNull { idx -> runCatching { Uri.parse(a.getString(idx)) }.getOrNull() }
                } ?: emptyList()
            }
            items.add(item)
        }
    }

    companion object {
        const val PARTIAL = "일부는 받지 못했습니다"
        private const val FULL = "full"
        private const val SOUND = "sound"
        private const val HISTORY = "history"
        private var instance: Work? = null

        /** Main thread only. */
        fun get(context: Context): Work = instance ?: Work(context.applicationContext).also { it.restore(); instance = it }
    }
}
