package com.h4ru.magpie.desktop

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.awtTransferable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.decodeToImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.isTraySupported
import androidx.compose.ui.window.rememberWindowState
import com.h4ru.magpie.DownloadException
import com.h4ru.magpie.Links
import com.h4ru.magpie.ui.*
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
import kotlinx.coroutines.delay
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
    if (Local.shown()) return
    thread(isDaemon = true) { BrowserLogin.removeOld() }
    Desk.lib.restore()
    Desk.lib.resume()
    application {
        val prefs = Desk.lib.prefs
        var open by remember { mutableStateOf(true) }
        var front by remember { mutableIntStateOf(0) } // bumped to come to the front
        val icon = remember { BitmapPainter(Desk::class.java.getResourceAsStream("/magpie.png")!!.readAllBytes().decodeToImageBitmap()) }
        fun show() { open = true; front++ }
        fun quit() { Desk.lib.close(); Updater.onExit(); exitApplication() }
        if (prefs.tray && isTraySupported) Tray(icon, tooltip = Paths.appName, onAction = ::show) {
            Item("열기", onClick = ::show)
            Item("끝내기", onClick = ::quit)
        }
        Window(
            onCloseRequest = { if (prefs.tray && isTraySupported) { Desk.quiet?.invoke(); open = false } else quit() },
            state = rememberWindowState(size = DpSize(560.dp, 760.dp)), visible = open, title = Paths.appName, icon = icon,
        ) {
            MagpieTheme(isSystemInDarkTheme()) { Box(Modifier.fillMaxSize().dragAndDropTarget({ true }, remember { Dropped })) { Screen() } }
            LaunchedEffect(Unit) { showInTaskbar(window) }
            LaunchedEffect(front) { if (front > 0) { if (window.isMinimized) window.isMinimized = false; window.toFront(); window.requestFocus() } }
        }
        LaunchedEffect(Unit) { withContext(Dispatchers.IO) { Local.start(::show) { javax.swing.SwingUtilities.invokeLater(::quit) } } }
        LaunchedEffect(Unit) { Updater.watch() }
        LaunchedEffect(Unit) { withContext(Dispatchers.IO) { Desk.watchClipboard(::show) } }
        LaunchedEffect(Unit) { while (true) { withContext(Dispatchers.Default) { Desk.lib.autoBackup(); Desk.lib.subs.look() }; delay(10 * 60_000L) } }
    }
    // Do not wait for a download thread: the installer may be waiting for this process to end.
    kotlin.system.exitProcess(0)
}

/** Links dragged here from a browser. */
@OptIn(ExperimentalComposeUiApi::class)
private object Dropped : DragAndDropTarget {
    override fun onDrop(event: DragAndDropEvent): Boolean {
        val data = event.awtTransferable
        val text = runCatching { data.getTransferData(DataFlavor.stringFlavor) as String }.getOrNull() ?: return false
        return Desk.lib.offer(text).also { if (!it) Desk.say("링크를 찾지 못했습니다") }
    }
}

/** How far the downloads are, on the button in the taskbar. It blinks when all are done and the window is not in front. */
private suspend fun showInTaskbar(window: java.awt.Window) {
    val bar = runCatching { Taskbar.getTaskbar() }.getOrNull() ?: return
    var before = -1
    snapshotFlow { Desk.lib.items.filter { it.running }.let { r -> if (r.isEmpty()) -1 else (r.sumOf { (it.progress ?: 0f).toDouble() } / r.size * 100).toInt() } }.collect { now ->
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
                val got = Engine.download(url, object : Listener {
                    override fun state(text: String) { if (text != last) { last = text; println(text) } }
                    override fun title(text: String) = println("제목: $text")
                    override fun progress(fraction: Float?) {}
                    override fun cut(most: Int) = println(Library.cutText(most))
                }, Desk.lib.prefs.want.let { if (sound) it.copy(sound = true) else it })
                got.files.forEach { println("저장: ${it.path} (${it.length()} bytes)") }
                if (got.partial) { println(Library.PARTIAL); failed = true }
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

@Composable
fun Screen() {
    var settings by remember { mutableStateOf(false) }
    var engine by remember { mutableStateOf<String?>(null) }
    val shell = remember { Shell() }

    LaunchedEffect(Unit) {
        runCatching { Tools.ensure { text, p -> engine = if (text.isEmpty()) null else text + (p?.let { " ${(it * 100).toInt()}%" } ?: "") } }
            .onFailure { engine = "받기 엔진을 준비하지 못했습니다: ${it.message}" }
    }
    if (settings) return SettingsPage(shell) { settings = false }

    MainScreen(Desk.lib, shell, Paths.appName, "붙여넣기 버튼을 누르면 바로 받습니다", true, { settings = true }, {
        Updater.ready?.let { r ->
            UpdateBanner("새 버전 ${r.version} 준비됨" + if (r.notes.isEmpty()) "" else ": ${r.notes}", "다시 시작해서 업데이트", Desk.lib.idle) { Updater.restart() }
        }
    }) {
        val p = LocalPalette.current
        engine?.let { Text(it, Modifier.padding(horizontal = 20.dp), color = p.muted, fontSize = 12.sp) }
        Desk.note?.let { Text(it, Modifier.padding(horizontal = 20.dp), color = p.muted, fontSize = 13.sp) }
    }
}

@Composable
private fun SettingsPage(shell: Shell, onBack: () -> Unit) {
    val lib = Desk.lib
    val prefs = lib.prefs
    var saveDir by remember { mutableStateOf(Settings.saveDir) }
    var firefox by remember { mutableStateOf(Settings.firefox) }
    var logins by remember { mutableIntStateOf(0) } // bumped to re-read login state
    var site by remember { mutableStateOf("") }

    fun login(l: Login) { loggingIn = true; openLogin(l, { note = it }) { logins++; loggingIn = false; lib.logins.check() } }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(start = 8.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack) { Icon(Icons.Back, "뒤로", Modifier.size(22.dp)) }
            Text("설정", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        listOfNotNull(note, Desk.note).forEach { Text(it, Modifier.padding(horizontal = 20.dp, vertical = 4.dp), fontSize = 13.sp) }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            SettingTitle("받기")
            WantSettings(prefs)
            SettingSwitch("복사하면 바로 받기", "다른 앱에서 링크를 복사하면 받기 시작합니다", prefs.clip) { prefs.clip = !prefs.clip }
            if (remember { isTraySupported }) SettingSwitch("창을 닫아도 계속 받기", "작업 표시줄 오른쪽 트레이에 남습니다", prefs.tray) { prefs.tray = !prefs.tray }
            SettingSwitch("브라우저 확장에서 받기", "크롬·브레이브·엣지에서 보던 페이지를 바로 보냅니다", prefs.extension) { prefs.extension = !prefs.extension }
            if (prefs.extension) SettingRow("브라우저 확장 설치하기") {
                val dir = Local.unpackExtension()
                Desk.copy(dir.path)
                shell.dialog = {
                    Ask("브라우저 확장 설치하기", "1. 브라우저 주소창에 chrome://extensions 를 엽니다 (브레이브는 brave://extensions).\n2. 오른쪽 위 '개발자 모드'를 켭니다.\n3. '압축해제된 확장 프로그램을 로드합니다'를 누르고 아래 폴더를 고릅니다. 주소는 복사해 두었습니다.\n\n${dir.path}", "폴더 열기", { shell.dialog = null }) { shell.dialog = null; open(dir) }
                }
            }
            SettingRow("저장 폴더 바꾸기", saveDir.path) { chooseDir(saveDir)?.let { saveDir = it; Settings.saveDir = it } }
            SettingRow("저장 폴더 열기") { open(saveDir.apply { mkdirs() }) }
            ListSettings(lib, shell)
            SettingTitle("로그인")
            key(logins) {
                (Login.all + Login.customs()).forEach { l ->
                    val on = l.loggedIn
                    SettingRow(l.label, if (on) "로그인됨 · 로그아웃" else "로그인", good = on, enabled = on || !loggingIn) {
                        if (on) { Paths.cookieFile(l.domain).delete(); logins++; lib.logins.forget(l.domain) } else login(l)
                    }
                }
            }
            if (Login.X.loggedIn) SettingRow("X 북마크·좋아요 받기") { shell.dialog = { SavedOnXDialog(lib) { shell.dialog = null; if (lib.asking.isNotEmpty()) onBack() } } }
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
    Questions(lib)
    shell.dialog?.invoke()
}

// Outside the page: a login window may still be open when the page is left.
private var loggingIn by mutableStateOf(false)
private var note by mutableStateOf<String?>(null)

internal fun open(f: File) {
    runCatching { Desktop.getDesktop().open(f) }.onFailure {
        // Some Linux desktops lack AWT's Desktop support.
        runCatching { ProcessBuilder("xdg-open", f.path).start() }
    }
}

internal fun chooseDir(current: File, title: String = "저장 폴더"): File? {
    val chooser = JFileChooser(current).apply { fileSelectionMode = JFileChooser.DIRECTORIES_ONLY; dialogTitle = title }
    return if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
}

private fun chooseCookies(): File? {
    val chooser = JFileChooser(File(System.getProperty("user.home"), "Downloads")).apply { dialogTitle = "브라우저에서 내보낸 cookies.txt" }
    return if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
}

private val ui = CoroutineScope(SupervisorJob() + Dispatchers.Main)

/** From the main screen, where only [Desk.say] is heard. */
internal fun loginAgain(login: Login) {
    if (loggingIn) return
    loggingIn = true
    openLogin(login, { it?.let(Desk::say) }) { loggingIn = false; Desk.lib.logins.check() }
}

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
