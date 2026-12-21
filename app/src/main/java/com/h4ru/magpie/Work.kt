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

/** One shared link. [tweetId] is set for X; everything else goes to [SiteEngine]. */
class Item(val url: String, val tweetId: String?) {
    var job: Job? = null
    var title by mutableStateOf(url)
    var state by mutableStateOf("사진·영상 찾는 중")
    var progress by mutableStateOf<Float?>(null)
    var busy by mutableStateOf(true)
    var failed by mutableStateOf(false)
    var files by mutableStateOf<List<Uri>>(emptyList())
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

    var fullQuality by mutableStateOf(prefs.getBoolean(FULL, false))
        private set

    fun toggleQuality() {
        fullQuality = !fullQuality
        prefs.edit { putBoolean(FULL, fullQuality) }
    }

    fun add(text: String): Boolean {
        val tweetId = TweetParser.tweetId(text)
        val url = if (tweetId != null) "https://x.com/i/status/$tweetId" else Links.first(text)
        if (url == null) {
            toast("링크를 찾을 수 없습니다")
            return false
        }
        if (items.any { it.url == url && it.busy }) return true
        items.removeAll { it.url == url && it.failed }
        val item = Item(url, tweetId)
        items.add(0, item)
        KeepAliveService.start(app)
        item.job = scope.launch {
            try {
                if (tweetId != null) fetchTweet(item, tweetId) else fetchSite(item)
                item.state = "저장됨 ${item.files.size}개"
                item.progress = null
                item.busy = false
                toast("${item.files.size}개를 저장했습니다")
            } catch (e: CancellationException) {
                item.fail("받기를 취소했습니다")
                throw e
            } catch (e: Exception) {
                item.fail(e.message ?: "알 수 없는 오류")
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
            item.state = if (count == 1) "받는 중" else "받는 중 ${i + 1}/$count"
            item.files += downloads.save(downloads.name(tweetId, found.author, i), video) {
                item.progress = (i + it) / count
            }
        }
        found.photos.forEachIndexed { n, photo ->
            val i = found.videos.size + n
            item.state = if (count == 1) "받는 중" else "받는 중 ${i + 1}/$count"
            item.files += downloads.savePhoto(downloads.name(tweetId, found.author, i), photo)
            item.progress = (i + 1f) / count
        }
    }

    private suspend fun fetchSite(item: Item) {
        val listener = object : SiteEngine.Listener {
            override fun state(text: String) { item.state = text }
            override fun title(text: String) { item.title = text }
            override fun progress(fraction: Float?) { item.progress = fraction }
        }
        sites.download(item.url, if (fullQuality) null else 1080, listener) { files ->
            files.forEach { item.files += downloads.save(it) }
        }
    }

    private fun Item.fail(message: String) {
        state = message
        progress = null
        busy = false
        failed = true
    }

    private fun toast(text: String) = Toast.makeText(app, text, Toast.LENGTH_SHORT).show()

    companion object {
        private const val FULL = "full"
        private var instance: Work? = null

        /** Main thread only. */
        fun get(context: Context): Work = instance ?: Work(context.applicationContext).also { instance = it }
    }
}
