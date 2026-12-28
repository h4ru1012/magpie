package com.h4ru.magpie.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.h4ru.magpie.Folders

/** A folder on the screen. [key]: what [Shell.folder] calls it. */
data class Shelved(val key: String, val name: String, val color: Int, val items: List<Item>)

/**
 * What the main screen shows at one place: either folders, on the first page with what happened last below them, or items.
 * The folders are those of the save folder's setting, for whatever is in the list, wherever its files were saved.
 */
class Shelf(val path: List<String>, val title: String?, val folders: List<Shelved>, val items: List<Item>, val count: Int) {
    companion object {
        /** Stands for a folder with everything in it. */
        const val ALL = "*"
        private const val RECENT = 10

        fun of(all: List<Item>, folders: Folders, path: List<String>, filter: Filter): Shelf {
            fun leaf(at: List<String>, title: String?, items: List<Item>) = (if (filter.on) items.filter(filter::has) else items).let { Shelf(at, title, emptyList(), it, it.size) }
            if (folders == Folders.NONE) return leaf(emptyList(), null, all)
            if (path.firstOrNull() == ALL) return leaf(listOf(ALL), "모두", all)
            // By name a site may have several addresses, and [Item.platform] is the same for all of them.
            val site = path.firstOrNull()?.let { k -> all.filter { it.platform.key == k } }.orEmpty()
            if (site.isEmpty()) {
                if (filter.on) return leaf(emptyList(), null, all)
                val recent = all.filterIndexed { n, i -> n < RECENT || i.running || i.paused || i.error != null || i.making != null }
                return Shelf(emptyList(), null, all.groupBy { it.platform.key }.map { (k, own) -> own[0].platform.let { Shelved(k, it.name, it.color, own) } }.sorted(), recent, all.size)
            }
            val at = site[0].platform
            if (folders == Folders.SITE) return leaf(listOf(at.key), at.name, site)
            val own = path.getOrNull(1)?.let { a -> site.filter { it.author.orEmpty() == a } }.orEmpty()
            if (own.isNotEmpty()) return leaf(listOf(at.key, path[1]), path[1].ifEmpty { NOBODY }, own)
            if (filter.on) return leaf(listOf(at.key), at.name, site)
            return Shelf(listOf(at.key), at.name, site.groupBy { it.author.orEmpty() }.map { (a, l) -> Shelved(a, a.ifEmpty { NOBODY }, at.color, l) }.sorted(), emptyList(), site.size)
        }

        private const val NOBODY = "계정 모름"
        /** The fullest first, and last what belongs nowhere. */
        private fun List<Shelved>.sorted() = sortedWith(compareBy<Shelved> { it.key.isEmpty() }.thenByDescending { it.items.size }.thenBy { it.name })
    }
}

@Composable
internal fun FolderGrid(lib: Library, shell: Shell, shelf: Shelf, recent: List<Item>, modifier: Modifier) = BoxWithConstraints(modifier.fillMaxWidth()) {
    val columns = (maxWidth / 180.dp).toInt().coerceIn(2, 6)
    LazyColumn(Modifier.fillMaxSize(), rememberListState(shelf.path)) {
        items(shelf.folders.chunked(columns), key = { row -> "folder:" + row[0].key }) { row ->
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp), Arrangement.spacedBy(12.dp)) {
                row.forEach { f -> FolderCard(f, Modifier.weight(1f), { shell.picked = shell.picked.orEmpty() + f.items }) { shell.folder = shelf.path + f.key } }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        if (recent.isEmpty()) return@LazyColumn
        item("recent") {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("활동", Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                TextButton({ shell.folder = listOf(Shelf.ALL) }) { Text("모두 보기", color = LocalPalette.current.muted, fontSize = 13.sp) }
            }
        }
        items(recent, key = { System.identityHashCode(it) }) { ItemRow(lib, shell, it) }
    }
}

@Composable
private fun FolderCard(f: Shelved, modifier: Modifier, onPick: () -> Unit, onOpen: () -> Unit) {
    val p = LocalPalette.current
    val color = Color(0xFF000000.toInt() or f.color)
    val dark = p.back.luminance() < 0.5f
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).background(color.copy(alpha = if (dark) 0.18f else 0.1f)).combinedClickable(onLongClickLabel = "모두 고르기", onLongClick = onPick, onClick = onOpen).padding(16.dp),
        Arrangement.spacedBy(2.dp),
    ) {
        Icon(Icons.Folder, null, Modifier.padding(bottom = 8.dp).size(32.dp), tint = color)
        Text(f.name, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val busy = f.items.count { it.running }
        Text("${f.items.size}개 · " + if (busy > 0) "${busy}개 받는 중" else sizeText(f.items.sumOf { i -> i.files.sumOf { it.bytes } }), color = p.muted, fontSize = 12.sp, maxLines = 1)
    }
}
