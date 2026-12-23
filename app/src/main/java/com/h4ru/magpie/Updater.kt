package com.h4ru.magpie

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Looks for a new version when the app is opened and installs it on request. Android
 * itself also refuses an APK that is not signed with the key of the installed one.
 */
object Updater {
    var found by mutableStateOf<Release?>(null)
        private set
    var state by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)

    private val scope = MainScope()
    private var checked = 0L
    private var asked = false

    /** Android has asked the user, or wanted to: it opens nothing while the app is not on the screen. */
    fun asking() { asked = true }

    /** The user is back without an answer having come. Let them press the button again. */
    fun back() {
        if (!asked) return
        asked = false
        busy = false
        state = null
    }

    fun version(context: Context): String = context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()

    private fun updates(context: Context) = Updates(
        "android-" + if (Build.SUPPORTED_ABIS.first() == "arm64-v8a") "arm64" else "x64",
        // Testing only: this file can be written through adb in a debug build and not otherwise.
        File(context.filesDir, "update_url").takeIf { it.isFile }?.readText()?.trim(),
    )

    fun check(context: Context) {
        val now = System.currentTimeMillis()
        if (busy || now - checked < 6 * 3_600_000L) return
        checked = now
        val app = context.applicationContext
        scope.launch {
            try {
                found = withContext(Dispatchers.IO) { updates(app).check(version(app)) }
            } catch (e: Exception) {
                Log.w("Magpie", "update: ${e.message}") // offline is normal
                checked = 0
            }
        }
    }

    fun install(context: Context) {
        val release = found ?: return
        val app = context.applicationContext
        if (busy) return
        if (!app.packageManager.canRequestPackageInstalls()) {
            state = "'이 출처 허용'을 켜고 돌아와서 다시 눌러 주세요"
            context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}")))
            return
        }
        busy = true
        val lib = Phone.get(app).lib
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val apk = updates(app).download(release, File(app.cacheDir, "updates")) { state = "새 버전 받는 중 ${(it * 100).toInt()}%" }
                    // Installing ends the app, and with it whatever was started in the meantime.
                    while (!lib.idle) { state = "받는 중인 것이 끝나면 설치합니다"; delay(1000) }
                    state = "설치하는 중"
                    commit(app, apk)
                }
            } catch (e: Exception) {
                Log.w("Magpie", "update", e)
                state = "업데이트하지 못했습니다: ${e.message}"
                busy = false
            }
        }
    }

    private fun commit(app: Context, apk: File) {
        val installer = app.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(app.packageName)
            setSize(apk.length())
            // Works once the app was installed by itself; before that Android asks.
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        installer.openSession(installer.createSession(params)).use { session ->
            session.openWrite("magpie.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            // The installer fills in the result, so the intent has to be mutable.
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            session.commit(PendingIntent.getBroadcast(app, 0, Intent(app, InstallResult::class.java), flags).intentSender)
        }
    }
}

class InstallResult : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                Updater.asking()
                @Suppress("DEPRECATION")
                val ask = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                context.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> {} // this process is replaced
            else -> {
                Updater.busy = false
                Updater.state = if (status == PackageInstaller.STATUS_FAILURE_ABORTED) null
                else "설치하지 못했습니다: ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}"
            }
        }
    }
}
