package com.h4ru.magpie

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import com.h4ru.magpie.ui.*
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.Size
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private lateinit var phone: Phone
    private val shell = Shell()
    private lateinit var root: FrameLayout
    private var siteLogins by mutableStateOf<Set<Site>>(emptySet())
    private var loggedIn by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        root = FrameLayout(this)
        phone = Phone.get(this)
        val match = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        root.addView(ComposeView(this).apply { setContent { Screen() } }, match)
        setContentView(root, match)
        phone.extractor.attach(root)
        if (savedInstanceState == null) receive(intent)
    }

    override fun onDestroy() {
        phone.extractor.detach(root)
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        enableEdgeToEdge() // picks dark or light status bar icons again
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    override fun onResume() {
        super.onResume()
        refreshLogins()
        Updater.back()
        Updater.check(this)
    }

    private fun refreshLogins() {
        loggedIn = Session.loggedIn()
        siteLogins = Site.entries.filter(Session::loggedIn).toSet()
    }

    private fun receive(intent: Intent) {
        // Opened from the recent apps, the activity gets the link it was once started with again.
        if (intent.action != Intent.ACTION_SEND || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        if (!phone.lib.offer(intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty())) toast("링크를 찾을 수 없습니다") // styled text is not a String
    }

    private fun toast(text: String) = Toast.makeText(applicationContext, text, Toast.LENGTH_SHORT).show()

    @Composable
    private fun Screen() = MagpieTheme(isSystemInDarkTheme()) {
        var settings by remember { mutableStateOf(false) }
        // Includes the keyboard, so the bar at the bottom stays above it.
        Box(Modifier.fillMaxSize().safeDrawingPadding()) {
            MainScreen(phone.lib, shell, getString(R.string.app_name), "다른 앱에서 공유해도 됩니다", false, { settings = true }, {
                Updater.found?.let { r ->
                    val text = Updater.state ?: ("새 버전 ${r.version}" + if (r.notes.isEmpty()) "" else ": ${r.notes}")
                    UpdateBanner(text, "업데이트", !Updater.busy && phone.lib.items.none { it.running }) { Updater.install(this@MainActivity) }
                }
            })
        }
        // Leaving must not kill the activity while the hidden page is loading.
        BackHandler { if (!shell.back()) moveTaskToBack(true) }
        if (settings) SettingsSheet { settings = false }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun SettingsSheet(onClose: () -> Unit) {
        ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = LocalPalette.current.back) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
                Text("설정", Modifier.padding(horizontal = 20.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                SettingTitle("받기")
                WantSettings(phone.lib.prefs)
                ListSettings(phone.lib, shell)
                SettingTitle("로그인")
                SettingRow("X", if (loggedIn) "로그인됨" else "로그인", good = loggedIn) { startActivity(WebActivity.login(this@MainActivity)) }
                if (loggedIn) SettingRow("X 민감한 콘텐츠 설정") { startActivity(WebActivity.sensitive(this@MainActivity)) }
                Site.entries.forEach { site ->
                    val on = site in siteLogins
                    SettingRow(site.label, if (on) "로그인됨" else "로그인", good = on) { startActivity(WebActivity.login(this@MainActivity, site)) }
                }
                var site by remember { mutableStateOf("") }
                SiteField(site, { site = it }, true) {
                    val host = Links.site(site)
                    if (host == null) toast("사이트 주소를 확인해 주세요") else startActivity(WebActivity.any(this@MainActivity, host))
                }
                // Always there: logins to other sites cannot be told from their cookies.
                SettingRow("모두 로그아웃", bad = true) { Session.logout { refreshLogins(); toast("로그아웃했습니다") } }
                SettingTitle("버전 " + Updater.version(this@MainActivity))
            }
        }
    }
}
