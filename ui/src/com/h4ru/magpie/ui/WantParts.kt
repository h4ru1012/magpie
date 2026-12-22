package com.h4ru.magpie.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.h4ru.magpie.Folders
import com.h4ru.magpie.Naming
import com.h4ru.magpie.Want

/** One of a few values, picked from a menu. */
@Composable
fun <T> SettingChoice(title: String, value: T, all: List<T>, label: (T) -> String, onPick: (T) -> Unit) {
    val p = LocalPalette.current
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable { open = true }.padding(horizontal = 20.dp, vertical = 13.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), fontSize = 15.sp)
        Box {
            Text(label(value), color = p.muted, fontSize = 13.sp)
            DropdownMenu(open, { open = false }, containerColor = p.field) {
                all.forEach { v ->
                    DropdownMenuItem({ Text(label(v), fontSize = 14.sp, fontWeight = if (v == value) FontWeight.Bold else FontWeight.Normal) }, { open = false; onPick(v) })
                }
            }
        }
    }
}

/** What both settings pages say about downloads. */
@Composable
fun WantSettings(prefs: Prefs) {
    val want = prefs.want
    fun onWant(w: Want) { prefs.want = w }
    SettingSwitch("받을 때마다 고르기", "링크를 넣으면 화질과 종류를 먼저 묻습니다", prefs.ask) { prefs.ask = !prefs.ask }
    SettingChoice("화질", want.height, Want.HEIGHTS, Want::heightLabel) { onWant(want.copy(height = it)) }
    SettingSwitch("소리만 받기", "영상 대신 소리 파일로 저장합니다", want.sound) { onWant(want.copy(sound = !want.sound)) }
    SettingSwitch("자막 넣기", "한국어·영어 자막이 있으면 영상 안에 넣습니다", want.subs) { onWant(want.copy(subs = !want.subs)) }
    SettingSwitch("여러 개면 골라서 저장", "글에 사진·영상이 여럿이면 그림을 보고 고릅니다", want.pick) { onWant(want.copy(pick = !want.pick)) }
    SettingSwitch("글 내용도 저장", "제목, 작성자, 본문을 텍스트 파일로 남깁니다", want.text) { onWant(want.copy(text = !want.text)) }
    SettingSwitch("생방송 녹화", "방송 중인 링크를 끝날 때까지 받습니다", want.live) { onWant(want.copy(live = !want.live)) }
    SettingChoice("파일 이름", want.naming, Naming.entries, { it.label }) { onWant(want.copy(naming = it)) }
    SettingChoice("폴더 나누기", want.folders, Folders.entries, { it.label }) { onWant(want.copy(folders = it)) }
    SettingChoice("한 번에 받는 개수", prefs.parallel, listOf(1, 2, 3, 4, 5), { "${it}개" }) { prefs.parallel = it }
    SettingChoice("속도 제한", want.rate, listOf(0, 500, 1000, 2000, 5000, 10000), { if (it == 0) "없음" else if (it < 1000) "초당 ${it}KB" else "초당 ${it / 1000}MB" }) { onWant(want.copy(rate = it)) }
    SettingSwitch("알아서 다시 시도", "연결이 안 되면 1분, 5분, 20분 뒤에 다시 받습니다", prefs.retry) { prefs.retry = !prefs.retry }
}

/** What both settings pages say about the list. */
@Composable
fun ListSettings(lib: Library, shell: Shell) {
    SettingRow("받은 통계") { shell.dialog = { StatsDialog(lib.items) { shell.dialog = null } } }
    SettingRow("받은 목록 비우기", "즐겨찾기와 파일은 남습니다", enabled = lib.items.any { !it.running && !it.fav }) { lib.clear() }
}

/** Asks how to download [count] links. */
@Composable
fun WantDialog(first: Want, count: Int, onCancel: () -> Unit, onStart: (Want) -> Unit) {
    val p = LocalPalette.current
    var want by remember { mutableStateOf(first) }
    var from by remember { mutableStateOf(first.from?.let(Want::clock).orEmpty()) }
    var to by remember { mutableStateOf(first.to?.let(Want::clock).orEmpty()) }
    val a = Want.seconds(from)
    val b = Want.seconds(to)
    val wrong = from.isNotBlank() && a == null || to.isNotBlank() && b == null || b != null && b <= (a ?: 0)
    fun start() { if (!wrong) onStart(want.copy(from = a, to = b)) }
    AlertDialog(
        onCancel, containerColor = p.back,
        title = { Text(if (count > 1) "링크 ${count}개 받기" else "받기", fontSize = 18.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                SettingChoice("종류", want.sound, listOf(false, true), { if (it) "소리만" else "영상·사진" }) { want = want.copy(sound = it) }
                if (!want.sound) {
                    SettingChoice("화질", want.height, Want.HEIGHTS, Want::heightLabel) { want = want.copy(height = it) }
                    SettingSwitch("자막 넣기", "한국어·영어", want.subs) { want = want.copy(subs = !want.subs) }
                }
                SettingSwitch("여러 개면 골라서 저장", "그림을 보고 고릅니다", want.pick) { want = want.copy(pick = !want.pick) }
                SettingSwitch("글 내용도 저장", "텍스트 파일", want.text) { want = want.copy(text = !want.text) }
                if (count == 1) {
                    Text("구간만 받기", Modifier.padding(start = 20.dp, top = 12.dp, bottom = 6.dp), fontSize = 15.sp)
                    Row(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        Field(from, { from = it }, "처음", Modifier.weight(1f), 44, ImeAction.Next)
                        Text("~", color = p.muted)
                        Field(to, { to = it }, "끝", Modifier.weight(1f), 44, ImeAction.Done, ::start)
                    }
                    Text(if (wrong) "3:20 처럼 적고, 끝은 처음보다 뒤여야 합니다" else "예: 3:20 ~ 5:00", Modifier.padding(start = 20.dp, top = 6.dp), color = if (wrong) p.bad else p.muted, fontSize = 12.sp)
                }
            }
        },
        confirmButton = { TextButton(::start, enabled = !wrong) { Text("받기", fontWeight = FontWeight.Bold) } },
        dismissButton = { TextButton(onCancel) { Text("취소") } },
    )
}
