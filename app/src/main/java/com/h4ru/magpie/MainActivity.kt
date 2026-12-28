package com.h4ru.magpie

import android.Manifest
import android.app.KeyguardManager
import android.content.Intent
import android.content.IntentSender
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.Alignment
import kotlinx.coroutines.launch
import com.h4ru.magpie.ui.*
import android.content.res.Configuration
import android.os.Bundle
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class MainActivity : ComponentActivity() {
    private lateinit var phone: Phone
    private val shell = Shell()
    private lateinit var root: FrameLayout
    private var siteLogins by mutableStateOf<Set<Site>>(emptySet())
    private var loggedIn by mutableStateOf(false)

    /** Whether the user looks at the app now. */
    var seen = false
        private set
    private var locked by mutableStateOf(true)
    /** When the user went to pick a file or folder for the app, 0 if not. */
    private var left = 0L
    private var picking = false
    private var unlocking = false
    /** Whether to ask by itself: once for each time it locks, or refusing would only bring the question back. */
    private var asks = true
    private var pasting = false

    // Android may end the app while the user looks for a file: what is to be done must not be kept in here.
    private val saver = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) toast(runCatching { contentResolver.openOutputStream(uri, "wt")!!.use { it.write(phone.lib.backup().toByteArray()) } }.fold({ "백업을 저장했습니다" }, { "저장하지 못했습니다: ${it.message}" }))
    }
    private val opener = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runCatching { contentResolver.openInputStream(uri)!!.use { it.bufferedReader().readText() } }.fold({ phone.lib.importBackup(it) }, { toast("읽지 못했습니다: ${it.message}") })
    }
    private val folder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> if (uri != null) runCatching { phone.chooseTree(uri) }.onFailure { toast("이 폴더는 쓸 수 없습니다") } }
    private val backups = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> if (uri != null) runCatching { phone.backupTo(uri) }.onFailure { toast("이 폴더는 쓸 수 없습니다") } }
    private val notices = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    private var allowed: (() -> Unit)? = null
    private val media = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { allowed?.invoke(); allowed = null }
    private val insister = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { phone.insisted?.complete(it.resultCode == RESULT_OK) }

    /** Asks to see what an earlier install has saved. */
    fun allowMedia(then: () -> Unit) {
        allowed = then
        media.launch(if (Build.VERSION.SDK_INT < 33) arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE) else arrayOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_AUDIO))
    }

    fun insist(question: IntentSender) = insister.launch(IntentSenderRequest.Builder(question).build())

    fun export(name: String) = saver.launch(name)
    fun chooseBackup() = backups.launch(null)
    fun import() = opener.launch(arrayOf("*/*"))

    override fun onStart() {
        super.onStart()
        seen = true
        phone.shown()
        if (left > 0 && SystemClock.elapsedRealtime() - left > 30_000) lock()
        left = 0
    }

    private fun lock() { locked = true; asks = true }

    /** The user went out of the app. One who only picks a folder for it has a moment to come back. */
    fun leave() {
        // Android 10 asks for the phone's code on a page of its own.
        if (unlocking && Build.VERSION.SDK_INT < 30) return
        if (picking) left = SystemClock.elapsedRealtime() else lock()
    }

    @Deprecated("Deprecated in Java")
    override fun startActivityForResult(intent: Intent, requestCode: Int, options: Bundle?) {
        @Suppress("DEPRECATION") super.startActivityForResult(intent, requestCode, options)
        if (requestCode >= 0) picking = true
    }

    override fun onStop() {
        seen = false
        phone.gone()
        phone.plan()
        super.onStop()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || !pasting) return
        pasting = false
        if (!phone.lib.offer(phone.paste().orEmpty())) toast("복사한 링크가 없습니다")
    }

    /** Asks for the fingerprint or the phone's own code. */
    private fun unlock(then: () -> Unit) {
        // Whoever could take the phone's own lock away may come in: nothing is left to ask for.
        if (!getSystemService(KeyguardManager::class.java).isDeviceSecure) return then()
        val prompt = BiometricPrompt.Builder(this).setTitle(getString(R.string.app_name))
        if (Build.VERSION.SDK_INT >= 30) prompt.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
        else @Suppress("DEPRECATION") prompt.setDeviceCredentialAllowed(true)
        unlocking = true
        prompt.build().authenticate(CancellationSignal(), mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { unlocking = false; then() }
            override fun onAuthenticationError(code: Int, text: CharSequence) { unlocking = false }
        })
    }

    private fun guard() {
        // The list must not be seen among the recent apps either.
        if (phone.lib.prefs.lock) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        root = FrameLayout(this)
        phone = Phone.get(this)
        phone.screen = this
        guard()
        val match = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        root.addView(ComposeView(this).apply { setContent { Screen() } }, match)
        setContentView(root, match)
        phone.extractor.attach(root)
        if (savedInstanceState == null) receive(intent)
    }

    override fun onDestroy() {
        phone.extractor.detach(root)
        if (phone.screen === this) phone.screen = null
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
        picking = false
        refreshLogins()
        phone.lib.logins.check()
        if (phone.lib.prefs.lock && locked && asks) { asks = false; unlock { locked = false } }
        phone.lib.resume()
        phone.scope.launch { phone.lib.autoBackup(); phone.lib.subs.look() }
        Updater.back()
        Updater.check(this)
    }

    private fun refreshLogins() {
        loggedIn = Session.loggedIn()
        siteLogins = Site.entries.filter(Session::loggedIn).toSet()
    }

    private fun receive(intent: Intent) {
        if (intent.action == PASTE && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) { pasting = true; return }
        // Opened from the recent apps, the activity gets the link it was once started with again.
        if (intent.action != Intent.ACTION_SEND || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        if (!phone.lib.offer(intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty())) toast("링크를 찾을 수 없습니다") // styled text is not a String
        else if (!Notices.allowed(this)) notices.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun toast(text: String) = Toast.makeText(applicationContext, text, Toast.LENGTH_SHORT).show()

    @Composable
    private fun Screen() = MagpieTheme(isSystemInDarkTheme()) {
        if (phone.lib.prefs.lock && locked) {
            BackHandler { moveTaskToBack(true) }
            Column(Modifier.fillMaxSize(), Arrangement.spacedBy(12.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                Text("잠겨 있습니다", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Pill("잠금 풀기", true) { unlock { locked = false } }
            }
            return@MagpieTheme
        }
        var settings by remember { mutableStateOf(false) }
        // Includes the keyboard, so the bar at the bottom stays above it.
        Box(Modifier.fillMaxSize().safeDrawingPadding()) {
            MainScreen(phone.lib, shell, getString(R.string.app_name), "다른 앱에서 공유해도 됩니다", false, { settings = true }, {
                Updater.found?.let { r ->
                    val text = Updater.state ?: ("새 버전 ${r.version}" + if (r.notes.isEmpty()) "" else ": ${r.notes}")
                    UpdateBanner(text, "업데이트", !Updater.busy && phone.lib.idle) { Updater.install(this@MainActivity) }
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
                val prefs = phone.lib.prefs
                SettingTitle("받기")
                WantSettings(phone.lib.prefs, power = true)
                SettingSwitch("와이파이에서만 받기", "모바일 데이터에서는 기다립니다", prefs.wifi) { prefs.wifi = !prefs.wifi }
                SettingRow("저장 폴더", phone.tree?.lastPathSegment?.substringAfterLast(':')?.ifEmpty { null } ?: "기본 (갤러리)") { folder.launch(null) }
                if (phone.tree != null) SettingRow("저장 폴더 기본으로 되돌리기") { phone.chooseTree(null) }
                SettingTitle("비공개")
                SettingSwitch("비공개로 받기", "갤러리와 다른 앱에 보이지 않습니다. 앱을 지우면 함께 사라집니다", prefs.want.hidden) { prefs.want = prefs.want.copy(hidden = !prefs.want.hidden) }
                SettingSwitch("앱 잠금", "앱을 나가면 바로 잠기고, 지문이나 화면 잠금으로 엽니다", prefs.lock) {
                    if (!getSystemService(KeyguardManager::class.java).isDeviceSecure) toast("먼저 휴대폰에 화면 잠금을 설정해 주세요")
                    else unlock { prefs.lock = !prefs.lock; locked = false; guard() }
                }
                SettingTitle("목록")
                ListSettings(phone.lib, shell)
                SettingTitle("로그인")
                SettingRow("X", if (loggedIn) "로그인됨" else "로그인", good = loggedIn) { if (phone.lib.logins.bad("x.com")) phone.lib.logins.renew("x.com") else startActivity(WebActivity.login(this@MainActivity)) }
                if (loggedIn) SettingRow("X 북마크·좋아요 받기") { shell.dialog = { SavedOnXDialog(phone.lib) { shell.dialog = null; if (phone.lib.asking.isNotEmpty()) onClose() } } }
                if (loggedIn) SettingRow("X 민감한 콘텐츠 설정") { startActivity(WebActivity.sensitive(this@MainActivity)) }
                Site.entries.forEach { site ->
                    val on = site in siteLogins
                    SettingRow(site.label, if (on) "로그인됨" else "로그인", good = on) { if (phone.lib.logins.bad(site.domain)) phone.lib.logins.renew(site.domain) else startActivity(WebActivity.login(this@MainActivity, site)) }
                }
                var site by remember { mutableStateOf("") }
                SiteField(site, { site = it }, true) {
                    val host = Links.site(site)
                    if (host == null) toast("사이트 주소를 확인해 주세요") else startActivity(WebActivity.any(this@MainActivity, host))
                }
                // Always there: logins to other sites cannot be told from their cookies.
                SettingRow("모두 로그아웃", bad = true) { Session.logout { refreshLogins(); phone.lib.logins.forget(null); toast("로그아웃했습니다") } }
                SettingTitle("버전 " + Updater.version(this@MainActivity))
            }
        }
    }

    companion object { const val PASTE = "com.h4ru.magpie.PASTE" }
}
