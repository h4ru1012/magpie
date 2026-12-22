package com.h4ru.magpie

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.Size
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.h4ru.magpie.ui.Action
import com.h4ru.magpie.ui.DownloadRow
import com.h4ru.magpie.ui.EmptyHint
import com.h4ru.magpie.ui.Header
import com.h4ru.magpie.ui.LinkBar
import com.h4ru.magpie.ui.LocalPalette
import com.h4ru.magpie.ui.MagpieTheme
import com.h4ru.magpie.ui.SettingRow
import com.h4ru.magpie.ui.SettingSwitch
import com.h4ru.magpie.ui.SettingTitle
import com.h4ru.magpie.ui.SiteField
import com.h4ru.magpie.ui.Status
import com.h4ru.magpie.ui.UpdateBanner
import com.h4ru.magpie.ui.rememberListState
import com.h4ru.magpie.ui.sizeText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        enableEdgeToEdge() // picks dark or light status bar icons again
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    override fun onResume() {
        super.onResume()
        refreshLogins()
        Updater.back()
        Updater.check(this)
    }

    private fun refreshLogins() {
        loggedIn = Session.loggedIn()
        siteLogins = Site.entries.filter(Session::loggedIn).toSet()
    }

    private fun receive(intent: Intent) {
        // Opened from the recent apps, the activity gets the link it was once started with again.
        if (intent.action != Intent.ACTION_SEND || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        work.add(intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty()) // styled text is not a String
    }

    private fun play(uri: Uri) {
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, contentResolver.getType(uri) ?: "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try { startActivity(view) } catch (_: Exception) { toast("열 수 있는 앱이 없습니다") }
    }

    private fun share(uris: List<Uri>) {
        val types = uris.map { (contentResolver.getType(it) ?: "video/mp4").substringBefore('/') }.distinct()
        val send = (if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
            else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris)))
            .setType(if (types.size == 1) types[0] + "/*" else "*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // The receiving app may only read what is in the clip.
        send.clipData = ClipData.newRawUri(null, uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
        startActivity(Intent.createChooser(send, null))
    }

    private fun toast(text: String) = Toast.makeText(applicationContext, text, Toast.LENGTH_SHORT).show()

    /** What the list shows of saved files: the first one's picture and the size of all. */
    private class Preview(val picture: Bitmap?, val bytes: Long)

    private fun preview(files: List<Uri>) = Preview(
        files.firstNotNullOfOrNull { runCatching { contentResolver.loadThumbnail(it, Size(192, 192), null) }.getOrNull() },
        files.sumOf { uri ->
            runCatching {
                contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { if (it.moveToFirst()) it.getLong(0) else 0L }
            }.getOrNull() ?: 0L
        },
    )

    @Composable
    private fun Screen() = MagpieTheme(isSystemInDarkTheme()) {
        var url by remember { mutableStateOf("") }
        var settings by remember { mutableStateOf(false) }
        fun submit() { if (work.add(url)) url = "" }

        // Includes the keyboard, so the bar at the bottom stays above it.
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Header(getString(R.string.app_name), work.items.size) { settings = true }
            Updater.found?.let { r ->
                val text = Updater.state ?: ("새 버전 ${r.version}" + if (r.notes.isEmpty()) "" else ": ${r.notes}")
                UpdateBanner(text, "업데이트", !Updater.busy && work.items.none { it.busy }) { Updater.install(this@MainActivity) }
            }
            if (work.items.isEmpty()) EmptyHint(Modifier.weight(1f), "다른 앱에서 공유해도 됩니다")
            else LazyColumn(Modifier.weight(1f).fillMaxWidth(), rememberListState(work.items.firstOrNull())) { items(work.items, key = { System.identityHashCode(it) }) { ItemRow(it) } }
            LinkBar(url, { url = it }, if (work.sound) "링크 (소리만)" else "링크", "붙여넣기", {
                val clip = getSystemService(ClipboardManager::class.java).primaryClip
                url = clip?.getItemAt(0)?.coerceToText(this@MainActivity)?.toString().orEmpty()
            }, ::submit)
        }
        // Leaving must not kill the activity while the hidden page is loading.
        BackHandler { moveTaskToBack(true) }
        if (settings) SettingsSheet { settings = false }
    }

    @Composable
    private fun ItemRow(item: Item) {
        val seen by produceState<Preview?>(null, item.files) {
            if (item.files.isNotEmpty()) value = withContext(Dispatchers.IO) { preview(item.files) }
        }
        val status = if (item.busy) Status.Busy else if (item.failed) Status.Failed else Status.Done
        val bytes = seen?.bytes ?: 0
        val detail = when {
            item.busy -> item.state + item.progress?.let { " ${(it * 100).toInt()}%" }.orEmpty()
            item.failed || bytes == 0L -> item.state
            else -> (if (item.sound) "소리 · " else "") + (if (item.partial) "${Work.PARTIAL} · " else "") + (if (item.files.size > 1) "${item.files.size}개 · " else "") + sizeText(bytes)
        }
        DownloadRow(
            item.title, item.url, detail, status, item.progress, remember(seen) { seen?.picture?.asImageBitmap() },
            onOpen = item.files.firstOrNull()?.let { { play(it) } },
            onCancel = { item.job?.cancel() },
            onRetry = { work.add(item.url, item.sound) },
            actions = if (item.busy) emptyList() else buildList {
                if (item.failed || item.partial) add(Action(if (item.failed) "다시 시도" else "빠진 것 다시 받기") { work.add(item.url, item.sound) })
                item.files.forEachIndexed { i, uri -> add(Action(if (item.files.size == 1) "열기" else "열기 ${i + 1}") { play(uri) }) }
                if (item.files.isNotEmpty()) add(Action("공유") { share(item.files) })
                if (!item.sound && item.files.any { "/video/" in it.path.orEmpty() }) add(Action("소리만 받기") { work.add(item.url, true) })
                add(Action("목록에서 지우기") { work.remove(item) })
            },
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun SettingsSheet(onClose: () -> Unit) {
        ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = LocalPalette.current.back) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
                Text("설정", Modifier.padding(horizontal = 20.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                SettingTitle("받기")
                SettingSwitch("최고 화질", if (work.fullQuality) "4K까지 받습니다" else "1080p까지 받습니다", work.fullQuality, work::toggleQuality)
                SettingSwitch("소리만 받기", "영상 대신 소리 파일로 저장합니다", work.sound, work::toggleSound)
                SettingRow("받은 목록 비우기", "파일은 남습니다", enabled = work.items.any { !it.busy }) { work.clear() }
                SettingTitle("로그인")
                SettingRow("X", if (loggedIn) "로그인됨" else "로그인", good = loggedIn) { startActivity(WebActivity.login(this@MainActivity)) }
                if (loggedIn) SettingRow("X 민감한 콘텐츠 설정") { startActivity(WebActivity.sensitive(this@MainActivity)) }
                Site.entries.forEach { site ->
                    val on = site in siteLogins
                    SettingRow(site.label, if (on) "로그인됨" else "로그인", good = on) { startActivity(WebActivity.login(this@MainActivity, site)) }
                }
                var site by remember { mutableStateOf("") }
                SiteField(site, { site = it }, true) {
                    val host = Links.site(site)
                    if (host == null) toast("사이트 주소를 확인해 주세요") else startActivity(WebActivity.any(this@MainActivity, host))
                }
                // Always there: logins to other sites cannot be told from their cookies.
                SettingRow("모두 로그아웃", bad = true) { Session.logout { refreshLogins(); toast("로그아웃했습니다") } }
                SettingTitle("버전 " + Updater.version(this@MainActivity))
            }
        }
    }
}
