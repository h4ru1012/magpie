package com.h4ru.magpie.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.decodeToImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.h4ru.magpie.Links
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.io.File
import javax.swing.JFileChooser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun main(args: Array<String>) {
    if (args.firstOrNull() == "--get") return getFromCommandLine(args.drop(1))
    if (args.firstOrNull() == "--login") {
        val login = args.getOrNull(1)?.let(Login::of) ?: return println("사이트: " + Login.all.joinToString { it.domain })
        println("${login.label} 로그인 창을 엽니다. 로그인되면 저절로 닫힙니다")
        return println(kotlinx.coroutines.runBlocking { BrowserLogin.login(login) })
    }
    // Left over from a run that was killed. A day is longer than any download still going.
    Paths.work.listFiles().orEmpty().filter { System.currentTimeMillis() - it.lastModified() > 86_400_000L }.forEach { it.deleteRecursively() }
    application {
        Window(
            onCloseRequest = { Work.cancelAll(); Updater.onExit(); exitApplication() },
            state = rememberWindowState(size = DpSize(560.dp, 760.dp)),
            title = Paths.appName,
            icon = remember { BitmapPainter(Item::class.java.getResourceAsStream("/magpie.png")!!.readAllBytes().decodeToImageBitmap()) },
        ) {
            val dark = isSystemInDarkTheme()
            val colors = if (dark) darkColorScheme(
                primary = Color(0xFFE0E0E0), secondary = Color(0xFF5B8FFF),
                background = Color(0xFF1A1A1A), surface = Color(0xFF242424),
                onBackground = Color(0xFFE0E0E0), onSurface = Color(0xFFE0E0E0),
                error = Color(0xFFEF5350),
            ) else lightColorScheme(primary = Color(0xFF111111), secondary = Color(0xFF2F6BFF))
            MaterialTheme(colorScheme = colors) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Screen() }
            }
        }
        LaunchedEffect(Unit) { Updater.watch() }
    }
    // Do not wait for a download thread: the installer may be waiting for this process to end.
    kotlin.system.exitProcess(0)
}

/** `Magpie --get <link>...`: downloads without a window and prints what happens. */
private fun getFromCommandLine(links: List<String>) {
    var failed = false
    kotlinx.coroutines.runBlocking {
        for (link in links) {
            val url = Links.first(link) ?: run { println("링크가 아닙니다: $link"); failed = true; null } ?: continue
            var last = ""
            try {
                val files = Engine.download(url, object : Engine.Listener {
                    override fun state(text: String) { if (text != last) { last = text; println(text) } }
                    override fun title(text: String) = println("제목: $text")
                    override fun progress(fraction: Float?) {}
                })
                files.forEach { println("저장: ${it.path} (${it.length()} bytes)") }
            } catch (e: DownloadException) {
                println("실패: ${e.message}"); failed = true
            }
        }
    }
    if (failed) kotlin.system.exitProcess(1)
}

class Item(val url: String) {
    var title by mutableStateOf<String?>(null)
    var state by mutableStateOf("대기 중")
    var progress by mutableStateOf<Float?>(null)
    var files by mutableStateOf<List<File>>(emptyList())
    var error by mutableStateOf<String?>(null)
    var running by mutableStateOf(false)
    var job: Job? = null
}

/** The downloads of this run. Each one is its own yt-dlp process. */
object Work {
    val items = mutableStateListOf<Item>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun add(text: String): Boolean {
        val url = Links.first(text) ?: return false
        start(Item(url).also { items.add(0, it) })
        return true
    }

    fun start(item: Item) {
        item.error = null
        item.running = true
        item.job = scope.launch {
            try {
                item.files = Engine.download(item.url, object : Engine.Listener {
                    override fun state(text: String) { item.state = text }
                    override fun title(text: String) { item.title = text }
                    override fun progress(fraction: Float?) { item.progress = fraction }
                })
                item.state = "저장했습니다"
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
            }
        }
    }

    fun cancelAll() = items.forEach { it.job?.cancel() }
}

@Composable
fun Screen() {
    var link by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var best by remember { mutableStateOf(Settings.best) }
    var saveDir by remember { mutableStateOf(Settings.saveDir) }
    var logins by remember { mutableIntStateOf(0) } // bumped to re-read login state
    var engine by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var site by remember { mutableStateOf("") }
    var loggingIn by remember { mutableStateOf(false) }
    var firefox by remember { mutableStateOf(Settings.firefox) }

    LaunchedEffect(Unit) {
        runCatching { Tools.ensure { text, p -> engine = if (text.isEmpty()) null else text + (p?.let { " ${(it * 100).toInt()}%" } ?: "") } }
            .onFailure { engine = "받기 엔진을 준비하지 못했습니다: ${it.message}" }
    }

    fun submit() {
        message = if (Work.add(link)) { link = ""; null } else "링크를 찾지 못했습니다"
    }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(Paths.appName, fontSize = 22.sp, style = MaterialTheme.typography.titleLarge)
            Updater.version?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)) }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = link,
                onValueChange = { link = it },
                placeholder = { Text("X·유튜브·인스타 등 사진·영상 링크") },
                singleLine = true,
                modifier = Modifier.weight(1f).onPreviewKeyEvent {
                    if (it.key == Key.Enter && it.type == KeyEventType.KeyDown) { submit(); true } else false
                },
            )
            TextButton(onClick = {
                val clip = runCatching { Toolkit.getDefaultToolkit().systemClipboard.getData(DataFlavor.stringFlavor) as String }.getOrNull()
                if (clip != null) { link = clip; submit() }
            }) { Text("붙여넣고 받기") }
            Button(onClick = ::submit) { Text("받기") }
        }
        message?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }

        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FilterChip(selected = best, onClick = { best = !best; Settings.best = best },
                label = { Text(if (best) "최고 화질 (4K까지)" else "1080p까지") })
            logins.let { _ ->
                (Login.all + Login.customs()).forEach { l ->
                    val on = l.loggedIn
                    FilterChip(selected = on, enabled = on || !loggingIn, onClick = {
                        if (on) { Paths.cookieFile(l.domain).delete(); logins++ } else { loggingIn = true; openLogin(l, { note = it }) { logins++; loggingIn = false } }
                    }, label = { Text(if (on) "${l.label} 로그아웃" else "${l.label} 로그인") })
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(site, { site = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text("다른 사이트 로그인 (예: vimeo.com)") })
            TextButton(enabled = !loggingIn && site.isNotBlank(), onClick = {
                val host = com.h4ru.magpie.Links.site(site)
                if (host == null) note = "사이트 주소를 확인해 주세요"
                else { loggingIn = true; openLogin(Login.forUrl("https://$host/") ?: Login.custom(host), { note = it }) { logins++; loggingIn = false; site = "" } }
            }) { Text("로그인 창 열기") }
        }
        FilterChip(selected = firefox, onClick = { firefox = !firefox; Settings.firefox = firefox },
            label = { Text("Firefox 로그인 쓰기 (여기서 로그인 안 한 사이트)") })
        FilterChip(selected = false, onClick = {
            chooseCookies()?.let { f ->
                val got = runCatching { BrowserLogin.import(f) }.getOrDefault(emptyList())
                note = if (got.isEmpty()) "이 파일에는 로그인 정보가 없습니다" else got.joinToString { it.label } + " 로그인을 불러왔습니다. 내보낸 파일은 지워도 됩니다"
                logins++
            }
        }, label = { Text("쿠키 파일(cookies.txt) 불러오기") })
        note?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.secondary) }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("저장: ${saveDir.path}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            TextButton(onClick = { chooseDir(saveDir)?.let { saveDir = it; Settings.saveDir = it } }) { Text("바꾸기") }
            TextButton(onClick = { open(saveDir.apply { mkdirs() }) }) { Text("폴더 열기") }
        }
        Updater.ready?.let { r ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("새 버전 ${r.version} 준비됨" + if (r.notes.isEmpty()) "" else ": ${r.notes}", fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                TextButton(enabled = Work.items.none { it.running }, onClick = { Updater.restart() }) { Text("다시 시작해서 업데이트") }
            }
        }
        engine?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.secondary) }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
            items(Work.items, key = { it.hashCode() }) { ItemCard(it) }
        }
    }
}

@Composable
fun ItemCard(item: Item) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(item.title ?: item.url, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
            if (item.title != null) Text(item.url, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f))
            when {
                item.running -> {
                    Text(item.state + (item.progress?.let { " ${(it * 100).toInt()}%" } ?: ""), fontSize = 12.sp)
                    item.progress?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth()) }
                        ?: LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                item.error != null -> Text(item.error!!, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                else -> Text("${item.state} (${item.files.size}개)", fontSize = 12.sp, color = Color(0xFF4CAF50))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (item.running) TextButton(onClick = { item.job?.cancel() }) { Text("취소") }
                if (!item.running && item.error != null) TextButton(onClick = { Work.start(item) }) { Text("다시") }
                item.files.firstOrNull()?.let { f ->
                    TextButton(onClick = { open(f) }) { Text("재생") }
                    TextButton(onClick = { open(f.parentFile) }) { Text("폴더") }
                }
                Spacer(Modifier.width(0.dp))
                if (!item.running) TextButton(onClick = { Work.items.remove(item) }) { Text("목록에서 지우기") }
            }
        }
    }
}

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
        message(when (val r = BrowserLogin.login(login)) {
            BrowserLogin.Result.Done -> if (any) "${login.label} 로그인 정보를 저장했습니다" else "${login.label} 로그인했습니다"
            BrowserLogin.Result.Closed -> "${login.label} 로그인이 되지 않은 채 창이 닫혔습니다"
            is BrowserLogin.Result.Failed -> r.reason + if (Settings.firefox) "" else ". 아래 'Firefox 로그인 쓰기'를 켜면 Firefox 에 로그인된 상태를 씁니다"
        })
        done()
    }
}
