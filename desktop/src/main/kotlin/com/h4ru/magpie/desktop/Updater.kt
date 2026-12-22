package com.h4ru.magpie.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.h4ru.magpie.Release
import com.h4ru.magpie.Updates
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Fetches a new version in the background. It is installed when the user presses the
 * button, or otherwise when the app is closed. The work is done by our own installer
 * (installer/), which is what the update file is.
 */
object Updater {
    /** Null when started from the build tool. */
    val version: String? = System.getProperty("jpackage.app-version")

    /** A downloaded and checked version, waiting to be installed. */
    var ready by mutableStateOf<Release?>(null)
        private set
    private var file: File? = null
    private var started = false

    private val updates = Updates(
        when { Paths.windows -> "windows-x64"; Paths.arm -> "linux-arm64"; else -> "linux-x64" },
        System.getenv("MAGPIE_UPDATE_URL"), // for testing; the signature is checked all the same
    )

    /** The folder our installer made, or null for a copy it did not install and must not replace. */
    private val home: File? = System.getProperty("jpackage.app-path")?.let(::File)?.let { exe ->
        val dir = if (Paths.windows) exe.parentFile else exe.parentFile.parentFile
        dir.takeIf { File(it, if (Paths.windows) "uninstall.exe" else "uninstall.sh").isFile }
    }

    suspend fun watch() {
        val current = version ?: return
        if (home == null) return
        while (true) {
            try {
                val found = withContext(Dispatchers.IO) { updates.check(current)?.let { it to updates.download(it, Paths.updates) } }
                if (found == null) Paths.updates.deleteRecursively() // the installer of this very version
                else { file = found.second; ready = found.first }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                System.err.println("update: ${e.message}") // offline is normal, try again later
            }
            delay(6 * 3_600_000L)
        }
    }

    fun restart() {
        if (install("--run")) kotlin.system.exitProcess(0)
    }

    /** Closing the app is the quietest moment to replace it. */
    fun onExit() { install("--silent") }

    private fun install(vararg more: String): Boolean {
        val f = file?.takeIf { it.isFile } ?: return false // it goes when a newer one is being fetched
        val dir = home ?: return false
        if (started) return false
        val run = if (Paths.windows) listOf(f.path) else listOf("bash", f.path)
        return runCatching {
            ProcessBuilder(run + listOf("--update", "--wait", ProcessHandle.current().pid().toString(), "--dir", dir.path) + more)
                .directory(Paths.updates)
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
            started = true
        }.onFailure { System.err.println("update: ${it.message}") }.isSuccess
    }
}
