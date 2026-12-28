package com.h4ru.magpie.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.h4ru.magpie.Convert
import com.h4ru.magpie.DownloadException
import com.h4ru.magpie.Facts
import com.h4ru.magpie.Kind
import com.h4ru.magpie.Want
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** What the user asked of one file. [to] null: until the end. */
class Making(val to: Convert.To, val from: Int, val until: Int?, val megabytes: Int, val width: Int)

/** Makes a new file from [file] and adds it to the item. */
fun Library.convert(item: Item, file: Kept, m: Making) {
    if (item.making != null) return
    item.making = "${m.to.label} 준비 중"
    host.busy(true)
    item.makingJob = host.scope.launch {
        val dir = host.workDir()
        try {
            val made = host.withPath(file) { input ->
                val facts = Facts.read(host.ffmpeg(listOf("-i", input)) {}.second)
                if (m.from >= facts.seconds && facts.seconds > 0) throw DownloadException("이 파일은 ${Want.clock(facts.seconds.toInt())} 길이입니다")
                val end = if (file.kind == Kind.SOUND) file.name.substringAfterLast('.') else m.to.end
                val out = File(dir, "out.$end")
                val until = m.until ?: Int.MAX_VALUE
                val length = if (m.to == Convert.To.SHRINK) facts.seconds else minOf(facts.seconds, until.toDouble()) - m.from
                suspend fun run(args: List<String>) {
                    val (code, said) = host.ffmpeg(args) { l -> Convert.done(l)?.let { item.making = "${m.to.label} ${(it / length.coerceAtLeast(0.1) * 100).toInt().coerceIn(0, 100)}%" } }
                    if (code != 0 || out.length() == 0L) { System.err.println(said.takeLast(1500)); throw DownloadException("변환하지 못했습니다") }
                }
                when (m.to) {
                    Convert.To.GIF -> run(Convert.gif(input, out.path, m.from, m.until ?: (m.from + 5), m.width))
                    Convert.To.TRIM -> run(Convert.trim(input, out.path, m.from, m.until, file.kind == Kind.VIDEO))
                    Convert.To.FRAME -> run(Convert.frame(input, out.path, m.from.toDouble()))
                    Convert.To.SHRINK -> {
                        if (file.bytes in 1..m.megabytes * 1_000_000L) throw DownloadException("이미 ${m.megabytes}MB보다 작습니다")
                        // The encoder keeps to the asked rate only roughly.
                        for (part in listOf(0.93, 0.8, 0.65)) {
                            run(Convert.shrink(input, out.path, facts, m.megabytes, part) ?: throw DownloadException("너무 길어서 ${m.megabytes}MB로 줄이면 알아볼 수 없습니다. 먼저 구간을 잘라 주세요"))
                            if (out.length() <= m.megabytes * 1_000_000L) break
                        }
                    }
                }
                val tag = when (m.to) { Convert.To.SHRINK -> "${m.megabytes}MB"; Convert.To.FRAME -> "장면"; else -> "구간" }
                host.keep(item, out, file.name.substringBeforeLast('.').take(90) + "_$tag.$end")
            }
            change(item) { files = files + made.copy(made = true) }
            host.say("만들었습니다: ${made.name} (${sizeText(made.bytes)})")
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            if (e !is DownloadException) e.printStackTrace()
            host.say(e.message ?: "변환하지 못했습니다")
        } finally {
            dir.deleteRecursively()
            item.making = null
            if (idle) host.busy(false)
        }
    }
}

/** Pictures that not every program opens. */
fun Item.odd() = files.filter { it.kind == Kind.PHOTO && it.name.substringAfterLast('.').lowercase() in setOf("webp", "heic", "avif", "bmp", "png") }

/** Makes a JPG of each of [files] and adds it to the item. */
fun Library.toJpeg(item: Item, files: List<Kept>) {
    if (item.making != null) return
    item.making = "JPG 만드는 중"
    host.busy(true)
    item.makingJob = host.scope.launch {
        var done = 0
        try {
            for (f in files) {
                val name = f.name.substringBeforeLast('.') + ".jpg"
                if (item.files.any { it.made && it.name == name && host.exists(it) }) continue
                val dir = host.workDir()
                try {
                    val out = File(dir, "out.jpg")
                    val made = host.withPath(f) { if (host.jpeg(it, out) && out.length() > 0) host.keep(item, out, name) else throw DownloadException("변환하지 못했습니다: ${f.name}") }
                    change(item) { this.files = this.files + made.copy(made = true) }
                    done++
                    item.making = "JPG 만드는 중 $done/${files.size}"
                } finally { dir.deleteRecursively() }
            }
            host.say(if (done == 0) "이미 JPG로 만들어 두었습니다" else "JPG ${done}개를 만들었습니다. 원본은 그대로 있습니다")
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            if (e !is DownloadException) e.printStackTrace()
            host.say(if (e is DownloadException) e.message!! else "변환하지 못했습니다")
        } finally {
            item.making = null
            if (idle) host.busy(false)
        }
    }
}

@Composable
fun ConvertDialog(files: List<Kept>, to: Convert.To, onCancel: () -> Unit, onStart: (Kept, Making) -> Unit) {
    val p = LocalPalette.current
    var file by remember { mutableStateOf(files.first()) }
    var from by remember { mutableStateOf("0:00") }
    var until by remember { mutableStateOf(if (to == Convert.To.GIF) "0:05" else "") }
    var size by remember { mutableIntStateOf(10) }
    var width by remember { mutableIntStateOf(480) }
    val a = Want.seconds(from.ifBlank { "0" })
    val b = Want.seconds(until)
    val range = to == Convert.To.GIF || to == Convert.To.TRIM
    val wrong = when {
        to == Convert.To.SHRINK -> null
        a == null || range && until.isNotBlank() && b == null -> "3:20 처럼 적어 주세요"
        range && b != null && b <= a -> "끝은 처음보다 뒤여야 합니다"
        to == Convert.To.GIF && (b == null || b - a > 60) -> "GIF 는 60초까지 만들 수 있습니다"
        else -> null
    }
    AlertDialog(
        onCancel, containerColor = p.back,
        title = { Text(to.label, fontSize = 18.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column {
                if (files.size > 1) SettingChoice("파일", file, files, { "${files.indexOf(it) + 1}번 · ${sizeText(it.bytes)}" }) { file = it }
                when (to) {
                    Convert.To.SHRINK -> SettingChoice("크기", size, Convert.TARGETS.map { it.first }, { s -> Convert.TARGETS.first { it.first == s }.second }) { size = it }
                    Convert.To.FRAME -> Field(from, { from = it }, "언제 (예: 1:05)", Modifier.padding(horizontal = 16.dp), 44, ImeAction.Done)
                    else -> Row(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        Field(from, { from = it }, "처음", Modifier.weight(1f), 44, ImeAction.Next)
                        Text("~", color = p.muted)
                        Field(until, { until = it }, "끝", Modifier.weight(1f), 44, ImeAction.Done)
                    }
                }
                if (to == Convert.To.GIF) SettingChoice("너비", width, listOf(320, 480, 640), { "${it}px" }) { width = it }
                Text(wrong ?: "원본은 그대로 두고 새 파일을 만듭니다", Modifier.padding(start = 20.dp, top = 8.dp), color = if (wrong != null) p.bad else p.muted, fontSize = 12.sp)
            }
        },
        confirmButton = { TextButton({ onStart(file, Making(to, a ?: 0, b.takeIf { range }, size, width)) }, enabled = wrong == null) { Text("만들기", fontWeight = FontWeight.Bold) } },
        dismissButton = { TextButton(onCancel) { Text("취소") } },
    )
}
