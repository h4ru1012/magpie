package com.h4ru.magpie.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import com.h4ru.magpie.Links
import com.h4ru.magpie.Updates
import com.h4ru.magpie.isMedia
import com.h4ru.magpie.kindOf
import com.h4ru.magpie.ui.Account
import com.h4ru.magpie.ui.Action
import com.h4ru.magpie.ui.backup
import com.h4ru.magpie.ui.importBackup
import com.h4ru.magpie.ui.Got
import com.h4ru.magpie.ui.Host
import com.h4ru.magpie.ui.Item
import com.h4ru.magpie.ui.Kept
import com.h4ru.magpie.ui.Library
import com.h4ru.magpie.ui.Listener
import com.h4ru.magpie.ui.Playback
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.io.File
import javax.swing.JFileChooser
import javax.swing.JOptionPane
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Windows and Linux. */
object Desk : Host {
    override val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val lib = Library(this)
    private val history = File(Paths.data, "history.json")

    /** Said above the link field for a while. */
    var note by mutableStateOf<String?>(null)
        private set
    private var noting: Job? = null

    override fun get(key: String) = Settings.get(key)
    override fun put(key: String, value: String) = Settings.put(key, value)
    override fun readHistory(): String? = runCatching { history.readText() }.getOrNull()

    override fun writeHistory(text: String) {
        runCatching {
            // Moved into place whole: a computer that goes off in the middle must not cost the list.
            val part = Paths.privately(File(Paths.data, "history.json.part"), text.toByteArray())
            Files.move(part.toPath(), history.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }.onFailure { System.err.println("history: ${it.message}") }
    }

    override suspend fun download(item: Item, listener: Listener): Got {
        val got = Engine.download(item.url, listener, item.want, item.files.filter { !it.made }.map { File(it.at) }, item.work?.let { File(Paths.work, it) })
        return Got(got.files.map { look(it.path) }, got.partial)
    }

    override fun cookies(domain: String): String? = Paths.cookieFile(domain).takeIf { it.isFile }?.let { f -> runCatching { f.readLines() }.getOrNull() }
        ?.map { it.split('\t') }?.filter { it.size == 7 }?.joinToString("; ") { "${it[5]}=${it[6]}" }

    override suspend fun ask(url: String, options: List<String>): String = Engine.ask(url, options)
    override suspend fun ffmpeg(args: List<String>, line: (String) -> Unit) = Ffmpeg.run(args, line)
    override fun pieces(work: String) = File(Paths.work, work).walk().filter { it.isFile }.sumOf { it.length() }
    override fun forget(work: String) = Engine.remove(File(Paths.work, work))
    override fun tidy(keep: Set<String>) { kotlin.concurrent.thread(isDaemon = true) { Paths.removeOld(Settings.saveDir, keep) } }
    override fun workDir() = File(Paths.work, Paths.runName()).apply { mkdirs() }
    override suspend fun <T> withPath(file: Kept, block: suspend (String) -> T): T = block(file.at)
    override suspend fun keep(item: Item, file: File, name: String): Kept = look(Engine.keep(file, File(item.files.first().at).parentFile, name).path)

    override suspend fun about() = withContext(Dispatchers.IO) { "까치 ${Updater.version ?: "개발판"} · ${System.getProperty("os.name")} ${System.getProperty("os.version")} · yt-dlp ${Tools.version() ?: "없음"}" }

    override var backupFolder by mutableStateOf(Settings.get("backupFolder")?.ifEmpty { null })
        private set

    override fun chooseBackup() {
        chooseDir(File(backupFolder ?: System.getProperty("user.home")), "백업 폴더")?.let { backupFolder = it.path; Settings.put("backupFolder", it.path); lib.backupNow() }
    }

    override fun endBackup() { backupFolder = null; Settings.put("backupFolder", "") }

    override suspend fun writeBackup(name: String, text: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(backupFolder!!)
            val part = File(dir, "$name.part").apply { writeText(text) }
            Files.move(part.toPath(), File(dir, name).toPath(), StandardCopyOption.REPLACE_EXISTING)
            dir.listFiles().orEmpty().filter { Library.BACKUP.matches(it.name) }.sortedByDescending { it.name }.drop(Library.BACKUPS).forEach { it.delete() }
        }.onFailure { System.err.println("backup: ${it.message}") }.isSuccess
    }

    override fun look(at: String) = File(at).let { Kept(at, it.name, kindOf(it.name), it.length()) }
    override fun exists(file: Kept) = File(file.at).isFile
    /** Without links to folders in it. */
    override fun id(file: Kept): String = runCatching { File(file.at).toPath().toRealPath().toString() }.getOrDefault(file.at)

    /** Stops what is being played; set while there is a player. */
    @Volatile var quiet: (() -> Unit)? = null
    override val trash by lazy { runCatching { Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.MOVE_TO_TRASH) }.getOrDefault(false) }
    override fun delete(file: Kept) = File(file.at).let { f -> if (trash) runCatching { Desktop.getDesktop().moveToTrash(f) }.getOrDefault(false) && !f.exists() else f.delete() }

    override suspend fun hash(file: Kept): String? = withContext(Dispatchers.IO) { runCatching { Updates.sha256(File(file.at)) }.getOrNull() }
    override suspend fun askGallery(url: String, options: List<String>) = Engine.askGallery(url, options)

    override fun say(text: String) {
        note = text
        noting?.cancel()
        noting = scope.launch { delay(5000); note = null }
    }

    override suspend fun strays(known: List<Kept>): List<Kept> = withContext(Dispatchers.IO) {
        val have = known.map { File(id(it)) }.toSet()
        // As deep as [Folders] goes. Hidden ones are being written.
        Settings.saveDir.walk().maxDepth(3).filter { it.isFile && !it.name.startsWith(".") && (isMedia(it.name) || it.extension == "txt") && it.length() > 0 }
            .sortedByDescending { it.lastModified() }.map { look(it.path) }.filter { File(id(it)) !in have }.toList()
    }

    override fun logins() = (Login.all + Login.customs()).filter { it.loggedIn }.map { Account(it.domain, it.label, it.until) }
    override fun login(domain: String) = loginAgain(Login.of(domain) ?: Login.custom(domain))

    override fun open(file: Kept) = open(File(file.at))

    override fun browse(url: String) {
        runCatching { Desktop.getDesktop().browse(URI(url)) }.onFailure { runCatching { ProcessBuilder(if (Paths.windows) "explorer" else "xdg-open", url).start() } }
    }

    override fun copy(text: String) { last = text; runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) } }
    override fun paste(): String? = runCatching { Toolkit.getDefaultToolkit().systemClipboard.getData(DataFlavor.stringFlavor) as String }.getOrNull()

    override fun export(name: String) {
        val chooser = JFileChooser().apply { dialogTitle = "백업 저장"; selectedFile = File(currentDirectory, name) }
        if (chooser.showSaveDialog(null) != JFileChooser.APPROVE_OPTION) return
        val f = chooser.selectedFile
        if (f.exists() && JOptionPane.showConfirmDialog(null, "${f.name} 파일이 이미 있습니다. 덮어쓸까요?", "백업 저장", JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) return
        say(runCatching { f.writeText(lib.backup()) }.fold({ "백업을 저장했습니다: ${f.name}" }, { "저장하지 못했습니다: ${it.message}" }))
    }

    override fun import() {
        val chooser = JFileChooser().apply { dialogTitle = "백업 불러오기" }
        if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) runCatching { chooser.selectedFile.readText() }.fold(lib::importBackup) { say("읽지 못했습니다: ${it.message}") }
    }

    override suspend fun picture(file: Kept, size: Int): ImageBitmap? = Thumbs.of(File(file.at), size)
    override suspend fun picture(file: File, size: Int): ImageBitmap? = Thumbs.of(file, size)
    @Composable override fun Player(file: Kept, modifier: Modifier, play: Playback) = VideoPlayer(File(file.at), modifier, play)

    /** Only when all are in one folder. */
    override fun actions(items: List<Item>) = items.map { File(it.files.first().at).parentFile }.distinct().singleOrNull()?.let { dir -> listOf(Action("폴더") { open(dir) }) }.orEmpty()

    /** What the clipboard held last. Links copied in this app are not news. */
    @Volatile private var last: String? = null

    /** While the setting is on, downloads links that get copied. Other text with a link in it is left alone. */
    suspend fun watchClipboard(show: () -> Unit) {
        var was = false
        while (true) {
            if (lib.prefs.clip) {
                val text = paste()
                // What was there before is not news.
                if (was && text != null && text != last && text.length < 20_000 && Regex("https?://", RegexOption.IGNORE_CASE).matchesAt(text.trimStart(), 0)) {
                    // A whole account is never downloaded without asking what of it.
                    val (lists, posts) = Links.list(text).partition(Links::isList)
                    lists.forEach { lib.ask(listOf(it)) }
                    if (lists.isNotEmpty()) show() // the window may be in the tray, and the question is in it
                    lib.add(posts.filter { l -> lib.items.none { it.key == Links.key(l) } }, lib.prefs.want)
                }
                if (text != null) last = text
            }
            was = lib.prefs.clip
            delay(1000)
        }
    }
}
