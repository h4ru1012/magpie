package com.h4ru.magpie

import android.content.Context
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible

/** The ffmpeg program inside the app. [SiteEngine.prepare] has to have unpacked its libraries. */
object Ffmpeg {
    /** Exit code and what it said. */
    suspend fun run(app: Context, args: List<String>, line: (String) -> Unit = {}): Pair<Int, String> = runInterruptible(Dispatchers.IO) {
        val packages = File(app.noBackupFilesDir, "youtubedl-android/packages")
        val p = ProcessBuilder(listOf(File(app.applicationInfo.nativeLibraryDir, "libffmpeg.so").path, "-hide_banner", "-nostdin", "-y") + args)
            .redirectErrorStream(true).apply {
                environment()["LD_LIBRARY_PATH"] = listOf("ffmpeg", "python").joinToString(":") { File(packages, "$it/usr/lib").path }
                environment()["TMPDIR"] = app.cacheDir.path
            }.start()
        try {
            val out = StringBuilder()
            val reader = p.inputStream.bufferedReader()
            while (true) {
                if (!reader.ready() && p.isAlive) { Thread.sleep(50); continue } // so that cancelling can interrupt
                val l = reader.readLine() ?: break
                out.appendLine(l)
                line(l)
            }
            p.waitFor() to out.toString()
        } finally { p.destroy() }
    }
}
