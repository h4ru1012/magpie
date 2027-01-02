package com.h4ru.magpie.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import com.h4ru.magpie.Folders
import com.h4ru.magpie.Links
import com.h4ru.magpie.Listing
import com.h4ru.magpie.Posts
import com.h4ru.magpie.TweetParser
import com.h4ru.magpie.Naming
import com.h4ru.magpie.Sieve
import com.h4ru.magpie.Community
import com.h4ru.magpie.Want
import kotlinx.coroutines.CancellationException

/** One of a few values, picked from a menu. */
@Composable
fun <T> SettingChoice(title: String, value: T, all: List<T>, label: (T) -> String, example: ((T) -> String)? = null, onPick: (T) -> Unit) {
    val p = LocalPalette.current
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable { open = true }.padding(horizontal = 20.dp, vertical = 13.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), fontSize = 15.sp)
        Box {
            Text(label(value), color = p.muted, fontSize = 13.sp)
            DropdownMenu(open, { open = false }, containerColor = p.field) {
                all.forEach { v ->
                    DropdownMenuItem({
                        Column {
                            Text(label(v), fontSize = 14.sp, fontWeight = if (v == value) FontWeight.Bold else FontWeight.Normal)
                            example?.let { Text(it(v), color = p.muted, fontSize = 12.sp) }
                        }
                    }, { open = false; onPick(v) })
                }
            }
        }
    }
}

/** What both settings pages say about downloads. */
@Composable
fun WantSettings(prefs: Prefs, /** Whether this device knows when it is charged. */ power: Boolean = false) {
    val want = prefs.want
    fun onWant(w: Want) { prefs.want = w }
    SettingSwitch("받을 때마다 고르기", "링크를 넣으면 화질과 종류를 먼저 묻습니다", prefs.ask) { prefs.ask = !prefs.ask }
    SettingChoice("화질", want.height, Want.HEIGHTS, Want::heightLabel) { onWant(want.copy(height = it)) }
    SettingSwitch("소리만 받기", "영상 대신 소리 파일로 저장합니다", want.sound) { onWant(want.copy(sound = !want.sound)) }
    SettingSwitch("자막 넣기", "한국어·영어 자막이 있으면 영상 안에 넣습니다", want.subs) { onWant(want.copy(subs = !want.subs)) }
    SettingSwitch("여러 개면 골라서 저장", "글에 사진·영상이 여럿이면 그림을 보고 고릅니다", want.pick) { onWant(want.copy(pick = !want.pick)) }
    SettingSwitch("글 내용도 저장", "제목, 작성자, 본문을 텍스트 파일로 남깁니다", want.text) { onWant(want.copy(text = !want.text)) }
    SettingSwitch("표지 그림 저장", "영상의 표지(썸네일)를 원래 크기로 함께 저장합니다", want.cover) { onWant(want.copy(cover = !want.cover)) }
    SettingSwitch("챕터별로 나누기", "챕터가 있는 영상·음악을 챕터마다 파일 하나로 저장합니다", want.chapters) { onWant(want.copy(chapters = !want.chapters)) }
    SettingSwitch("광고 구간 빼기", "유튜브 영상 속 광고와 인트로를 잘라 냅니다. 이용자들이 표시한 구간(SponsorBlock)을 씁니다", want.skip) { onWant(want.copy(skip = !want.skip)) }
    SettingSwitch("생방송 녹화", "방송을 끝날 때까지 받습니다. 예정된 방송은 시작할 때까지 기다립니다", want.live) { onWant(want.copy(live = !want.live)) }
    SettingChoice("파일 이름", want.naming, Naming.entries, { it.label }, { it.example }) { onWant(want.copy(naming = it)) }
    SettingChoice("폴더 나누기", want.folders, Folders.entries, { it.label }, { when (it) { Folders.NONE -> "한 폴더에 저장하고 목록으로 봅니다"; Folders.SITE -> "저장 폴더와 첫 화면을 사이트 폴더로 나눕니다"; Folders.AUTHOR -> "사이트 폴더 안에 계정 폴더를 만듭니다" } }) { onWant(want.copy(folders = it)) }
    SettingChoice("받기 시작하는 때", prefs.start, Start.entries.filter { it != Start.POWER || power }, { it.label }) { prefs.start = it }
    SettingChoice("한 번에 받는 개수", prefs.parallel, listOf(1, 2, 3, 4, 5), { "${it}개" }) { prefs.parallel = it }
    SettingChoice("속도 제한", want.rate, listOf(0, 500, 1000, 2000, 5000, 10000), { if (it == 0) "없음" else if (it < 1000) "초당 ${it}KB" else "초당 ${it / 1000}MB" }) { onWant(want.copy(rate = it)) }
    SettingSwitch("알아서 다시 시도", "연결이 안 되면 1분, 5분, 20분 뒤에 다시 받습니다", prefs.retry) { prefs.retry = !prefs.retry }
}

private val IN_LIST = Regex("""[?&]list=([\w-]+)""")

/** Asks how to download [links]. For one link it finds out what is there: the sizes, or the videos of a list. */
@Composable
fun WantDialog(lib: Library, links: List<String>, onCancel: () -> Unit, onStart: (List<String>, Want) -> Unit) {
    val p = LocalPalette.current
    var want by remember { mutableStateOf(lib.prefs.want) }
    var from by remember { mutableStateOf("") }
    var to by remember { mutableStateOf("") }
    var url by remember { mutableStateOf(links.singleOrNull()) }
    var listing by remember { mutableStateOf<Listing?>(null) }
    var looking by remember { mutableStateOf(false) }
    var why by remember { mutableStateOf<String?>(null) }
    var chosen by remember { mutableStateOf<Set<String>>(emptySet()) }
    val a = Want.seconds(from)
    val b = Want.seconds(to)
    val entries = listing?.entries.orEmpty()
    // A whole account must not come because its list was not there yet.
    val list = url?.let(Links::isList) == true
    val cutting = links.size == 1 && entries.isEmpty() && !list
    val wrong = cutting && (from.isNotBlank() && a == null || to.isNotBlank() && b == null || b != null && b <= (a ?: 0))
    val can = !wrong && if (entries.isEmpty()) !list else chosen.isNotEmpty()

    LaunchedEffect(url) {
        // X: nothing to learn that would be worth another question to it.
        val u = url?.takeIf { TweetParser.tweetId(it) == null && !Posts.isHere(it) } ?: return@LaunchedEffect
        looking = true
        why = null
        try {
            listing = lib.list(u, 300)
            if (list && listing?.entries.isNullOrEmpty()) why = "여기에는 고를 것이 없습니다"
        } catch (e: CancellationException) { throw e } catch (e: Exception) { why = e.message } finally { looking = false }
    }
    fun start() { if (can) onStart(if (entries.isEmpty()) url?.let(::listOf) ?: links else entries.map { it.url }.filter { it in chosen }, if (cutting) want.copy(from = a, to = b) else want) }
    var find by remember(url) { mutableStateOf("") } // another list has other titles
    val shown = Sieve(only = find).let { s -> entries.filter(s::takes) }
    fun size(h: Int?) = listing?.size(h)?.let { " · 약 ${sizeText(it)}" }.orEmpty()

    AlertDialog(
        onCancel, containerColor = p.back,
        title = { Text(listing?.title?.ifBlank { null } ?: if (links.size > 1) "링크 ${links.size}개 받기" else "받기", fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            LazyColumn {
                item {
                    if (looking) Row(Modifier.padding(start = 20.dp, bottom = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp), p.text, 2.dp)
                        Text("무엇이 있는지 알아보는 중", color = p.muted, fontSize = 13.sp)
                    }
                    why?.let { Text(it, Modifier.padding(start = 20.dp, bottom = 8.dp), color = p.muted, fontSize = 12.sp) }
                    if (entries.isEmpty()) IN_LIST.find(url.orEmpty())?.takeIf { "youtu" in url.orEmpty() && !Links.isList(url.orEmpty()) }?.let { m ->
                        SettingRow("이 재생목록에서 고르기") { listing = null; url = "https://www.youtube.com/playlist?list=${m.groupValues[1]}" }
                    }
                    url?.takeIf { !Community.isTab(it) }?.let(Community::tab)?.let { posts ->
                        SettingRow("이 채널의 게시물에서 고르기") { listing = null; chosen = emptySet(); url = posts }
                    }
                    SettingChoice("종류", want.sound, listOf(false, true), { if (it) "소리만" + (listing?.sound?.takeIf { s -> s > 0 }?.let { s -> " · 약 ${sizeText(s)}" }.orEmpty()) else "영상·사진" }) { want = want.copy(sound = it) }
                    if (!want.sound) {
                        SettingChoice("화질", want.height, Want.HEIGHTS, { Want.heightLabel(it) + size(it) }) { want = want.copy(height = it) }
                        SettingSwitch("자막 넣기", "한국어·영어", want.subs) { want = want.copy(subs = !want.subs) }
                        SettingSwitch("여러 개면 골라서 저장", "그림을 보고 고릅니다", want.pick) { want = want.copy(pick = !want.pick) }
                    }
                    SettingSwitch("글 내용도 저장", "텍스트 파일", want.text) { want = want.copy(text = !want.text) }
                    SettingSwitch("표지 그림 저장", "원래 크기", want.cover) { want = want.copy(cover = !want.cover) }
                    SettingSwitch("챕터별로 나누기", "챕터가 있을 때", want.chapters) { want = want.copy(chapters = !want.chapters) }
                    if (links.any { "youtu" in it }) SettingSwitch("광고 구간 빼기", "이용자들이 표시한 구간", want.skip) { want = want.copy(skip = !want.skip) }
                    SettingSwitch("생방송 녹화", "시작 전이면 기다립니다", want.live) { want = want.copy(live = !want.live) }
                    if (cutting) {
                        Text("구간만 받기", Modifier.padding(start = 20.dp, top = 12.dp, bottom = 6.dp), fontSize = 15.sp)
                        Row(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                            Field(from, { from = it }, "처음", Modifier.weight(1f), 44, ImeAction.Next)
                            Text("~", color = p.muted)
                            Field(to, { to = it }, "끝", Modifier.weight(1f), 44, ImeAction.Done, ::start)
                        }
                        Text(if (wrong) "3:20 처럼 적고, 끝은 처음보다 뒤여야 합니다" else "예: 3:20 ~ 5:00" + (listing?.seconds?.takeIf { it > 0 }?.let { " (전체 ${Want.clock(it)})" }.orEmpty()), Modifier.padding(start = 20.dp, top = 6.dp), color = if (wrong) p.bad else p.muted, fontSize = 12.sp)
                    }
                    if (entries.size > 8) Field(find, { find = it }, "제목으로 거르기", Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp), 44, ImeAction.Done)
                    if (entries.any { !Links.isList(it.url) }) Row(Modifier.padding(start = 20.dp, end = 12.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${entries.size}개 가운데 ${chosen.size}개", Modifier.weight(1f), color = p.muted, fontSize = 13.sp)
                        TextButton({ chosen = if (chosen.isEmpty()) shown.map { it.url }.filterNot { Links.isList(it) || lib.has(it, want) }.toSet() else emptySet() }) { Text(if (chosen.isEmpty()) "안 받은 것 모두" else "모두 풀기") }
                    }
                }
                items(shown, key = { it.url }) { e ->
                    val on = e.url in chosen
                    // A channel's playlists: what is in one is chosen after it is opened, or its first videos would all come.
                    val inner = Links.isList(e.url)
                    Row(Modifier.fillMaxWidth().clickable { if (inner) { listing = null; chosen = emptySet(); url = e.url } else chosen = if (on) chosen - e.url else chosen + e.url }.padding(horizontal = 20.dp, vertical = 9.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                        if (!inner) Icon(Icons.Check, if (on) "고름" else "고르지 않음", Modifier.size(18.dp), tint = if (on) p.good else p.track)
                        Text(e.title, Modifier.weight(1f), fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(if (inner) "열기" else if (lib.has(e.url, want)) "받음" else if (e.seconds > 0) Want.clock(e.seconds) else "", color = p.muted, fontSize = 12.sp)
                    }
                }
            }
        },
        confirmButton = { TextButton(::start, enabled = can) { Text(if (entries.isEmpty()) "받기" else "${chosen.size}개 받기", fontWeight = FontWeight.Bold) } },
        dismissButton = { TextButton(onCancel) { Text("취소") } },
    )
}
