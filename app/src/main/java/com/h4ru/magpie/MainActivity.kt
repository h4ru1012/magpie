package com.h4ru.magpie

import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class MainActivity : ComponentActivity() {
    private lateinit var work: Work
    private lateinit var root: FrameLayout
    private var siteLogins by mutableStateOf<Set<Site>>(emptySet())
    private var loggedIn by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        root = FrameLayout(this)
        work = Work.get(this)
        val match = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        root.addView(ComposeView(this).apply { setContent { Screen() } }, match)
        setContentView(root, match)
        work.extractor.attach(root)
        if (savedInstanceState == null) receive(intent)
    }

    override fun onDestroy() {
        work.extractor.detach(root)
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    override fun onResume() {
        super.onResume()
        refreshLogins()
        Updater.check(this)
    }

    private fun refreshLogins() {
        loggedIn = Session.loggedIn()
        siteLogins = Site.entries.filter(Session::loggedIn).toSet()
    }

    private fun receive(intent: Intent) {
        if (intent.action == Intent.ACTION_SEND) intent.getStringExtra(Intent.EXTRA_TEXT)?.let(work::add)
    }

    private fun play(uri: Uri) {
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, contentResolver.getType(uri) ?: "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try { startActivity(view) } catch (_: Exception) { toast("열 수 있는 앱이 없습니다") }
    }

    private fun toast(text: String) = Toast.makeText(applicationContext, text, Toast.LENGTH_SHORT).show()

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun Screen() {
        val dark = isSystemInDarkTheme()
        val bg = if (dark) Color(0xFF0A0A0A) else Color(0xFFFCFCFC)
        val fg = if (dark) Color(0xFFF3F4F6) else Color(0xFF111111)
        val muted = if (dark) Color(0xFF777777) else Color(0xFFBBBBBB)
        val divider = if (dark) Color(0xFF1E1E1E) else Color(0xFFF2F2F2)
        val inputBg = if (dark) Color(0xFF1A1A1A) else Color(0xFFF0F0F0)
        val accent = if (dark) Color(0xFFF3F4F6) else Color(0xFF111111)
        val green = Color(0xFF4CAF50)

        MaterialTheme(if (dark) darkColorScheme() else lightColorScheme()) {
            Surface(Modifier.fillMaxSize(), color = bg) {
                var url by remember { mutableStateOf("") }
                var showSettings by remember { mutableStateOf(false) }
                val count = work.items.size

                Column(Modifier.fillMaxSize()) {
                    // --- Update banner ---
                    Updater.found?.let { r ->
                        Row(
                            Modifier.fillMaxWidth().background(if (dark) Color(0xFF1A2A1A) else Color(0xFFE8F5E9)).padding(horizontal = 20.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                Updater.state ?: "새 버전 ${r.version}",
                                Modifier.weight(1f), color = green, fontSize = 13.sp,
                            )
                            val downloading = work.items.any { it.busy }
                            TextButton({ Updater.install(this@MainActivity) }, enabled = !Updater.busy && !downloading) {
                                Text("업데이트", color = green, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                        }
                    }

                    // --- Header ---
                    Row(
                        Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 20.dp, bottom = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            getString(R.string.app_name),
                            color = fg, fontSize = 32.sp, fontWeight = FontWeight.Black, letterSpacing = (-1).sp,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            if (count > 0) "${count}편" else "",
                            color = muted, fontSize = 13.sp,
                            modifier = Modifier.padding(end = 8.dp),
                        )
                        IconButton({ showSettings = true }) {
                            Icon(Icons.Default.Settings, "설정", tint = fg, modifier = Modifier.size(22.dp))
                        }
                    }

                    // --- List ---
                    LazyColumn(
                        Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 20.dp),
                    ) {
                        if (count == 0) {
                            item {
                                Column(
                                    Modifier.fillParentMaxHeight(0.6f).fillMaxWidth(),
                                    verticalArrangement = Arrangement.Center,
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Text("링크를 아래에 붙여넣으세요", color = muted, fontSize = 15.sp)
                                    Spacer(Modifier.height(4.dp))
                                    Text("다른 앱에서 공유해도 됩니다", color = muted.copy(alpha = 0.6f), fontSize = 13.sp)
                                }
                            }
                        }
                        items(work.items, key = { it.url + it.hashCode() }) { item ->
                            ItemRow(item, fg, muted, green, divider, dark)
                        }
                    }

                    // --- Bottom input bar ---
                    Row(
                        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 32.dp, top = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TextField(
                            url, { url = it },
                            Modifier.weight(1f).height(52.dp),
                            placeholder = { Text("링크", color = muted, fontSize = 15.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(26.dp),
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = inputBg,
                                unfocusedContainerColor = inputBg,
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent,
                                cursorColor = fg,
                                focusedTextColor = fg,
                                unfocusedTextColor = fg,
                            ),
                            trailingIcon = {
                                IconButton({
                                    val clip = getSystemService(ClipboardManager::class.java).primaryClip
                                    url = clip?.getItemAt(0)?.coerceToText(this@MainActivity)?.toString().orEmpty()
                                }) {
                                    Icon(Icons.Default.ContentPaste, "붙여넣기", tint = muted, modifier = Modifier.size(20.dp))
                                }
                            },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(onGo = { if (work.add(url)) url = "" }),
                        )
                        Surface(
                            onClick = { if (url.isNotBlank() && work.add(url)) url = "" },
                            shape = CircleShape,
                            color = accent,
                            modifier = Modifier.size(52.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Default.ArrowDownward, "받기",
                                    tint = if (dark) Color.Black else Color.White,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                    }
                }

                BackHandler { moveTaskToBack(true) }

                // --- Settings sheet ---
                if (showSettings) {
                    SettingsSheet(fg, muted, divider, inputBg, dark) { showSettings = false }
                }
            }
        }
    }

    @Composable
    private fun ItemRow(item: Item, fg: Color, muted: Color, green: Color, divider: Color, dark: Boolean) {
        Column(
            Modifier.fillMaxWidth().animateContentSize().padding(vertical = 4.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Circular thumbnail placeholder
                Box(
                    Modifier.size(44.dp).clip(CircleShape).background(if (dark) Color(0xFF222222) else Color(0xFFE8E8E8)),
                    contentAlignment = Alignment.Center,
                ) {
                    val siteChar = when {
                        item.url.contains("x.com") || item.url.contains("twitter.com") -> "X"
                        item.url.contains("reddit.com") -> "R"
                        item.url.contains("youtube.com") || item.url.contains("youtu.be") -> "Y"
                        item.url.contains("instagram.com") -> "I"
                        item.url.contains("tiktok.com") -> "T"
                        else -> "M"
                    }
                    Text(siteChar, color = muted, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        item.title, color = fg, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        item.state, fontSize = 12.sp,
                        color = when {
                            item.failed -> MaterialTheme.colorScheme.error
                            item.busy -> if (dark) Color(0xFF8899AA) else Color(0xFF888888)
                            else -> muted
                        },
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(12.dp))
                when {
                    item.busy -> {
                        val p = item.progress
                        if (p != null) {
                            CircularProgressIndicator(
                                progress = { p },
                                modifier = Modifier.size(28.dp),
                                color = fg,
                                trackColor = if (dark) Color(0xFF333333) else Color(0xFFE0E0E0),
                                strokeWidth = 2.5.dp,
                                strokeCap = StrokeCap.Round,
                            )
                        } else {
                            CircularProgressIndicator(
                                modifier = Modifier.size(28.dp),
                                color = fg,
                                trackColor = if (dark) Color(0xFF333333) else Color(0xFFE0E0E0),
                                strokeWidth = 2.5.dp,
                                strokeCap = StrokeCap.Round,
                            )
                        }
                    }
                    item.failed -> {
                        IconButton({ work.add(item.url) }, Modifier.size(28.dp)) {
                            Icon(Icons.Default.Refresh, "다시 시도", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(20.dp))
                        }
                    }
                    else -> {
                        Icon(Icons.Default.Check, "완료", tint = green, modifier = Modifier.size(20.dp))
                    }
                }
            }

            // File buttons row
            if (!item.busy && !item.failed && item.files.isNotEmpty()) {
                Row(Modifier.padding(start = 58.dp, bottom = 4.dp), Arrangement.spacedBy(4.dp)) {
                    item.files.take(6).forEachIndexed { i, uri ->
                        TextButton({ play(uri) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                            Text(if (item.files.size == 1) "열기" else "열기 ${i + 1}", fontSize = 12.sp)
                        }
                    }
                    TextButton({ work.remove(item) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                        Icon(Icons.Default.Delete, "삭제", Modifier.size(14.dp), tint = muted)
                    }
                }
            }

            // Cancel for busy items
            if (item.busy) {
                Row(Modifier.padding(start = 58.dp, bottom = 4.dp)) {
                    TextButton({ item.job?.cancel() }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                        Icon(Icons.Default.Close, null, Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("취소", fontSize = 12.sp)
                    }
                }
            }

            HorizontalDivider(color = divider, thickness = 1.dp)
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun SettingsSheet(fg: Color, muted: Color, divider: Color, inputBg: Color, dark: Boolean, onDismiss: () -> Unit) {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = if (dark) Color(0xFF141414) else Color.White,
        ) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), Arrangement.spacedBy(16.dp)) {
                Text("설정", color = fg, fontSize = 20.sp, fontWeight = FontWeight.Bold)

                // Version
                Text("버전 ${Updater.version(this@MainActivity)}", color = muted, fontSize = 13.sp)

                HorizontalDivider(color = divider)

                // Quality
                Row(Modifier.fillMaxWidth().clickable { work.toggleQuality() }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("화질", color = fg, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        Text(if (work.fullQuality) "최고 (4K까지)" else "1080p까지", color = muted, fontSize = 13.sp)
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (work.fullQuality) Color(0xFF4CAF50) else inputBg,
                        modifier = Modifier.size(width = 44.dp, height = 26.dp),
                        onClick = { work.toggleQuality() },
                    ) {
                        Box(
                            Modifier.fillMaxSize().padding(2.dp),
                            contentAlignment = if (work.fullQuality) Alignment.CenterEnd else Alignment.CenterStart,
                        ) {
                            Surface(shape = CircleShape, color = Color.White, modifier = Modifier.size(22.dp)) {}
                        }
                    }
                }

                HorizontalDivider(color = divider)

                // X login
                Text("로그인", color = fg, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Row(Modifier.fillMaxWidth().clickable {
                    if (loggedIn) startActivity(WebActivity.sensitive(this@MainActivity))
                    else startActivity(WebActivity.login(this@MainActivity))
                }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("X (Twitter)", color = fg, fontSize = 15.sp, modifier = Modifier.weight(1f))
                    Text(
                        if (loggedIn) "로그인됨" else "로그인 필요",
                        color = if (loggedIn) Color(0xFF4CAF50) else muted, fontSize = 13.sp,
                    )
                }

                // Other site logins
                Site.entries.forEach { site ->
                    Row(Modifier.fillMaxWidth().clickable {
                        startActivity(WebActivity.login(this@MainActivity, site))
                    }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(site.label, color = fg, fontSize = 15.sp, modifier = Modifier.weight(1f))
                        Text(
                            if (site in siteLogins) "로그인됨" else "로그인",
                            color = if (site in siteLogins) Color(0xFF4CAF50) else muted, fontSize = 13.sp,
                        )
                    }
                }

                // Custom site login
                var siteInput by remember { mutableStateOf("") }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextField(
                        siteInput, { siteInput = it },
                        Modifier.weight(1f).height(48.dp),
                        placeholder = { Text("다른 사이트 (예: vimeo.com)", fontSize = 13.sp, color = muted) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = inputBg,
                            unfocusedContainerColor = inputBg,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            cursorColor = fg,
                            focusedTextColor = fg,
                            unfocusedTextColor = fg,
                        ),
                    )
                    TextButton({
                        val host = Links.site(siteInput)
                        if (host == null) toast("사이트 주소를 확인해 주세요") else startActivity(WebActivity.any(this@MainActivity, host))
                    }, enabled = siteInput.isNotBlank()) { Text("열기") }
                }

                HorizontalDivider(color = divider)

                // Logout
                if (loggedIn || siteLogins.isNotEmpty()) {
                    TextButton({ Session.logout { refreshLogins() } }) {
                        Text("모두 로그아웃", color = MaterialTheme.colorScheme.error, fontSize = 14.sp)
                    }
                }

                Spacer(Modifier.height(16.dp))
            }
        }
    }
}
