package com.h4ru.magpie.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.h4ru.magpie.Kind
import kotlinx.coroutines.launch

/** Shows files inside the app, beginning with the [first] of [item]. After its last one come those of the next in [items]. */
@Composable
internal fun Viewer(lib: Library, items: List<Item>, item: Item, first: Int, onClose: () -> Unit) {
    // As they are now: what comes in while somebody looks must not move the pages.
    val pages = remember { (if (item in items) items else listOf(item)).filter { it === item || !it.running }.flatMap { i -> i.files.map { i to it } } }
    val start = remember { pages.indexOfFirst { it.first === item } + first }
    if (start !in pages.indices) return onClose()
    val state = rememberPagerState(start) { pages.size }
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    var zoomed by remember { mutableStateOf(false) }
    val (now, file) = pages[state.currentPage]
    fun go(by: Int) { (state.currentPage + by).let { if (it in pages.indices) scope.launch { state.animateScrollToPage(it) } } }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Column(
        Modifier.fillMaxSize().background(Color.Black).clickable(enabled = false) {}.focusRequester(focus).focusable().onKeyEvent { e ->
            if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
            when (e.key) { Key.DirectionLeft -> go(-1); Key.DirectionRight -> go(1); Key.Escape -> onClose(); else -> return@onKeyEvent false }
            true
        },
    ) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClose) { Icon(Icons.Back, "닫기", Modifier.size(22.dp), tint = Color.White) }
            Column(Modifier.weight(1f)) {
                Text(now.shown, color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (now.files.size > 1) Text("${now.files.indexOf(file) + 1}/${now.files.size}", color = Color.Gray, fontSize = 12.sp)
            }
            if (pages.size > 1) {
                state.currentPage.let { at ->
                    TextButton({ go(-1) }, enabled = at > 0) { Text("이전", color = if (at > 0) Color.White else Color.Gray) }
                    TextButton({ go(1) }, enabled = at < pages.lastIndex) { Text("다음", color = if (at < pages.lastIndex) Color.White else Color.Gray) }
                }
            }
        }
        HorizontalPager(state, Modifier.weight(1f).fillMaxWidth(), userScrollEnabled = !zoomed) { n ->
            Page(lib, pages[n].second, state.settledPage == n) { zoomed = it }
        }
    }
}

/** [front]: it is the page that is looked at, and the only one that plays. */
@Composable
private fun Page(lib: Library, file: Kept, front: Boolean, onZoom: (Boolean) -> Unit) = Box(Modifier.fillMaxSize(), Alignment.Center) {
    val there = remember(file) { lib.host.exists(file) }
    val pic by produceState<ImageBitmap?>(null, file) { if (there && file.kind != Kind.TEXT) value = lib.host.picture(file, if (file.kind == Kind.PHOTO) 0 else 640) }
    when {
        !there -> Text("파일을 옮겼거나 지웠습니다", color = Color.Gray, fontSize = 14.sp)
        file.kind == Kind.TEXT -> TextButton({ lib.host.open(file) }) { Text("글 열기", color = Color.White) }
        file.kind == Kind.PHOTO -> pic?.let { Zoom(it, file.name, front, onZoom) }
        front -> lib.host.Player(file, Modifier.fillMaxSize())
        else -> pic?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
    }
}

/** A picture that two fingers, a double tap or the mouse wheel make larger. */
@Composable
private fun Zoom(picture: ImageBitmap, name: String, front: Boolean, onZoom: (Boolean) -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var shift by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }

    /** Zooms so that what is at [at] stays there, and moves by [pan]. */
    fun change(by: Float, at: Offset, pan: Offset = Offset.Zero) {
        val new = (scale * by).coerceIn(1f, 8f)
        val from = at - Offset(size.width / 2f, size.height / 2f)
        val to = from - (from - shift) * (new / scale) + pan
        // The picture itself is smaller than the page on two sides, by which it may not leave it.
        val fit = minOf(size.width / picture.width.toFloat(), size.height / picture.height.toFloat())
        val x = ((picture.width * fit * new - size.width) / 2).coerceAtLeast(0f)
        val y = ((picture.height * fit * new - size.height) / 2).coerceAtLeast(0f)
        if ((new > 1f) != (scale > 1f)) onZoom(new > 1f)
        scale = new
        shift = Offset(to.x.coerceIn(-x, x), to.y.coerceIn(-y, y))
    }
    LaunchedEffect(front) { if (!front && scale > 1f) { scale = 1f; shift = Offset.Zero; onZoom(false) } }
    // The page may be gone before it hears that it is no longer in front.
    DisposableEffect(Unit) { onDispose { if (scale > 1f) onZoom(false) } }
    Image(
        picture, name,
        Modifier.fillMaxSize().clipToBounds().onSizeChanged { size = it }
            .pointerInput(picture) { detectTapGestures(onDoubleTap = { change(if (scale > 1f) 1 / scale else 3f, it) }) }
            .pointerInput(picture) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val e = awaitPointerEvent()
                        // One finger turns the pages unless the picture is larger than the page.
                        if (e.changes.count { it.pressed } > 1 || scale > 1f) {
                            change(e.calculateZoom(), e.calculateCentroid().let { if (it == Offset.Unspecified) Offset(size.width / 2f, size.height / 2f) else it }, e.calculatePan())
                            e.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (e.changes.any { it.pressed })
                }
            }
            .pointerInput(picture) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent()
                        if (e.type != PointerEventType.Scroll) continue
                        val c = e.changes.first()
                        change(if (c.scrollDelta.y < 0) 1.2f else 1 / 1.2f, c.position)
                        c.consume()
                    }
                }
            }
            .graphicsLayer { scaleX = scale; scaleY = scale; translationX = shift.x; translationY = shift.y },
        contentScale = ContentScale.Fit,
    )
}
