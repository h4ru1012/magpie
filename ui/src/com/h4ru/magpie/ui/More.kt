package com.h4ru.magpie.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.h4ru.magpie.Community
import com.h4ru.magpie.DownloadException
import com.h4ru.magpie.Folders
import com.h4ru.magpie.Gallery
import com.h4ru.magpie.Kind
import com.h4ru.magpie.Links
import com.h4ru.magpie.Listing
import com.h4ru.magpie.Naming
import com.h4ru.magpie.Sieve
import com.h4ru.magpie.Threads
import com.h4ru.magpie.Want
import com.h4ru.magpie.Ytdlp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** What is behind [url]. Throws with the reason when nothing can be told. */
suspend fun Library.list(url: String, most: Int): Listing {
    if (Threads.isHere(url)) throw DownloadException("Threads는 글 링크만 받을 수 있습니다. 계정 전체는 받지 못합니다")
    if (Community.isTab(url)) return kotlinx.coroutines.coroutineScope { withContext(Dispatchers.IO) { Community.list(url, most, host.cookies("youtube.com")) { ensureActive() } } }
    if (Links.galleryOnly(url)) return gallery(url, most)
    val said = host.ask(url, Listing.options(most))
    Listing.read(said)?.let { return it }
    val why = Ytdlp.explain(said, url)
    // gallery-dl knows fewer sites, and what it says would hide that there was no connection.
    if (Links.isList(url)) try { return gallery(url, most) } catch (e: DownloadException) { if (!Ytdlp.passing(why)) throw e }
    throw DownloadException(why)
}

private suspend fun Library.gallery(url: String, most: Int): Listing {
    val said = host.askGallery(Gallery.whole(url), Gallery.listing(most))
    return Listing.gallery(said).takeIf { it.entries.isNotEmpty() } ?: throw DownloadException(Gallery.explain(said, Links.host(url)?.let(Links::domain)) ?: "이 주소에서 받을 글을 찾지 못했습니다")
}

/** An account or playlist whose new posts are downloaded by themselves. */
class Sub(val url: String, want: Want) {
    var want by mutableStateOf(want)
    var sieve by mutableStateOf(Sieve())
    var title by mutableStateOf(url)
    /** Empty until the first look, after which only what is new counts. */
    var seen: List<String> = emptyList()
    var looked by mutableStateOf(0L)
    var error by mutableStateOf<String?>(null)
}

class Subs(private val lib: Library) {
    private val list = mutableStateListOf<Sub>()
    /** As they are now, see [Library.items]. */
    val all: List<Sub> get() = list.toList()
    var looking by mutableStateOf(false)
        private set
    private val one = Mutex()

    init { read(lib.host.get(KEY)) }

    fun json() = JSONArray(all.map { s -> JSONObject().put("url", s.url).put("title", s.title).put("want", s.want.json()).put("seen", JSONArray(s.seen)).put("looked", s.looked).put("error", s.error).put("sieve", s.sieve.json()) })

    @Synchronized fun read(text: String?) {
        val a = text?.let { runCatching { JSONArray(it) }.getOrNull() } ?: return
        for (i in 0 until a.length()) a.optJSONObject(i)?.let { o ->
            val url = o.optString("url")
            if (url.isEmpty() || all.any { it.url == url }) return@let
            list += Sub(url, o.optJSONObject("want")?.let(Want::of) ?: Want()).apply {
                title = o.optString("title", url)
                seen = o.optJSONArray("seen")?.let { s -> (0 until s.length()).map(s::optString) }.orEmpty()
                looked = o.optLong("looked")
                o.optJSONObject("sieve")?.let { sieve = Sieve.of(it) }
                error = o.optString("error").ifEmpty { null }
            }
        }
    }

    fun save() = lib.host.put(KEY, json().toString())

    fun add(url: String) {
        if (all.any { it.url == url }) return
        val s = Sub(url, lib.prefs.want.copy(from = null, to = null, pick = false, live = false))
        list.add(0, s)
        save()
        lib.host.scope.launch { look(listOf(s)) }
    }

    fun remove(s: Sub) { list.remove(s); save() }

    /** Looks at [only], or at those whose time has come, and downloads what is new. */
    suspend fun look(only: List<Sub>? = null) = one.withLock {
        // Chosen in here: whoever had to wait must not ask again what was just asked.
        val which = only ?: all.filter { System.currentTimeMillis() - it.looked > HOURS * 3_600_000L - 600_000 }
        looking = true
        try {
            for (s in which) {
                try {
                    val most = if (Links.growsAtEnd(s.url)) 5000 else 30
                    val found = lib.list(s.url, most)
                    if (found.entries.isEmpty() && s.seen.isEmpty() && !Links.isList(s.url)) throw DownloadException("계정이나 재생목록 주소가 아닙니다. 빼고 다시 넣어 주세요")
                    if (found.entries.isNotEmpty() && found.entries.all { Links.isList(it.url) }) throw DownloadException("재생목록을 모아 둔 주소입니다. 재생목록 하나나 채널 주소를 넣어 주세요")
                    if (found.title.isNotBlank()) s.title = found.title
                    // What was on air the last time may be there now.
                    val waited = lib.items.filter { !it.running && Ytdlp.waiting(it.error.orEmpty()) }.map { it.key }.toSet()
                    val seen = s.seen.toSet() - waited
                    // The first look only learns what is old.
                    val new = if (s.seen.isEmpty()) emptyList() else found.unseen(seen, most).filter { !it.waits && !Links.isList(it.url) && s.sieve.takes(timed(it, s.sieve)) }
                    val keys = found.entries.filter { !it.waits }.map { Links.key(it.url) }
                    s.seen = (keys + seen).distinct().take(keys.size + 500).ifEmpty { listOf("-") }
                    s.error = null
                    lib.add(new.map { it.url }.filterNot { lib.has(it, s.want) }, s.want, auto = true, sub = s.title)
                    s.looked = System.currentTimeMillis()
                } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    s.error = e.message ?: "$e"
                    // Without a connection nothing was looked at: the next time counts and not the one in six hours.
                    if (!Ytdlp.passing(s.error!!)) s.looked = System.currentTimeMillis()
                }
                save()
            }
        } finally { looking = false; lib.tell() }
    }

    /** YouTube's list of shorts does not tell how long they are, so where that matters each new one is asked about. */
    private suspend fun timed(e: Listing.Entry, sieve: Sieve): Listing.Entry {
        if (sieve.least == 0 || e.seconds > 0 || "/shorts/" !in e.url || !sieve.takes(e)) return e
        val seconds = try { Listing.read(lib.host.ask(e.url, Listing.options(1)))?.seconds } catch (x: CancellationException) { throw x } catch (_: Exception) { null }
        return Listing.Entry(e.url, e.title, seconds ?: 0, e.group, e.waits)
    }

    companion object {
        const val HOURS = 6
        private const val KEY = "subs"
    }
}

@Composable
fun SubsDialog(lib: Library, onClose: () -> Unit) {
    val p = LocalPalette.current
    var url by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf<Sub?>(null) }
    open?.let { return SubDialog(lib, it) { open = null } }
    fun add() { Links.first(url).let { l -> if (l == null) wrong = true else { lib.subs.add(l); url = ""; wrong = false } } }
    AlertDialog(
        onClose, containerColor = p.back,
        title = { Text("구독", fontSize = 18.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                Text("계정이나 재생목록을 넣으면 ${Subs.HOURS}시간마다 살펴보고 새로 올라온 것을 받습니다. 지금 있는 것은 받지 않습니다. 유튜브 채널의 게시물은 넣은 뒤 '설정'에서 켭니다.", color = p.muted, fontSize = 13.sp)
                Row(Modifier.padding(vertical = 10.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                    Field(url, { url = it }, "계정·재생목록 주소", Modifier.weight(1f), 44, ImeAction.Done, ::add)
                    TextButton(::add, enabled = url.isNotBlank()) { Text("추가") }
                }
                if (wrong) Text("링크를 찾지 못했습니다", color = p.bad, fontSize = 12.sp)
                lib.subs.all.forEach { s ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).clickable(onClickLabel = "설정") { open = s }) {
                            Text(s.title, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(s.error ?: if (s.looked == 0L) "처음 살펴보는 중" else ago(s.looked) + " 살펴봄", color = if (s.error != null) p.bad else p.muted, fontSize = 12.sp, maxLines = 3)
                        }
                        TextButton({ open = s }) { Text("설정") }
                        TextButton({ lib.subs.remove(s) }) { Text("빼기", color = p.bad) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text("닫기", fontWeight = FontWeight.Bold) } },
        dismissButton = { if (lib.subs.all.isNotEmpty()) TextButton({ lib.host.scope.launch { lib.subs.look(lib.subs.all) } }, enabled = !lib.subs.looking) { Text(if (lib.subs.looking) "살펴보는 중" else "지금 살펴보기") } },
    )
}

/** What to download of one subscription, and how. */
@Composable
private fun SubDialog(lib: Library, s: Sub, onClose: () -> Unit) {
    val p = LocalPalette.current
    val want = s.want
    val sieve = s.sieve
    // However it is closed.
    DisposableEffect(s) { onDispose { lib.subs.save() } }
    AlertDialog(
        onClose, containerColor = p.back,
        title = { Text(s.title, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                SettingChoice("종류", want.sound, listOf(false, true), { if (it) "소리만" else "영상·사진" }) { s.want = want.copy(sound = it) }
                if (!want.sound) {
                    SettingChoice("화질", want.height, Want.HEIGHTS, Want::heightLabel) { s.want = want.copy(height = it) }
                    SettingSwitch("자막 넣기", "한국어·영어", want.subs) { s.want = want.copy(subs = !want.subs) }
                }
                SettingSwitch("글 내용도 저장", "텍스트 파일", want.text) { s.want = want.copy(text = !want.text) }
                if (lib.host.hides) SettingSwitch("비공개로 받기", "갤러리에 보이지 않습니다", want.hidden) { s.want = want.copy(hidden = !want.hidden) }
                SettingChoice("파일 이름", want.naming, Naming.entries, { it.label }, { it.example }) { s.want = want.copy(naming = it) }
                SettingChoice("폴더 나누기", want.folders, Folders.entries, { it.label }) { s.want = want.copy(folders = it) }
                SettingTitle("거르기")
                Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), Arrangement.spacedBy(8.dp)) {
                    Field(sieve.only, { s.sieve = sieve.copy(only = it) }, "제목에 이 말이 있는 것만", Modifier.fillMaxWidth(), 44, ImeAction.Next)
                    Field(sieve.without, { s.sieve = sieve.copy(without = it) }, "제목에 이 말이 있으면 빼기", Modifier.fillMaxWidth(), 44, ImeAction.Done)
                    Text("여러 낱말은 쉼표로 나눕니다", Modifier.padding(start = 4.dp), color = p.muted, fontSize = 12.sp)
                }
                Community.tab(s.url)?.takeIf { !Community.isTab(s.url) }?.let { posts ->
                    val there = lib.subs.all.firstOrNull { it.url == posts }
                    SettingSwitch("게시물도 구독", "채널에 쓰는 사진 글을 따로 살펴봅니다", there != null) { if (there != null) lib.subs.remove(there) else lib.subs.add(posts) }
                }
                if ("youtube.com" in s.url && !Community.isTab(s.url)) SettingSwitch("쇼츠도 받기", "끄면 쇼츠는 건너뜁니다", sieve.shorts) { s.sieve = sieve.copy(shorts = !sieve.shorts) }
                SettingChoice("짧은 영상 빼기", sieve.least, listOf(0, 60, 180, 600), { if (it == 0) "빼지 않음" else "${it / 60}분 미만" }) { s.sieve = sieve.copy(least = it) }
            }
        },
        confirmButton = { TextButton(onClose) { Text("확인", fontWeight = FontWeight.Bold) } },
    )
}

private fun ago(time: Long) = ((System.currentTimeMillis() - time) / 60_000).let { if (it < 1) "방금" else if (it < 60) "${it}분 전" else if (it < 48 * 60) "${it / 60}시간 전" else "${it / 1440}일 전" }

/** What the account saved on X itself. X may lock accounts that ask for much, so the user is told. */
@Composable
fun SavedOnXDialog(lib: Library, onClose: () -> Unit) {
    val p = LocalPalette.current
    var name by remember { mutableStateOf("") }
    val handle = name.trim().removePrefix("@")
    fun go(url: String) { lib.ask(listOf(url)); onClose() }
    AlertDialog(
        onClose, containerColor = p.back,
        title = { Text("X 북마크·좋아요 받기", fontSize = 18.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("로그인한 계정으로 X에 목록을 요청합니다. 한꺼번에 많이 받으면 X가 계정을 잠시 잠글 수 있으니, 조금씩 나눠 받는 것이 안전합니다.", fontSize = 14.sp)
                Pill("북마크 고르기", true) { go("https://x.com/i/bookmarks") }
                Text("좋아요는 내 아이디가 필요합니다", Modifier.padding(top = 6.dp), color = p.muted, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Field(name, { name = it }, "@아이디", Modifier.weight(1f), 44, ImeAction.Done)
                    TextButton({ go("https://x.com/$handle/likes") }, enabled = Regex("\\w{1,15}").matches(handle)) { Text("좋아요 고르기") }
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text("닫기") } },
    )
}

/** Keeps the first of each group, which takes the place of the others in the list. */
fun Library.removeCopies(groups: List<List<Kept>>) = host.scope.launch {
    // Two addresses may lead to one file, which must not go.
    val copies = withContext(Dispatchers.IO) { groups.flatMap { g -> g.drop(1).filter { host.apart(g[0], it) } } }
    var left = withContext(Dispatchers.IO) { copies.filter { host.exists(it) && !host.delete(it) } }
    // As in [removeWithFiles]: Android asks the user about what an earlier install has saved.
    if (left.isNotEmpty() && host.insist(left)) left = withContext(Dispatchers.IO) { left.filter { host.exists(it) && !host.delete(it) } }
    val gone = copies.map { it.at }.toSet() - left.map { it.at }.toSet()
    val first = groups.flatMap { g -> g.drop(1).filter { it.at in gone }.map { it.at to g[0] } }.toMap()
    for (i in items) if (i.files.any { it.at in first }) change(i) { files = files.map { first[it.at] ?: it }.distinctBy { it.at } }
    host.say(if (left.isEmpty()) "같은 파일 ${copies.size}개를 정리했습니다" else "${left.size}개는 지우지 못했습니다")
}

/** Files with the same content, more than one of each. Only what is in the list: the save folder may hold files that are none of this app's. */
@Composable
fun CopiesDialog(lib: Library, onClose: () -> Unit) {
    val p = LocalPalette.current
    var groups by remember { mutableStateOf<List<List<Kept>>?>(null) }
    LaunchedEffect(Unit) {
        val listed = lib.items.flatMap { it.files }.distinctBy { it.at }
        groups = withContext(Dispatchers.IO) { listed.filter { it.bytes > 0 && lib.host.exists(it) } }.groupBy { it.bytes to lib.host.secret(it) }.values.filter { it.size > 1 }
            .flatMap { same -> same.groupBy { lib.host.hash(it) }.filterKeys { it != null }.values.filter { it.size > 1 } }
            // The first one stays: the one with the shortest name.
            .map { g -> g.sortedWith(compareBy({ it.name.length }, { it.name })) }
            .map { g -> withContext(Dispatchers.IO) { g.take(1) + g.drop(1).filter { lib.host.apart(g[0], it) } } }.filter { it.size > 1 }
    }
    val extra = groups?.flatMap { it.drop(1) }.orEmpty()
    fun clean() { lib.removeCopies(groups.orEmpty()); onClose() }
    AlertDialog(
        onClose, containerColor = p.back,
        title = { Text("같은 파일 정리", fontSize = 18.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                when {
                    groups == null -> Text("목록에 있는 파일을 비교하는 중", color = p.muted, fontSize = 14.sp)
                    extra.isEmpty() -> Text("내용이 같은 파일이 없습니다", fontSize = 14.sp)
                    else -> {
                        Text("내용이 똑같은 파일을 하나씩만 남기고 ${extra.size}개(${sizeText(extra.sumOf { it.bytes })})를 ${if (lib.host.trash) "휴지통으로 보냅니다" else "지웁니다. 되돌릴 수 없습니다"}.", fontSize = 14.sp)
                        groups.orEmpty().forEach { g ->
                            Text("남김: ${g[0].name}", Modifier.padding(top = 10.dp), fontSize = 13.sp)
                            g.drop(1).forEach { Text("지움: ${it.name}", color = p.bad, fontSize = 12.sp) }
                        }
                    }
                }
            }
        },
        confirmButton = { if (extra.isNotEmpty()) TextButton(::clean) { Text("${extra.size}개 지우기", color = p.bad, fontWeight = FontWeight.Bold) } },
        dismissButton = { TextButton(onClose) { Text(if (extra.isEmpty()) "닫기" else "취소") } },
    )
}

/** Files of the save folder that are not in the list, of which the user takes some into it. */
@Composable
private fun StraysDialog(lib: Library, onClose: () -> Unit) {
    val p = LocalPalette.current
    var found by remember { mutableStateOf<List<Kept>?>(null) }
    var on by remember { mutableStateOf(emptySet<Kept>()) }
    LaunchedEffect(Unit) { lib.strays().let { found = it; on = it.toSet() } }
    val all = found.orEmpty().filter { it.kind != Kind.TEXT }
    val n = on.count { it.kind != Kind.TEXT }
    AlertDialog(
        onClose, containerColor = p.back,
        title = { Text("저장 폴더에서 목록 되살리기", fontSize = 18.sp, fontWeight = FontWeight.Bold) },
        text = {
            if (found == null) Text("저장 폴더를 살펴보는 중", color = p.muted, fontSize = 14.sp)
            else if (all.isEmpty()) Text("목록에 없는 파일이 없습니다", fontSize = 14.sp)
            else LazyColumn(Modifier.heightIn(max = 420.dp)) {
                item { Text("목록에 없는 파일이 ${all.size}개 있습니다. 고른 것을 목록에 넣습니다. 파일은 그대로 둡니다.", Modifier.padding(bottom = 8.dp), fontSize = 14.sp) }
                items(all, key = { it.at }) { f ->
                    CheckRow(f in on, { on = if (f in on) on - f else on + f }) {
                        Text(f.name, Modifier.weight(1f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                        Text(sizeText(f.bytes), color = p.muted, fontSize = 12.sp)
                    }
                }
            }
        },
        confirmButton = { if (all.isNotEmpty()) TextButton({ lib.adopt(found.orEmpty().filter(on::contains)).let { lib.host.say("${it}개를 목록에 넣었습니다") }; onClose() }, enabled = n > 0) { Text("${n}개 넣기", fontWeight = FontWeight.Bold) } },
        dismissButton = {
            TextButton(onClose) { Text(if (all.isEmpty()) "닫기" else "취소") }
            if (all.isNotEmpty()) TextButton({ on = if (on.isEmpty()) found.orEmpty().toSet() else emptySet() }) { Text(if (on.isEmpty()) "모두 고르기" else "모두 풀기") }
        },
    )
}

/** The links of a text that has other words in it, of which the user takes some. */
@Composable
internal fun FoundDialog(lib: Library, found: List<Links.Found>) {
    val p = LocalPalette.current
    val had = remember { found.map { it.url }.filter { lib.has(it) }.toSet() }
    var on by remember { mutableStateOf(found.map { it.url }.toSet() - had) }
    AlertDialog(
        { lib.chosen(emptyList()) }, containerColor = p.back,
        title = { Text("링크 ${found.size}개를 찾았습니다", fontSize = 18.sp, fontWeight = FontWeight.Bold) },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(found, key = { it.url }) { f ->
                    CheckRow(f.url in on, { on = if (f.url in on) on - f.url else on + f.url }) {
                        Column(Modifier.weight(1f)) {
                            if (f.words.isNotEmpty()) Text(f.words, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(f.url.substringAfter("://").removePrefix("www."), color = if (f.words.isEmpty()) p.text else p.muted, fontSize = if (f.words.isEmpty()) 13.sp else 12.sp, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                            if (f.url in had) Text("전에 받음", color = p.muted, fontSize = 12.sp)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton({ lib.chosen(found.map { it.url }.filter(on::contains)) }, enabled = on.isNotEmpty()) { Text("${on.size}개 받기", fontWeight = FontWeight.Bold) } },
        dismissButton = {
            TextButton({ lib.chosen(emptyList()) }) { Text("취소") }
            TextButton({ on = if (on.isEmpty()) found.map { it.url }.toSet() else emptySet() }) { Text(if (on.isEmpty()) "모두 고르기" else "모두 풀기") }
        },
    )
}

@Composable
private fun CheckRow(on: Boolean, onClick: () -> Unit, content: @Composable RowScope.() -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Icon(Icons.Check, if (on) "고름" else "고르지 않음", Modifier.size(18.dp), tint = if (on) p.good else p.track)
        content()
    }
}

/** Settings, list and subscriptions, without logins and files. */
fun Library.backup(): String = JSONObject().put("magpie", 1).put("prefs", prefs.backup()).put("items", items()).put("subs", subs.json()).toString(1)

/** Adds what [text] has. Null when it is not a backup. */
fun Library.restoreBackup(text: String): Int? {
    val o = runCatching { JSONObject(text) }.getOrNull()?.takeIf { it.has("magpie") } ?: return null
    o.optJSONObject("prefs")?.let(prefs::restore)
    subs.read(o.optJSONArray("subs")?.toString())
    subs.save()
    val known = items.map { it.key to it.sound }.toSet()
    val new = read(o.optJSONArray("items") ?: JSONArray()).filter { (it.key to it.sound) !in known }
    new.forEach { it.work = null }
    // Another device's files are not here, and Android there gave the same addresses to other files.
    new.forEach { i ->
        val (here, lost) = i.files.partition { f -> runCatching { host.exists(f) && host.look(f.at).let { it.name == f.name && it.bytes == f.bytes } }.getOrDefault(false) }
        i.files = here
        i.lost = (i.lost + lost).distinctBy { it.name }
    }
    addSaved(new)
    return new.size
}

/** Reads a backup and says how that went. */
fun Library.importBackup(text: String) = host.say(restoreBackup(text)?.let { "백업을 불러왔습니다. 목록에 ${it}개를 더했습니다" } ?: "까치 백업 파일이 아닙니다")

/** What both settings pages say about the list. */
@Composable
fun ListSettings(lib: Library, shell: Shell) {
    fun show(d: @Composable (() -> Unit) -> Unit) { shell.dialog = { d { shell.dialog = null } } }
    SettingRow("구독", if (lib.subs.all.isEmpty()) "새로 올라오면 저절로 받기" else "${lib.subs.all.size}개") { show { SubsDialog(lib, it) } }
    lib.items.filter { it.asleep }.let { w -> if (w.isNotEmpty()) SettingRow("때를 기다리는 것 지금 받기", "${w.size}개") { w.forEach { it.now = true } } }
    SettingRow("받은 통계") { show { StatsDialog(lib.items, it) } }
    if (lib.failed.isNotEmpty()) SettingRow("실패한 것 모두 다시 시도", "${lib.failed.size}개") { lib.retryAll() }
    SettingRow("같은 파일 정리") { show { CopiesDialog(lib, it) } }
    SettingRow("저장 폴더에서 목록 되살리기") { lib.host.beforeStrays { show { StraysDialog(lib, it) } } }
    SettingRow("백업 만들기", "설정·목록·구독 (로그인과 파일은 빼고)") { lib.host.export("magpie-backup.json") }
    SettingRow("백업 불러오기") { lib.host.import() }
    SettingRow("매주 자동 백업", lib.host.backupFolder ?: "폴더 고르기") { lib.host.chooseBackup() }
    if (lib.host.backupFolder != null) SettingRow("자동 백업 끄기") { lib.host.endBackup() }
    SettingRow("받은 목록 비우기", "즐겨찾기, 비공개로 받은 것과 파일은 남습니다", enabled = lib.items.any(lib::clears)) { lib.clear() }
}
