package com.h4ru.magpie.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.h4ru.magpie.Links
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject

class Item(val url: String, val sound: Boolean = false) {
    var title by mutableStateOf<String?>(null)
    var state by mutableStateOf("")
    var progress by mutableStateOf<Float?>(null)
    var files by mutableStateOf<List<File>>(emptyList())
    var error by mutableStateOf<String?>(null)
    /** Some of the post did not come. */
    var partial by mutableStateOf(false)
    var running by mutableStateOf(false)
    var job: Job? = null
}

/** The download list, kept between runs. Each download is its own yt-dlp process. */
object Work {
    val items = mutableStateListOf<Item>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val slots = Semaphore(3) // sites block who asks for much at once
    private val file = File(Paths.data, "history.json")

    fun add(text: String): Boolean {
        val links = Links.list(text)
        links.forEach { add(Item(it, Settings.sound)) }
        return links.isNotEmpty()
    }

    fun add(item: Item) { items.add(0, item); start(item) }

    fun start(item: Item) {
        item.error = null
        item.state = "차례 기다리는 중"
        item.running = true
        save()
        item.job = scope.launch {
            try {
                val got = slots.withPermit {
                    Engine.download(item.url, object : Engine.Listener {
                        override fun state(text: String) { item.state = text }
                        override fun title(text: String) { item.title = text }
                        override fun progress(fraction: Float?) { item.progress = fraction }
                    }, item.sound, item.files)
                }
                item.files = if (got.partial) (item.files + got.files).distinct() else got.files
                item.partial = got.partial
            } catch (e: CancellationException) {
                item.error = "받기를 취소했습니다"
            } catch (e: DownloadException) {
                item.error = e.message
            } catch (e: Exception) {
                e.printStackTrace()
                item.error = "받지 못했습니다: ${e.message}"
            } finally {
                item.running = false
                item.progress = null
                save()
            }
        }
    }

    fun remove(item: Item) { items.remove(item); save() }

    fun clear() { items.removeAll { !it.running }; save() }

    fun cancelAll() = items.forEach { it.job?.cancel() }

    @Synchronized private fun save() {
        val all = JSONArray(items.toList().map { i ->
            JSONObject().put("url", i.url).put("sound", i.sound).put("title", i.title).put("partial", i.partial)
                // Read again only when the app was closed in the middle.
                .put("error", if (i.running) "받는 중에 앱이 꺼졌습니다. 다시 시도해 주세요" else i.error)
                .put("files", JSONArray(i.files.map { it.path }))
        })
        runCatching {
            // Moved into place whole: a computer that goes off in the middle must not cost the list.
            val part = Paths.privately(File(Paths.data, "history.json.part"), all.toString().toByteArray())
            Files.move(part.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }.onFailure { System.err.println("history: ${it.message}") }
    }

    fun restore() {
        val all = runCatching { JSONArray(file.readText()) }.getOrNull() ?: return
        items.addAll(all.filterIsInstance<JSONObject>().filter { it.optString("url").isNotEmpty() }.map { o ->
            Item(o.getString("url"), o.optBoolean("sound")).apply {
                title = o.optString("title").ifEmpty { null }
                error = o.optString("error").ifEmpty { null }
                partial = o.optBoolean("partial")
                files = o.optJSONArray("files")?.map { File(it.toString()) }.orEmpty()
            }
        })
    }

    /** While the setting is on, downloads links that get copied. Other text with a link in it is left alone. */
    suspend fun watchClipboard() {
        var last: String? = null
        var was = false
        while (true) {
            if (Settings.clip) {
                val text = runCatching { Toolkit.getDefaultToolkit().systemClipboard.getData(DataFlavor.stringFlavor) as String }.getOrNull()
                // What was there before is not news.
                if (was && text != null && text != last && text.length < 20_000 && Regex("https?://", RegexOption.IGNORE_CASE).matchesAt(text.trimStart(), 0)) {
                    Links.list(text).filter { l -> items.none { it.url == l } }.forEach { add(Item(it, Settings.sound)) }
                }
                if (text != null) last = text
            }
            was = Settings.clip
            delay(1000)
        }
    }
}
