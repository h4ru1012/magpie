package com.h4ru.magpie

import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** One shared tweet. */
class Item(val tweetId: String) {
    var title by mutableStateOf("트윗 $tweetId")
    var state by mutableStateOf("영상 찾는 중")
    var progress by mutableStateOf<Float?>(null)
    var busy by mutableStateOf(true)
    var failed by mutableStateOf(false)
    var files by mutableStateOf<List<Uri>>(emptyList())
}

/** Test UI. The real design replaces [Screen]; everything below it stays. */
class MainActivity : ComponentActivity() {
    private lateinit var extractor: Extractor
    private lateinit var downloads: Downloads
    private val items = mutableStateListOf<Item>()
    private var loggedIn by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val root = FrameLayout(this)
        extractor = Extractor(root)
        downloads = Downloads(this)
        val match = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        root.addView(ComposeView(this).apply { setContent { Screen() } }, match)
        setContentView(root, match)
        if (savedInstanceState == null) receive(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    override fun onResume() {
        super.onResume()
        loggedIn = Session.loggedIn()
    }

    private fun receive(intent: Intent) {
        if (intent.action == Intent.ACTION_SEND) intent.getStringExtra(Intent.EXTRA_TEXT)?.let(::add)
    }

    private fun add(text: String): Boolean {
        val id = TweetParser.tweetId(text)
        if (id == null) {
            toast("트윗 링크가 아닙니다")
            return false
        }
        if (items.any { it.tweetId == id && it.busy }) return true
        items.removeAll { it.tweetId == id && it.failed }
        val item = Item(id)
        items.add(0, item)
        fetch(item)
        return true
    }

    private fun fetch(item: Item) {
        KeepAliveService.start(this)
        lifecycleScope.launch {
            try {
                val found = extractor.extract(item.tweetId)
                item.title = listOfNotNull(found.author?.let { "@$it" }, found.text?.replace('\n', ' ')).joinToString("  ")
                    .ifEmpty { item.title }
                val count = found.videos.size
                found.videos.forEachIndexed { i, video ->
                    item.state = if (count == 1) "받는 중" else "받는 중 ${i + 1}/$count"
                    item.files += downloads.save(downloads.name(item.tweetId, found.author, i), video) {
                        item.progress = (i + it) / count
                    }
                }
                item.state = "저장됨 ${count}개 · Movies/Magpie"
                item.progress = null
                item.busy = false
                toast("영상 ${count}개를 저장했습니다")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                item.fail(e.message ?: "알 수 없는 오류")
                toast(item.state)
            } finally {
                if (items.none { it.busy }) KeepAliveService.stop(this@MainActivity)
            }
        }
    }

    private fun Item.fail(message: String) {
        state = message
        progress = null
        busy = false
        failed = true
    }

    private fun play(uri: Uri) {
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try { startActivity(view) } catch (_: Exception) { toast("영상을 열 앱이 없습니다") }
    }

    private fun toast(text: String) = Toast.makeText(applicationContext, text, Toast.LENGTH_SHORT).show()

    @Composable
    private fun Screen() {
        MaterialTheme(if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
            Surface(Modifier.fillMaxSize()) {
                var url by remember { mutableStateOf("") }
                Column(Modifier.safeDrawingPadding().padding(16.dp), Arrangement.spacedBy(12.dp)) {
                    Text("Magpie (테스트)", style = MaterialTheme.typography.titleLarge)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (loggedIn) "X 로그인됨" else "로그인 안 됨", Modifier.weight(1f))
                        if (loggedIn) {
                            TextButton({ startActivity(WebActivity.sensitive(this@MainActivity)) }) { Text("민감한 콘텐츠 설정") }
                            TextButton({ Session.logout { loggedIn = Session.loggedIn() } }) { Text("로그아웃") }
                        } else {
                            TextButton({ startActivity(WebActivity.login(this@MainActivity)) }) { Text("로그인") }
                        }
                    }
                    OutlinedTextField(
                        url, { url = it }, Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("트윗 링크") },
                        trailingIcon = {
                            TextButton({
                                val clip = getSystemService(ClipboardManager::class.java).primaryClip
                                url = clip?.getItemAt(0)?.coerceToText(this@MainActivity)?.toString().orEmpty()
                            }) { Text("붙여넣기") }
                        },
                    )
                    Button({ if (add(url)) url = "" }, Modifier.fillMaxWidth(), enabled = url.isNotBlank()) { Text("받기") }
                    Text("X 앱에서 공유 → Magpie를 눌러도 됩니다", style = MaterialTheme.typography.bodySmall)
                    LazyColumn { items(items) { Row(it) } }
                }
                // Leaving must not kill the activity while the hidden page is loading.
                BackHandler { moveTaskToBack(true) }
            }
        }
    }

    @Composable
    private fun Row(item: Item) {
        Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), Arrangement.spacedBy(6.dp)) {
            Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                item.state, style = MaterialTheme.typography.bodySmall,
                color = if (item.failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (item.busy) {
                val p = item.progress
                if (p == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else LinearProgressIndicator({ p }, Modifier.fillMaxWidth())
            }
            Row {
                if (item.failed) TextButton({ add("https://x.com/i/status/${item.tweetId}") }) { Text("다시 시도") }
                else if (!item.busy) item.files.forEachIndexed { i, uri ->
                    TextButton({ play(uri) }) { Text(if (item.files.size == 1) "재생" else "재생 ${i + 1}") }
                }
            }
        }
        HorizontalDivider()
    }
}
