package com.h4ru.magpie.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.h4ru.magpie.Want
import kotlinx.coroutines.delay
import org.json.JSONObject

/** What the screen and the player tell each other. All times are seconds. [from]: where to begin. */
class Playback(val from: Double, speed: Float, /** It was played to its end. */ val ended: () -> Unit) {
    var speed by mutableStateOf(speed)
    /** Where it is now. */
    @Volatile var at = from
    @Volatile var length = 0.0
    /** Again from the start when it is over. */
    var loops by mutableStateOf(false)
    /** The part that is played over and over. */
    var a by mutableStateOf<Double?>(null)
    var b by mutableStateOf<Double?>(null)

    /** Where to go now, null to go on: the end of the part has come. */
    fun jump(): Double? = b?.takeIf { at >= it }?.let { (a ?: 0.0).also { to -> at = to } }
    /** Where to begin again at the end of the file, null for not at all. */
    val whole: Double? get() = if (loops || a != null) a ?: 0.0 else null
}

/** How far the user has looked at long files. */
class Positions(private val host: Host) {
    private val all: LinkedHashMap<String, Int> by lazy {
        val o = host.get(KEY)?.let { runCatching { JSONObject(it) }.getOrNull() }
        LinkedHashMap<String, Int>().also { m -> o?.keys()?.forEach { k -> m[k] = o.optInt(k) } }
    }

    @Synchronized fun of(file: Kept): Int = all[file.at] ?: 0

    @Synchronized fun put(file: Kept, at: Double, length: Double) {
        // Nobody looks for the place in a short one, and one that is nearly over begins anew.
        val new = at.toInt().takeIf { length >= 60 && it >= 10 && it < length - maxOf(10.0, length * 0.03) }
        if (new == all[file.at]) return
        all.remove(file.at)
        if (new != null) all[file.at] = new
        while (all.size > MOST) all.remove(all.keys.first())
        host.put(KEY, JSONObject(all as Map<*, *>).toString())
    }

    private companion object { const val KEY = "positions"; const val MOST = 300 }
}

private val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
private var speed = 1f // stays from one file to the next until the app is closed

/** The player with what stands below it. */
@Composable
internal fun Playing(lib: Library, file: Kept) {
    val play = remember(file) { Playback(lib.places.of(file).toDouble(), speed) { lib.places.put(file, 0.0, 0.0) } }
    var told by remember(file) { mutableStateOf(play.from > 0) }
    fun keep() { if (play.length > 0) lib.places.put(file, play.at, play.length) }
    DisposableEffect(file) { onDispose(::keep) }
    LaunchedEffect(file) { while (true) { delay(5000); keep(); told = false } }
    Column(Modifier.fillMaxSize()) {
        lib.host.Player(file, Modifier.weight(1f).fillMaxWidth(), play)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Choices("${number(play.speed)}배속", play.speed != 1f, SPEEDS.map { s -> Triple("${number(s)}배속", s == play.speed) { play.speed = s; speed = s } })
            val a = play.a
            val b = play.b
            fun clock(t: Double) = Want.clock(t.toInt())
            Choices(
                if (b != null) "${clock(a ?: 0.0)}~${clock(b)} 반복" else if (a != null) "${clock(a)}부터 반복" else if (play.loops) "전체 반복" else "반복", play.whole != null || b != null,
                listOfNotNull(
                    Triple("전체 반복", play.loops && a == null && b == null) { play.a = null; play.b = null; play.loops = true },
                    Triple("지금 위치부터", false) { play.a = play.at; if ((play.b ?: Double.MAX_VALUE) <= play.at + 0.5) play.b = null },
                    Triple("지금 위치까지", false) { if (play.at > (play.a ?: 0.0) + 0.5) play.b = play.at },
                    Triple("반복 끄기", false) { play.a = null; play.b = null; play.loops = false }.takeIf { play.whole != null || b != null },
                ),
            )
            if (told) Text("${Want.clock(play.from.toInt())}부터 이어서 봅니다", color = Color.Gray, fontSize = 12.sp)
        }
    }
}

private fun number(s: Float) = "$s".removeSuffix(".0")

@Composable
private fun Choices(text: String, on: Boolean, all: List<Triple<String, Boolean, () -> Unit>>) = Box {
    var menu by remember { mutableStateOf(false) }
    Text("$text ▾", Modifier.clip(RoundedCornerShape(percent = 50)).background(if (on) Color.White else Color(0xFF2A2A2A)).clickable { menu = true }.padding(horizontal = 14.dp, vertical = 8.dp), color = if (on) Color.Black else Color.White, fontSize = 13.sp, maxLines = 1)
    DropdownMenu(menu, { menu = false }, containerColor = LocalPalette.current.field) {
        all.forEach { (label, now, run) -> DropdownMenuItem({ Text(label, fontSize = 14.sp, fontWeight = if (now) FontWeight.Bold else FontWeight.Normal) }, { menu = false; run() }) }
    }
}
