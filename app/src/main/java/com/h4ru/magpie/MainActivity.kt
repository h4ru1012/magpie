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
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Test UI. The real design replaces [Screen]; [Work] stays. */
class MainActivity : ComponentActivity() {
    private lateinit var work: Work
    private lateinit var root: FrameLayout
    private var siteLogins by mutableStateOf<Set<Site>>(emptySet())
    private var loggedIn by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        root = FrameLayout(this)
        work = Work.get(this)
        val match = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        root.addView(ComposeView(this).apply { setContent { Screen() } }, match)
        setContentView(root, match)
        work.extractor.attach(root)
        if (savedInstanceState == null) receive(intent)
    }

    override fun onDestroy() {
        work.extractor.detach(root)
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    override fun onResume() {
        super.onResume()
        refreshLogins()
        Updater.check(this)
    }

    private fun refreshLogins() {
        loggedIn = Session.loggedIn()
        siteLogins = Site.entries.filter(Session::loggedIn).toSet()
    }

    private fun receive(intent: Intent) {
        if (intent.action == Intent.ACTION_SEND) intent.getStringExtra(Intent.EXTRA_TEXT)?.let(work::add)
    }

    private fun play(uri: Uri) {
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, contentResolver.getType(uri) ?: "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try { startActivity(view) } catch (_: Exception) { toast("열 수 있는 앱이 없습니다") }
    }

    private fun toast(text: String) = Toast.makeText(applicationContext, text, Toast.LENGTH_SHORT).show()

    @Composable
    private fun Screen() {
        MaterialTheme(if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
            Surface(Modifier.fillMaxSize()) {
                var url by remember { mutableStateOf("") }
                Column(Modifier.safeDrawingPadding().padding(16.dp), Arrangement.spacedBy(12.dp)) {
                    Text(getString(R.string.app_name) + " " + Updater.version(this@MainActivity), style = MaterialTheme.typography.titleLarge)
                    Updater.found?.let { r ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(Updater.state ?: ("새 버전 ${r.version}" + if (r.notes.isEmpty()) "" else ": ${r.notes}"), Modifier.weight(1f))
                            val downloading = work.items.any { it.busy }
                            TextButton({ Updater.install(this@MainActivity) }, enabled = !Updater.busy && !downloading) { Text("업데이트") }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (loggedIn) "X 로그인됨" else "X 로그인 안 됨", Modifier.weight(1f))
                        if (loggedIn) {
                            TextButton({ startActivity(WebActivity.sensitive(this@MainActivity)) }) { Text("민감한 콘텐츠") }
                            TextButton({ Session.logout { refreshLogins() } }) { Text("모두 로그아웃") }
                        } else {
                            TextButton({ startActivity(WebActivity.login(this@MainActivity)) }) { Text("로그인") }
                        }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                        FilterChip(work.fullQuality, work::toggleQuality, { Text(if (work.fullQuality) "화질: 최고 (4K까지)" else "화질: 1080p까지") })
                        Site.entries.forEach { site ->
                            FilterChip(site in siteLogins, { startActivity(WebActivity.login(this@MainActivity, site)) }, {
                                Text(site.label + if (site in siteLogins) " 로그인됨" else " 로그인")
                            })
                        }
                    }
                    var site by remember { mutableStateOf("") }
                    OutlinedTextField(
                        site, { site = it }, Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("다른 사이트 로그인 (예: vimeo.com)") },
                        trailingIcon = {
                            TextButton({
                                val host = Links.site(site)
                                if (host == null) toast("사이트 주소를 확인해 주세요") else startActivity(WebActivity.any(this@MainActivity, host))
                            }, enabled = site.isNotBlank()) { Text("열기") }
                        },
                    )
                    OutlinedTextField(
                        url, { url = it }, Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("사진·영상 링크 (X, YouTube, Instagram …)") },
                        trailingIcon = {
                            TextButton({
                                val clip = getSystemService(ClipboardManager::class.java).primaryClip
                                url = clip?.getItemAt(0)?.coerceToText(this@MainActivity)?.toString().orEmpty()
                            }) { Text("붙여넣기") }
                        },
                    )
                    Button({ if (work.add(url)) url = "" }, Modifier.fillMaxWidth(), enabled = url.isNotBlank()) { Text("받기") }
                    Text("다른 앱에서 공유 → Magpie를 눌러도 됩니다", style = MaterialTheme.typography.bodySmall)
                    LazyColumn { items(work.items) { Row(it) } }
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
                if (item.failed) TextButton({ work.add(item.url) }) { Text("다시 시도") }
                else if (item.busy) TextButton({ item.job?.cancel() }) { Text("취소") }
                else item.files.take(6).forEachIndexed { i, uri ->
                    TextButton({ play(uri) }) { Text(if (item.files.size == 1) "열기" else "열기 ${i + 1}") }
                }
            }
        }
        HorizontalDivider()
    }
}
