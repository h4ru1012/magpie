package com.h4ru.magpie.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.h4ru.magpie.Kind
import com.h4ru.magpie.Links
import com.h4ru.magpie.kindOf
import kotlinx.coroutines.launch

/** What the main screen shows besides the list. Outside the screen, because Android's back button works on it. */
class Shell {
    var search by mutableStateOf(false)
    var filter by mutableStateOf(Filter())
    var viewing by mutableStateOf<Pair<Item, Int>?>(null)
    /** Items to do something with at once; null when nothing is being picked. */
    var picked by mutableStateOf<Set<Item>?>(null)
    var dialog by mutableStateOf<(@Composable () -> Unit)?>(null)
    /** The open folder, see [Shelf]. */
    var folder by mutableStateOf<List<String>>(emptyList())

    /** Closes the topmost thing; false when there is none. */
    fun back(): Boolean {
        when {
            dialog != null -> dialog = null
            viewing != null -> viewing = null
            picked != null -> picked = null
            search -> { search = false; filter = Filter() }
            folder.isNotEmpty() -> folder = folder.dropLast(1)
            else -> return false
        }
        return true
    }

    fun mark(item: Item) { picked = picked.orEmpty().let { if (item in it) it - item else it + item }.ifEmpty { null } }

    fun confirm(title: String, text: String, button: String, run: () -> Unit) {
        dialog = { Ask(title, text, button, { dialog = null }) { dialog = null; run() } }
    }
}

@Composable
fun Ask(title: String, text: String, button: String, onCancel: () -> Unit, onYes: () -> Unit) = AlertDialog(
    onCancel, containerColor = LocalPalette.current.back,
    title = { Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold) },
    text = { Text(text, fontSize = 14.sp) },
    confirmButton = { TextButton(onYes) { Text(button, fontWeight = FontWeight.Bold) } },
    dismissButton = { TextButton(onCancel) { Text("취소") } },
)

/** The list with everything around it. [notes] stands above the link field, [banner] below the title. */
@Composable
fun MainScreen(lib: Library, shell: Shell, name: String, hint: String, pasteStarts: Boolean, onSettings: () -> Unit, banner: @Composable () -> Unit = {}, notes: @Composable ColumnScope.() -> Unit = {}) {
    var link by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    val p = LocalPalette.current
    fun submit(ask: Boolean = lib.prefs.ask) { if (lib.offer(link, ask)) { link = ""; message = null } else message = "링크를 찾지 못했습니다" }

    /** [new] is what the field holds after [text] was put in. */
    fun put(new: String, text: String) { message = if (new == link && new.isNotEmpty() && text != link) "이미 넣은 링크입니다" else null; link = new }

    LaunchedEffect(Unit) { lib.logins.check() }
    val shelf by remember(lib, shell) { derivedStateOf { Shelf.of(lib.items, lib.prefs.want.folders, shell.folder, shell.filter) } }
    // What was open may be empty by now, or the setting asks for fewer folders. Then back must not have to be pressed for nothing.
    LaunchedEffect(shelf.path) { if (shell.folder != shelf.path) shell.folder = shelf.path }
    val shown = lib.prefs.sort.of(shelf.items)
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            if (shell.picked != null) PickBar(lib, shell, shown) else Header(shelf.title ?: name, shelf.count, onSettings, if (shelf.path.isEmpty()) null else ({ shell.folder = shelf.path.dropLast(1) })) {
                if (lib.items.isNotEmpty()) {
                    IconButton({ shell.search = !shell.search; shell.filter = Filter() }) { Icon(if (shell.search) Icons.Close else Icons.Search, "찾기", Modifier.size(if (shell.search) 16.dp else 20.dp)) }
                    if (shelf.folders.isEmpty()) IconButton({ lib.prefs.grid = !lib.prefs.grid }) { Icon(if (lib.prefs.grid) Icons.Rows else Icons.Grid, if (lib.prefs.grid) "목록으로 보기" else "그림으로 보기", Modifier.size(20.dp)) }
                }
            }
            banner()
            lib.logins.note?.let { n ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clip(RoundedCornerShape(16.dp)).background(p.field).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(n.text, Modifier.weight(1f), fontSize = 13.sp)
                    TextButton({ lib.logins.renew(n.domain) }) { Text("로그인", fontSize = 13.sp, fontWeight = FontWeight.Bold) }
                    IconButton(lib.logins::hush) { Icon(Icons.Close, "알림 닫기", Modifier.size(12.dp), tint = p.muted) }
                }
            }
            if (shell.search) SearchBar(lib, shell)
            when {
                lib.items.isEmpty() -> EmptyHint(Modifier.weight(1f), hint)
                shelf.folders.isNotEmpty() -> FolderGrid(lib, shell, shelf, shown, Modifier.weight(1f))
                shown.isEmpty() -> Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) { Text("찾는 것이 없습니다", color = p.muted, fontSize = 15.sp) }
                lib.prefs.grid -> Tiles(lib, shell, shown, Modifier.weight(1f))
                else -> LazyColumn(Modifier.weight(1f).fillMaxWidth(), rememberListState(shown.firstOrNull())) {
                    items(shown, key = { System.identityHashCode(it) }) { ItemRow(lib, shell, it) }
                }
            }
            notes()
            message?.let { Text(it, Modifier.padding(horizontal = 20.dp), color = p.bad, fontSize = 13.sp) }
            val count = remember(link) { Links.count(link) }
            if (count > 1) Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("링크 ${count}개", Modifier.weight(1f), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                TextButton({ link = ""; message = null }) { Text("모두 지우기", color = p.muted, fontSize = 13.sp) }
            }
            LinkBar(link, { put(Links.typed(link, it), it) }, if (lib.prefs.want.sound) "링크 (소리만)" else "링크", if (pasteStarts) "붙여넣고 받기" else "붙여넣기", {
                lib.host.paste()?.let { t ->
                    if (Links.first(link) != null && Links.first(t) == null) message = "복사한 링크가 없습니다"
                    else { put(Links.add(link, t), t); if (pasteStarts) submit() }
                }
            }, { submit(true) }, { submit() })
        }
        shell.viewing?.let { (item, index) -> key(item) { Viewer(lib, shown, item, index) { shell.viewing = null } } }
    }

    Questions(lib)
    shell.dialog?.invoke()
}

/** What the user has to answer before something is downloaded or saved. It has to be on every page: the links may come from outside. */
@Composable
fun Questions(lib: Library) {
    lib.found?.let { found -> key(found) { FoundDialog(lib, found) } }
    lib.asking.let { asking -> if (asking.isNotEmpty()) key(asking) { WantDialog(lib, asking, lib::asked) { links, w -> lib.asked(); lib.take(links, w) } } }
    lib.again?.let { (links, want) ->
        Ask("전에 받은 링크입니다", if (links.size == 1) "파일이 아직 있습니다. 하나 더 받을까요?" else "${links.size}개는 전에 받았고 파일이 아직 있습니다. 하나씩 더 받을까요?", "다시 받기", lib::answered) { lib.answered(); lib.add(links, want) }
    }
    lib.items.firstOrNull { it.choice != null }?.let { item -> item.choice?.let { PickDialog(lib.host, item.shown, it) { item.job?.cancel() } } }
}

@Composable
fun Pill(text: String, on: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    Text(
        text, Modifier.clip(RoundedCornerShape(percent = 50)).background(if (on) p.text else p.field).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
        color = if (on) p.back else p.text, fontSize = 13.sp, maxLines = 1,
    )
}

@Composable
private fun SearchBar(lib: Library, shell: Shell) {
    val f = shell.filter
    fun set(new: Filter) { shell.filter = new }
    Field(f.text, { set(f.copy(text = it)) }, "제목, 글 내용, 작성자, 태그로 찾기", Modifier.fillMaxWidth().padding(horizontal = 16.dp), 44, ImeAction.Search)
    val sites = remember(lib.items.size) { lib.items.groupingBy { it.site }.eachCount().entries.sortedByDescending { it.value }.map { it.key }.filter(String::isNotEmpty).take(12) }
    val tags = lib.items.flatMap { it.tags }.distinct().sorted()
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(6.dp)) {
        Box {
            var menu by remember { mutableStateOf(false) }
            Pill(lib.prefs.sort.label + " ▾", false) { menu = true }
            DropdownMenu(menu, { menu = false }, containerColor = LocalPalette.current.field) {
                Sort.entries.forEach { s -> DropdownMenuItem({ Text(s.label, fontSize = 14.sp, fontWeight = if (s == lib.prefs.sort) FontWeight.Bold else FontWeight.Normal) }, { menu = false; lib.prefs.sort = s }) }
            }
        }
        val authors = lib.items.groupingBy { it.author }.eachCount().entries.filter { it.key != null }.sortedByDescending { it.value }.take(100)
        if (authors.isNotEmpty()) Box {
            var menu by remember { mutableStateOf(false) }
            Pill((f.author ?: "작성자") + " ▾", f.author != null) { menu = true }
            DropdownMenu(menu, { menu = false }, Modifier.heightIn(max = 420.dp), containerColor = LocalPalette.current.field) {
                if (f.author != null) DropdownMenuItem({ Text("모든 작성자", fontSize = 14.sp) }, { menu = false; set(f.copy(author = null)) })
                authors.forEach { (a, n) -> DropdownMenuItem({ Text("$a · ${n}개", fontSize = 14.sp, fontWeight = if (a == f.author) FontWeight.Bold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis) }, { menu = false; set(f.copy(author = a)) }) }
            }
        }
        if (f.failed && lib.failed.isNotEmpty()) Pill("모두 다시 시도", true) { lib.retryAll() }
        Pill("즐겨찾기", f.fav) { set(f.copy(fav = !f.fav)) }
        listOf(Kind.VIDEO, Kind.PHOTO, Kind.SOUND).forEach { k -> Pill(k.label, f.kind == k) { set(f.copy(kind = k.takeIf { f.kind != k })) } }
        Pill("실패", f.failed) { set(f.copy(failed = !f.failed)) }
        tags.forEach { t -> Pill("#$t", f.tag == t) { set(f.copy(tag = t.takeIf { f.tag != t })) } }
        if (sites.size > 1) sites.forEach { s -> Pill(s, f.site == s) { set(f.copy(site = s.takeIf { f.site != s })) } }
    }
}

/** Stands in the title's place while items are being picked. */
@Composable
private fun PickBar(lib: Library, shell: Shell, shown: List<Item>) {
    val p = LocalPalette.current
    val here = lib.items.toSet()
    val picked = shell.picked.orEmpty().filter { it in here }
    val free = picked.filter { !it.running && it.making == null }
    fun done() { shell.picked = null }
    val actions = buildList {
        if (free.any { it.files.isNotEmpty() }) addAll(lib.host.actions(free.filter { it.files.isNotEmpty() }))
        add(Action("태그") { shell.dialog = { TagDialog(lib, picked) { shell.dialog = null; done() } } })
        if (picked.isNotEmpty()) picked.all { it.fav }.let { all -> add(Action(if (all) "즐겨찾기 풀기" else "즐겨찾기") { picked.forEach { lib.change(it) { fav = !all } } }) }
        free.filter { it.error != null || it.paused }.let { l -> if (l.isNotEmpty()) add(Action("다시 시도") { l.asReversed().forEach(lib::start) }) }
        picked.filter { it.running && it.stop == null && it.choice == null }.let { l -> if (l.isNotEmpty()) add(Action("잠시 멈추기") { l.forEach(lib::pause) }) }
        if (free.isNotEmpty()) add(Action("목록에서 지우기") {
            val (secret, open) = free.partition(lib::secret)
            open.forEach(lib::remove)
            if (secret.isNotEmpty()) lib.host.say("비공개로 받은 ${secret.size}개는 남겼습니다. 목록에서만 열 수 있기 때문입니다")
        })
        free.sumOf { it.files.size }.let { n -> if (n > 0) add(Action("파일까지 지우기", bad = true) {
            shell.confirm("파일까지 지우기", "${free.size}개에 든 파일 ${n}개(${sizeText(free.sumOf { i -> i.files.sumOf { it.bytes } })})를 ${if (lib.host.trash) "휴지통으로 보냅니다." else "이 기기에서 지웁니다. 되돌릴 수 없습니다."}", "지우기") { done(); lib.removeWithFiles(free) }
        }) }
    }
    Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(::done) { Icon(Icons.Close, "그만 고르기", Modifier.size(16.dp)) }
        Text("${picked.size}개 고름", Modifier.weight(1f).padding(start = 4.dp), fontSize = 18.sp, fontWeight = FontWeight.Bold)
        TextButton({ shell.picked = if (picked.size == shown.size) null else shown.toSet() }) { Text(if (picked.size == shown.size) "모두 풀기" else "모두 고르기", fontSize = 13.sp) }
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
        actions.forEach { a -> TextButton({ a.run(); if (shell.dialog == null) done() }) { Text(a.label, color = if (a.bad) p.bad else p.text, fontSize = 13.sp) } }
    }
}

private fun status(item: Item) = if (item.running) Status.Busy else if (item.paused) Status.Paused else if (item.error != null) Status.Failed else Status.Done

@Composable
private fun picture(lib: Library, item: Item, size: Int): ImageBitmap? {
    val picture by produceState<ImageBitmap?>(null, item.files) { value = item.media.firstNotNullOfOrNull { lib.host.picture(it, size) } }
    return picture
}

private fun view(lib: Library, shell: Shell, item: Item, index: Int = 0) {
    val f = item.files.getOrNull(index) ?: return
    if (!lib.host.exists(f)) lib.host.say("파일을 옮겼거나 지웠습니다") else shell.viewing = item to index
}

@Composable
private fun Tiles(lib: Library, shell: Shell, items: List<Item>, modifier: Modifier) {
    val p = LocalPalette.current
    LazyVerticalGrid(GridCells.Adaptive(110.dp), modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items(items, key = { System.identityHashCode(it) }) { item ->
            Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(12.dp)).background(p.field)
                .combinedClickable(onLongClickLabel = "여러 개 고르기", onLongClick = { shell.mark(item) }) { if (shell.picked != null) shell.mark(item) else if (item.files.isEmpty()) lib.prefs.grid = false else view(lib, shell, item) }) {
                val marked = shell.picked?.contains(item)
                val pic = picture(lib, item, 320)
                if (pic != null) Image(pic, item.shown, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                else Text(if (item.running) item.state else item.error ?: item.shown, Modifier.align(Alignment.Center).padding(8.dp), color = if (item.error != null) p.bad else p.muted, fontSize = 12.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
                if (marked == true) Box(Modifier.fillMaxSize().border(3.dp, p.good, RoundedCornerShape(12.dp)))
                val note = listOfNotNull("★".takeIf { item.fav }, "${item.media.size}".takeIf { item.media.size > 1 }, item.media.firstOrNull()?.kind?.label.takeIf { item.media.firstOrNull()?.kind != Kind.PHOTO }).joinToString(" ")
                if (note.isNotEmpty() && item.files.isNotEmpty()) Text(note, Modifier.align(Alignment.BottomEnd).padding(6.dp).clip(RoundedCornerShape(6.dp)).background(Color(0x99000000)).padding(horizontal = 6.dp, vertical = 2.dp), color = Color.White, fontSize = 11.sp)
            }
        }
    }
}

@Composable
internal fun ItemRow(lib: Library, shell: Shell, item: Item) {
    val status = status(item)
    val there = remember(item.files, shell.viewing) { item.files.any(lib.host::exists) }
    val kept = if (item.left > 0) " · ${sizeText(item.left)} 받아 둠" else ""
    val detail = when (status) {
        Status.Busy -> item.state + lib.place(item).let { if (it > 0) " (${it}번째)" else "" } + item.progress?.let { " ${(it * 100).toInt()}%" }.orEmpty()
        Status.Paused -> "잠시 멈춤$kept"
        Status.Failed -> item.error.orEmpty() + kept
        Status.Done -> item.making ?: if (item.files.isEmpty()) "이 기기에는 파일이 없습니다" else if (!there) "파일을 옮겼거나 지웠습니다" else listOfNotNull(
            "★".takeIf { item.fav }, "소리".takeIf { item.sound }, Library.PARTIAL.takeIf { item.partial }, Library.cutText(item.most).takeIf { item.most > 0 }, "${item.media.size}개".takeIf { item.media.size > 1 },
            sizeText(item.files.sumOf { it.bytes }), item.tags.joinToString(" ") { "#$it" }.ifEmpty { null },
        ).joinToString(" · ")
    }
    DownloadRow(
        item.shown, item.url, detail, status, item.progress, picture(lib, item, 132),
        onOpen = if (item.files.isEmpty()) null else ({ view(lib, shell, item) }),
        onCancel = { item.job?.cancel() },
        onRetry = { lib.start(item) },
        actions = itemActions(lib, shell, item, there),
        marked = shell.picked?.contains(item), onMark = { shell.mark(item) },
    )
}

internal fun itemActions(lib: Library, shell: Shell, item: Item, there: Boolean): List<Action> {
    val host = lib.host
    if (item.running) return buildList {
        // What is on air cannot be gone on with later.
        item.stop.let { stop -> if (stop != null) add(Action("멈추고 저장", run = stop)) else if (item.choice == null) add(Action("잠시 멈추기") { lib.pause(item) }) }
        if (item.asleep) add(Action("지금 받기") { item.now = true })
        if (lib.place(item) > 1) add(Action("먼저 받기") { lib.move(item, true) })
        if (lib.place(item) > 0) add(Action("나중에 받기") { lib.move(item, false) })
    }
    item.making?.let { return listOf(Action("변환 멈추기") { item.makingJob?.cancel() }) }
    return buildList {
        if (item.linked && (item.error != null || item.partial)) add(Action(if (item.left > 0) "이어받기" else if (item.error != null) "다시 시도" else "빠진 것 다시 받기") { lib.start(item) })
        if (item.linked && item.error == null && !item.partial && !there) add(Action(if (item.paused) "이어받기" else "다시 다운로드") { lib.start(item) })
        if (item.error != null) add(Action("오류 복사", more = item.files.isNotEmpty()) { host.scope.launch { host.copy(lib.report(item)); host.say("앱 버전과 오류를 복사했습니다. 로그인 정보는 들어 있지 않습니다") } })
        if (there) add(Action("열기") { view(lib, shell, item) })
        // As one more item: the file that is here stays, also when the new try fails.
        if (there && item.linked && item.error == null && !item.partial && !item.paused) add(Action("다시 다운로드") { lib.add(listOf(item.url), item.want) })
        if (there) addAll(host.actions(listOf(item)))
        add(Action(if (item.fav) "즐겨찾기 풀기" else "즐겨찾기", more = true) { lib.change(item) { fav = !fav } })
        add(Action("여러 개 고르기", more = true) { shell.mark(item) })
        add(Action("태그", more = true) { shell.dialog = { TagDialog(lib, listOf(item)) { shell.dialog = null } } })
        if (item.linked && !item.sound && item.files.any { it.kind == Kind.VIDEO }) add(Action("소리만 받기", more = true) { lib.take(listOf(item.url), item.want.copy(sound = true)) })
        if (there) com.h4ru.magpie.Convert.To.entries.forEach { to ->
            val files = item.files.filter { (it.kind == Kind.VIDEO || it.kind == Kind.SOUND && to == com.h4ru.magpie.Convert.To.TRIM) && host.exists(it) }
            if (files.isNotEmpty()) add(Action(to.label, more = true) { shell.dialog = { ConvertDialog(files, to, { shell.dialog = null }) { f, m -> shell.dialog = null; lib.convert(item, f, m) } } })
        }
        if (there) item.odd().filter(host::exists).let { l -> if (l.isNotEmpty()) add(Action("사진을 JPG로", more = true) { lib.toJpeg(item, l) }) }
        if (there) item.files.first().let { f -> add(Action("다른 앱으로 열기", more = true) { host.open(f) }) }
        item.author?.let { a -> add(Action("이 작성자 것만 보기", more = true) { shell.search = true; shell.filter = Filter(author = a) }) }
        if (item.linked) add(Action("원래 글 보기", more = true) { host.browse(item.url) })
        if (item.linked) add(Action("링크 복사", more = true) { host.copy(item.url); host.say("링크를 복사했습니다") })
        add(Action("목록에서 지우기", more = true) {
            if (lib.secret(item)) shell.confirm("비공개로 받은 것입니다", "비공개 파일은 이 목록에서만 열 수 있어 파일을 두고 지울 수 없습니다. 남기려면 먼저 갤러리로 꺼내 주세요.", "파일까지 지우기") { lib.removeWithFiles(listOf(item)) }
            else lib.remove(item)
        })
        if (there) add(Action("파일까지 지우기", more = true, bad = true) {
            shell.confirm("파일까지 지우기", "${item.shown}\n\n파일 ${item.files.size}개를 ${if (host.trash) "휴지통으로 보냅니다." else "이 기기에서 지웁니다. 되돌릴 수 없습니다."}", "지우기") { lib.removeWithFiles(listOf(item)) }
        })
    }
}

@Composable
private fun TagDialog(lib: Library, items: List<Item>, onClose: () -> Unit) {
    var text by remember { mutableStateOf("") }
    val all = lib.items.flatMap { it.tags }.distinct().sorted()
    fun add() {
        val new = text.split(',', ' ', '#').map(String::trim).filter(String::isNotEmpty)
        if (new.isNotEmpty()) items.forEach { lib.change(it) { tags = (tags + new).distinct() } }
        text = ""
    }
    AlertDialog(
        { add(); onClose() }, containerColor = LocalPalette.current.back,
        title = { Text("태그", fontSize = 18.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                Field(text, { text = it }, "새 태그", Modifier.fillMaxWidth(), 44, ImeAction.Done, ::add)
                all.chunked(3).forEach { row -> Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { row.forEach { t -> items.all { t in it.tags }.let { on -> Pill("#$t", on) { items.forEach { lib.change(it) { tags = if (on) tags - t else (tags + t).distinct() } } } } } } }
            }
        },
        confirmButton = { TextButton({ add(); onClose() }) { Text("확인", fontWeight = FontWeight.Bold) } },
    )
}

/** The files of a post, of which the user keeps some. */
@Composable
private fun PickDialog(host: Host, title: String, choice: Choice, onCancel: () -> Unit) {
    val p = LocalPalette.current
    var on by remember(choice) { mutableStateOf(choice.files.toSet()) }
    AlertDialog(
        {}, containerColor = p.back,
        title = { Text(title, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            LazyVerticalGrid(GridCells.Adaptive(84.dp), Modifier.heightIn(max = 420.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(choice.files) { f ->
                    val pic by produceState<ImageBitmap?>(null, f) { value = host.picture(f, 240) }
                    val picked = f in on
                    Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(10.dp)).background(p.field).then(if (picked) Modifier.border(3.dp, p.good, RoundedCornerShape(10.dp)) else Modifier).clickable { on = if (picked) on - f else on + f }) {
                        pic?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alpha = if (picked) 1f else 0.4f) }
                        Text("${kindOf(f.name).label} ${sizeText(f.length())}", Modifier.align(Alignment.BottomStart).background(Color(0x99000000)).padding(horizontal = 4.dp), color = Color.White, fontSize = 10.sp)
                    }
                }
            }
        },
        confirmButton = { TextButton({ choice.answer.complete(choice.files.filter { it in on }) }, enabled = on.isNotEmpty()) { Text("${on.size}개 저장", fontWeight = FontWeight.Bold) } },
        dismissButton = {
            TextButton(onCancel) { Text("취소") }
            TextButton({ on = if (on.size == choice.files.size) emptySet() else choice.files.toSet() }) { Text(if (on.size == choice.files.size) "모두 풀기" else "모두 고르기") }
        },
    )
}

/** How much was downloaded, and from where. */
@Composable
fun StatsDialog(items: List<Item>, onClose: () -> Unit) {
    val p = LocalPalette.current
    val done = items.filter { it.files.isNotEmpty() }
    val month = System.currentTimeMillis() - 30 * 86_400_000L
    fun line(list: List<Item>) = "${list.size}개 · ${sizeText(list.sumOf { i -> i.files.sumOf { it.bytes } })}"
    @Composable fun Line(a: String, b: String) = Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) { Text(a, Modifier.weight(1f), fontSize = 14.sp); Text(b, color = p.muted, fontSize = 13.sp) }
    AlertDialog(
        onClose, containerColor = p.back,
        title = { Text("받은 통계", fontSize = 18.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Line("모두", line(done))
                Line("최근 30일", line(done.filter { it.added > month }))
                listOf(Kind.VIDEO, Kind.PHOTO, Kind.SOUND).forEach { k -> done.flatMap { it.files }.filter { it.kind == k }.let { f -> if (f.isNotEmpty()) Line(k.label, "${f.size}개 · ${sizeText(f.sumOf { it.bytes })}") } }
                Text("사이트", Modifier.padding(top = 12.dp, bottom = 2.dp), color = p.muted, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                done.groupBy { it.site }.entries.sortedByDescending { it.value.size }.take(20).forEach { (site, list) -> Line(site.ifEmpty { "알 수 없음" }, line(list)) }
                Text("지금 목록에 있는 것만 셉니다", Modifier.padding(top = 10.dp), color = p.muted, fontSize = 12.sp)
            }
        },
        confirmButton = { TextButton(onClose) { Text("닫기") } },
    )
}
