package com.h4ru.magpie.desktop

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.decodeToImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.h4ru.magpie.Links
import com.h4ru.magpie.ui.Action
import com.h4ru.magpie.ui.DownloadRow
import com.h4ru.magpie.ui.EmptyHint
import com.h4ru.magpie.ui.Header
import com.h4ru.magpie.ui.Icons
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
import java.awt.Desktop
import java.awt.Taskbar
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.io.File
import javax.swing.JFileChooser
import kotlin.concurrent.thread
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun main(args: Array<String>) {
    Login.moveOld()
    if (args.firstOrNull() == "--get") return getFromCommandLine(args.drop(1))
    if (args.firstOrNull() == "--login") {
        val login = args.getOrNull(1)?.let(Login::of) ?: return println("사이트: " + Login.all.joinToString { it.domain })
        println("${login.label} 로그인 창을 엽니다. 로그인되면 저절로 닫힙니다")
        return println(kotlinx.coroutines.runBlocking { BrowserLogin.login(login) })
    }
    thread(isDaemon = true) { Paths.removeOld(Settings.saveDir); BrowserLogin.removeOld() }
    Work.restore()
    application {
        Window(
            onCloseRequest = { Work.cancelAll(); Updater.onExit(); exitApplication() },
            state = rememberWindowState(size = DpSize(560.dp, 760.dp)),
            title = Paths.appName,
            icon = remember { BitmapPainter(Item::class.java.getResourceAsStream("/magpie.png")!!.readAllBytes().decodeToImageBitmap()) },
        ) {
            MagpieTheme(isSystemInDarkTheme()) { Screen() }
            LaunchedEffect(Unit) { showInTaskbar(window) }
        }
        LaunchedEffect(Unit) { Updater.watch() }
        LaunchedEffect(Unit) { withContext(Dispatchers.IO) { Work.watchClipboard() } }
    }
    // Do not wait for a download thread: the installer may be waiting for this process to end.
    kotlin.system.exitProcess(0)
}

/** How far the downloads are, on the button in the taskbar. It blinks when all are done and the window is not in front. */
private suspend fun showInTaskbar(window: java.awt.Window) {
    val bar = runCatching { Taskbar.getTaskbar() }.getOrNull() ?: return
    var before = -1
    snapshotFlow { Work.items.filter { it.running }.let { r -> if (r.isEmpty()) -1 else (r.sumOf { (it.progress ?: 0f).toDouble() } / r.size * 100).toInt() } }.collect { now ->
        if (bar.isSupported(Taskbar.Feature.PROGRESS_VALUE_WINDOW)) bar.setWindowProgressValue(window, now)
        if (now < 0 && before >= 0 && !window.isFocused && bar.isSupported(Taskbar.Feature.USER_ATTENTION_WINDOW)) bar.requestWindowUserAttention(window)
        before = now
    }
}

/** `Magpie --get [--sound] <link>...`: downloads without a window and prints what happens. */
private fun getFromCommandLine(args: List<String>) {
    val sound = args.firstOrNull() == "--sound"
    val links = if (sound) args.drop(1) else args
    var failed = false
    kotlinx.coroutines.runBlocking {
        for (link in links) {
            val url = Links.first(link) ?: run { println("링크가 아닙니다: $link"); failed = true; null } ?: continue
            var last = ""
            try {
                val got = Engine.download(url, object : Engine.Listener {
                    override fun state(text: String) { if (text != last) { last = text; println(text) } }
                    override fun title(text: String) = println("제목: $text")
                    override fun progress(fraction: Float?) {}
                }, sound)
                got.files.forEach { println("저장: ${it.path} (${it.length()} bytes)") }
                if (got.partial) { println(PARTIAL); failed = true }
            } catch (e: DownloadException) {
                println("실패: ${e.message}"); failed = true
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                e.printStackTrace()
                println("실패: ${e.message}"); failed = true // the other links may still work
            }
        }
    }
    if (failed) kotlin.system.exitProcess(1)
}

private val VIDEO = setOf("mp4", "mkv", "webm", "mov")
private const val PARTIAL = "일부는 받지 못했습니다"

@Composable
fun Screen() {
    var settings by remember { mutableStateOf(false) }
    var link by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var engine by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        runCatching { Tools.ensure { text, p -> engine = if (text.isEmpty()) null else text + (p?.let { " ${(it * 100).toInt()}%" } ?: "") } }
            .onFailure { engine = "받기 엔진을 준비하지 못했습니다: ${it.message}" }
    }
    if (settings) return SettingsPage { settings = false }

    fun submit() {
        message = if (Work.add(link)) { link = ""; null } else "링크를 찾지 못했습니다"
    }

    Column(Modifier.fillMaxSize()) {
        Header(Paths.appName, Work.items.size) { settings = true }
        Updater.ready?.let { r ->
            UpdateBanner("새 버전 ${r.version} 준비됨" + if (r.notes.isEmpty()) "" else ": ${r.notes}", "다시 시작해서 업데이트", Work.items.none { it.running }) { Updater.restart() }
        }
        if (Work.items.isEmpty()) EmptyHint(Modifier.weight(1f), "붙여넣기 버튼을 누르면 바로 받습니다")
        else LazyColumn(Modifier.weight(1f).fillMaxWidth(), rememberListState(Work.items.firstOrNull())) { items(Work.items, key = { System.identityHashCode(it) }) { ItemRow(it) } }
        val p = LocalPalette.current
        engine?.let { Text(it, Modifier.padding(horizontal = 20.dp), color = p.muted, fontSize = 12.sp) }
        message?.let { Text(it, Modifier.padding(horizontal = 20.dp), color = p.bad, fontSize = 13.sp) }
        LinkBar(link, { link = it; message = null }, if (Settings.sound) "링크 (소리만)" else "링크", "붙여넣고 받기", {
            val clip = runCatching { Toolkit.getDefaultToolkit().systemClipboard.getData(DataFlavor.stringFlavor) as String }.getOrNull()
            if (clip != null) { link = clip; submit() }
        }, ::submit)
    }
}

@Composable
private fun ItemRow(item: Item) {
    val picture by produceState<ImageBitmap?>(null, item.files) { value = item.files.firstNotNullOfOrNull { Thumbs.of(it) } }
    val bytes = remember(item.files) { item.files.sumOf { it.length() } }
    val status = if (item.running) Status.Busy else if (item.error != null) Status.Failed else Status.Done
    val detail = when (status) {
        Status.Busy -> item.state + item.progress?.let { " ${(it * 100).toInt()}%" }.orEmpty()
        Status.Failed -> item.error.orEmpty()
        Status.Done -> if (item.files.none { it.exists() }) "파일을 옮겼거나 지웠습니다" else (if (item.sound) "소리 · " else "") + (if (item.partial) "$PARTIAL · " else "") + (if (item.files.size > 1) "${item.files.size}개 · " else "") + sizeText(bytes)
    }
    DownloadRow(
        item.title ?: item.url, item.url, detail, status, item.progress, picture,
        onOpen = item.files.firstOrNull()?.let { { open(it) } },
        onCancel = { item.job?.cancel() },
        onRetry = { Work.start(item) },
        actions = if (item.running) emptyList() else buildList {
            if (item.error != null || item.partial) add(Action(if (item.error != null) "다시 시도" else "빠진 것 다시 받기") { Work.start(item) })
            item.files.forEachIndexed { i, f -> add(Action(if (item.files.size == 1) "열기" else "열기 ${i + 1}") { open(f) }) }
            item.files.firstOrNull()?.let { f -> add(Action("폴더") { open(f.parentFile) }) }
            if (!item.sound && item.files.any { it.extension.lowercase() in VIDEO }) add(Action("소리만 받기") { Work.add(Item(item.url, true).also { it.title = item.title }) })
            add(Action("목록에서 지우기") { Work.remove(item) })
        },
    )
}

@Composable
private fun SettingsPage(onBack: () -> Unit) {
    var best by remember { mutableStateOf(Settings.best) }
    var saveDir by remember { mutableStateOf(Settings.saveDir) }
    var sound by remember { mutableStateOf(Settings.sound) }
    var clip by remember { mutableStateOf(Settings.clip) }
    var firefox by remember { mutableStateOf(Settings.firefox) }
    var logins by remember { mutableIntStateOf(0) } // bumped to re-read login state
    var site by remember { mutableStateOf("") }

    fun login(l: Login) { loggingIn = true; openLogin(l, { note = it }) { logins++; loggingIn = false } }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(start = 8.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack) { Icon(Icons.Back, "뒤로", Modifier.size(22.dp)) }
            Text("설정", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        note?.let { Text(it, Modifier.padding(horizontal = 20.dp, vertical = 4.dp), fontSize = 13.sp) }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            SettingTitle("받기")
            SettingSwitch("최고 화질", if (best) "4K까지 받습니다" else "1080p까지 받습니다", best) { best = !best; Settings.best = best }
            SettingSwitch("소리만 받기", "영상 대신 소리 파일로 저장합니다", sound) { sound = !sound; Settings.sound = sound }
            SettingSwitch("복사하면 바로 받기", "다른 앱에서 링크를 복사하면 받기 시작합니다", clip) { clip = !clip; Settings.clip = clip }
            SettingRow("저장 폴더 바꾸기", saveDir.path) { chooseDir(saveDir)?.let { saveDir = it; Settings.saveDir = it } }
            SettingRow("저장 폴더 열기") { open(saveDir.apply { mkdirs() }) }
            SettingRow("받은 목록 비우기", "파일은 남습니다", enabled = Work.items.any { !it.running }) { Work.clear() }
            SettingTitle("로그인")
            key(logins) {
                (Login.all + Login.customs()).forEach { l ->
                    val on = l.loggedIn
                    SettingRow(l.label, if (on) "로그인됨 · 로그아웃" else "로그인", good = on, enabled = on || !loggingIn) {
                        if (on) { Paths.cookieFile(l.domain).delete(); logins++ } else login(l)
                    }
                }
            }
            SiteField(site, { site = it }, !loggingIn) {
                val host = Links.site(site)
                if (host == null) note = "사이트 주소를 확인해 주세요"
                else { login(Login.forUrl("https://$host/") ?: Login.custom(host)); site = "" }
            }
            SettingSwitch("Firefox 로그인 쓰기", "여기서 로그인하지 않은 사이트에 씁니다", firefox) { firefox = !firefox; Settings.firefox = firefox }
            SettingRow("쿠키 파일(cookies.txt) 불러오기") {
                chooseCookies()?.let { f ->
                    val got = runCatching { BrowserLogin.import(f) }.getOrDefault(emptyList())
                    note = if (got.isEmpty()) "이 파일에는 로그인 정보가 없습니다" else got.joinToString { it.label } + " 로그인을 불러왔습니다. 내보낸 파일은 지워도 됩니다"
                    logins++
                }
            }
            Updater.version?.let { SettingTitle("버전 $it") }
        }
    }
}

// Outside the page: a login window may still be open when the page is left.
private var loggingIn by mutableStateOf(false)
private var note by mutableStateOf<String?>(null)

private fun open(f: File) {
    runCatching { Desktop.getDesktop().open(f) }.onFailure {
        // Some Linux desktops lack AWT's Desktop support.
        runCatching { ProcessBuilder("xdg-open", f.path).start() }
    }
}

private fun chooseDir(current: File): File? {
    val chooser = JFileChooser(current).apply { fileSelectionMode = JFileChooser.DIRECTORIES_ONLY; dialogTitle = "저장 폴더" }
    return if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
}

private fun chooseCookies(): File? {
    val chooser = JFileChooser(File(System.getProperty("user.home"), "Downloads")).apply { dialogTitle = "브라우저에서 내보낸 cookies.txt" }
    return if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
}

private val ui = CoroutineScope(SupervisorJob() + Dispatchers.Main)

/** Opens the site's login page in a browser window and keeps its cookies, see [BrowserLogin]. */
private fun openLogin(login: Login, message: (String?) -> Unit, done: () -> Unit) {
    ui.launch {
        val any = login.cookie.isEmpty()
        message("${login.label} 로그인 창을 열었습니다. " + if (any) "로그인한 뒤 그 창을 닫아 주세요" else "로그인되면 저절로 닫힙니다")
        try {
            message(when (val r = BrowserLogin.login(login)) {
                BrowserLogin.Result.Done -> if (any) "${login.label} 로그인 정보를 저장했습니다" else "${login.label} 로그인했습니다"
                BrowserLogin.Result.Closed -> "${login.label} 로그인이 되지 않은 채 창이 닫혔습니다"
                is BrowserLogin.Result.Failed -> r.reason + if (Settings.firefox) "" else ". 아래 'Firefox 로그인 쓰기'를 켜면 Firefox 에 로그인된 상태를 씁니다"
            })
        } catch (e: Exception) {
            e.printStackTrace()
            message("${login.label} 로그인하지 못했습니다: ${e.message}")
        } finally { done() } // else no login button works any more
    }
}
