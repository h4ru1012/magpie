package com.h4ru.magpie.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.h4ru.magpie.Links

class Palette(
    val back: Color, val text: Color, val muted: Color, val line: Color, val field: Color,
    val track: Color, val good: Color, val bad: Color,
)

private val Light = Palette(
    back = Color(0xFFFCFCFC), text = Color(0xFF111111), muted = Color(0xFF767676), line = Color(0xFFF0F0F0),
    field = Color(0xFFF0F0F0), track = Color(0xFFE0E0E0), good = Color(0xFF2E7D32), bad = Color(0xFFC62828),
)
private val Dark = Palette(
    back = Color(0xFF0A0A0A), text = Color(0xFFF3F4F6), muted = Color(0xFF8C8C8C), line = Color(0xFF1E1E1E),
    field = Color(0xFF1C1C1C), track = Color(0xFF333333), good = Color(0xFF66BB6A), bad = Color(0xFFEF6B66),
)

val LocalPalette = staticCompositionLocalOf { Light }

@Composable
fun MagpieTheme(dark: Boolean, content: @Composable () -> Unit) {
    val p = if (dark) Dark else Light
    val colors = if (dark) darkColorScheme(primary = p.text, onPrimary = p.back, background = p.back, surface = p.back, onSurface = p.text, error = p.bad)
    else lightColorScheme(primary = p.text, onPrimary = p.back, background = p.back, surface = p.back, onSurface = p.text, error = p.bad)
    CompositionLocalProvider(LocalPalette provides p) {
        MaterialTheme(colors) { Surface(Modifier.fillMaxSize(), color = p.back, contentColor = p.text, content = content) }
    }
}

@Composable
fun Header(title: String, count: Int, onSettings: () -> Unit, /** Inside a folder. */ onBack: (() -> Unit)? = null, buttons: @Composable () -> Unit = {}) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(start = if (onBack == null) 20.dp else 8.dp, end = 8.dp, top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) IconButton(onBack) { Icon(Icons.Back, "뒤로", Modifier.size(22.dp)) }
        Text(title, Modifier.weight(1f), fontSize = if (onBack == null) 32.sp else 22.sp, fontWeight = FontWeight.Black, letterSpacing = if (onBack == null) (-1).sp else 0.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (count > 0) Text("${count}개", color = p.muted, fontSize = 13.sp)
        buttons()
        IconButton(onSettings) { Icon(Icons.Settings, "설정", Modifier.size(20.dp)) }
    }
}

@Composable
fun UpdateBanner(text: String, button: String, enabled: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clip(RoundedCornerShape(16.dp)).background(p.field).padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, Modifier.weight(1f), fontSize = 13.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
        TextButton(onClick, enabled = enabled) { Text(button, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
    }
}

@Composable
fun EmptyHint(modifier: Modifier, second: String) {
    val p = LocalPalette.current
    Column(modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Text("링크를 아래에 붙여넣으세요", color = p.muted, fontSize = 15.sp)
        Text(second, color = p.muted, fontSize = 13.sp)
    }
}

/** A pill-shaped field. Material's own needs 56 dp and cuts the text off below that. */
@Composable
fun Field(
    value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier,
    height: Int = 52, action: ImeAction = ImeAction.Go, onAction: () -> Unit = {}, trailing: @Composable () -> Unit = {},
) {
    val p = LocalPalette.current
    // What is put in from outside leaves the cursor behind it, or the next link would be pasted into the middle.
    var field by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    if (field.text != value) field = TextFieldValue(value, TextRange(value.length))
    BasicTextField(
        field, { new -> val changed = new.text != field.text; field = new; if (changed) onChange(new.text) }, modifier.height(height.dp), singleLine = true,
        textStyle = TextStyle(color = p.text, fontSize = 15.sp), cursorBrush = SolidColor(p.text),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = action),
        keyboardActions = KeyboardActions { onAction() },
        decorationBox = { inner ->
            Row(
                Modifier.fillMaxSize().clip(RoundedCornerShape(percent = 50)).background(p.field).padding(start = 20.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f), Alignment.CenterStart) {
                    if (value.isEmpty()) Text(hint, color = p.muted, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    inner()
                }
                trailing()
            }
        },
    )
}

@Composable
fun LinkBar(value: String, onChange: (String) -> Unit, hint: String, pasteLabel: String, onPaste: () -> Unit, onOptions: () -> Unit, onSubmit: () -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Field(value, onChange, hint, Modifier.weight(1f), onAction = onSubmit) {
            if (value.isNotBlank()) IconButton(onOptions) { Icon(Icons.Settings, "골라서 받기", Modifier.size(18.dp), tint = p.muted) }
            IconButton(onPaste) { Icon(Icons.Paste, pasteLabel, Modifier.size(20.dp), tint = p.muted) }
        }
        Surface(onSubmit, Modifier.size(52.dp), enabled = value.isNotBlank(), shape = CircleShape, color = p.text, contentColor = p.back) {
            Box(contentAlignment = Alignment.Center) { Icon(Icons.Down, "받기", Modifier.size(22.dp)) }
        }
    }
}

/** Shows [newest], the first item, when it changes. By itself a keyed list stays at the item it showed and hides new ones above. */
@Composable
fun rememberListState(newest: Any?): LazyListState {
    val state = rememberLazyListState()
    LaunchedEffect(newest) { state.scrollToItem(0) }
    return state
}

enum class Status { Busy, Paused, Failed, Done }

/** With [more] it is in the menu and not shown at once. */
class Action(val label: String, val more: Boolean = false, val bad: Boolean = false, val run: () -> Unit)

/** One download. Tapping the row shows its actions, tapping the picture opens the file. */
@Composable
fun DownloadRow(
    title: String, url: String, detail: String, status: Status, progress: Float?, picture: ImageBitmap?,
    onOpen: (() -> Unit)?, onCancel: () -> Unit, onRetry: () -> Unit, actions: List<Action>,
    /** Whether it is among those the user picks, null when nothing is being picked. */
    marked: Boolean?, onMark: () -> Unit,
) {
    val p = LocalPalette.current
    var open by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().background(if (marked == true) p.field else Color.Transparent).animateContentSize().combinedClickable(onLongClickLabel = "여러 개 고르기", onLongClick = onMark) { if (marked != null) onMark() else open = !open }.padding(horizontal = 20.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(p.field).then(if (onOpen != null && marked == null) Modifier.clickable(onClickLabel = "열기", onClick = onOpen) else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                if (picture != null) Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                else Text(letter(url), color = p.muted, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                Text(title.removePrefix("https://").removePrefix("www."), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = if (open) 6 else 1, overflow = TextOverflow.Ellipsis)
                Text(
                    detail, color = if (status == Status.Failed) p.bad else p.muted, fontSize = 12.sp, lineHeight = 17.sp,
                    maxLines = if (open) 12 else if (status == Status.Failed) 2 else 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            Box(Modifier.size(40.dp), Alignment.Center) {
                if (marked != null) Icon(Icons.Check, if (marked) "고름" else "고르지 않음", Modifier.size(20.dp), tint = if (marked) p.good else p.track)
                else when (status) {
                    Status.Busy -> IconButton(onCancel) {
                        if (progress != null) CircularProgressIndicator({ progress }, Modifier.size(30.dp), p.text, 2.5.dp, p.track, StrokeCap.Round)
                        else CircularProgressIndicator(Modifier.size(30.dp), p.text, 2.5.dp, p.track, StrokeCap.Round)
                        Icon(Icons.Close, "취소", Modifier.size(12.dp), tint = p.muted)
                    }
                    Status.Paused -> IconButton(onRetry) { Icon(Icons.Play, "이어받기", Modifier.size(20.dp)) }
                    Status.Failed -> IconButton(onRetry) { Icon(Icons.Retry, "다시 시도", Modifier.size(20.dp), tint = p.bad) }
                    Status.Done -> Icon(Icons.Check, "완료", Modifier.size(20.dp), tint = p.good)
                }
            }
        }
        if (open && marked == null && actions.isNotEmpty()) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 46.dp, bottom = 8.dp)) {
            actions.filter { !it.more }.forEach { a -> TextButton(a.run, contentPadding = PaddingValues(horizontal = 12.dp)) { Text(a.label, fontSize = 13.sp) } }
            val rest = actions.filter { it.more }
            if (rest.isNotEmpty()) Box {
                var menu by remember { mutableStateOf(false) }
                TextButton({ menu = true }, contentPadding = PaddingValues(horizontal = 12.dp)) { Text("더 보기", fontSize = 13.sp) }
                DropdownMenu(menu, { menu = false }, containerColor = p.field) {
                    rest.forEach { a -> DropdownMenuItem({ Text(a.label, color = if (a.bad) p.bad else p.text, fontSize = 14.sp) }, { menu = false; a.run() }) }
                }
            }
        }
        HorizontalDivider(color = p.line)
    }
}

private fun letter(url: String): String = Links.host(url)?.let(Links::domain).orEmpty().take(1).uppercase()

fun sizeText(bytes: Long): String = when {
    bytes >= 1L shl 30 -> "%.1fGB".format(bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 -> "%.1fMB".format(bytes / (1L shl 20).toDouble())
    else -> "${(bytes + 1023) / 1024}KB"
}

@Composable
fun SettingTitle(text: String) = Text(text, Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 4.dp), color = LocalPalette.current.muted, fontSize = 13.sp, fontWeight = FontWeight.Bold)

@Composable
fun SettingRow(title: String, value: String = "", good: Boolean = false, enabled: Boolean = true, bad: Boolean = false, onClick: () -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().clickable(enabled, onClick = onClick).padding(horizontal = 20.dp, vertical = 13.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Text(title, color = if (bad) p.bad else if (enabled) p.text else p.muted, fontSize = 15.sp)
        Text(value, Modifier.weight(1f), color = if (good) p.good else p.muted, fontSize = 13.sp, textAlign = TextAlign.End, maxLines = 1, overflow = TextOverflow.StartEllipsis)
    }
}

@Composable
fun SettingSwitch(title: String, detail: String, on: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp)
            Text(detail, color = p.muted, fontSize = 13.sp)
        }
        Switch(on, { onClick() }, colors = SwitchDefaults.colors(checkedTrackColor = p.good, checkedThumbColor = Color.White))
    }
}

/** An address typed by hand, for sites without a row of their own. */
@Composable
fun SiteField(value: String, onChange: (String) -> Unit, enabled: Boolean, onOpen: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        Field(value, onChange, "다른 사이트 (예: vimeo.com)", Modifier.weight(1f), height = 46, onAction = { if (enabled && value.isNotBlank()) onOpen() })
        TextButton(onOpen, enabled = enabled && value.isNotBlank()) { Text("로그인") }
    }
}
