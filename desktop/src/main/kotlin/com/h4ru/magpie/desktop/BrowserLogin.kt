package com.h4ru.magpie.desktop

import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.WebSocket
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Logs in with a Chromium browser that is already on the computer (Edge, Chrome,
 * Chromium, Brave). It runs as its own app window on a profile of this app's own,
 * so the user's everyday browser is not touched. The login cookies are read through
 * the browser's DevTools protocol, which only listens on this computer, and only
 * while the window is open. The profile is deleted afterwards, so the login is kept
 * in one place (the cookie file) and logging out really forgets it.
 */
object BrowserLogin {
    fun browser(): File? {
        val candidates = if (Paths.windows) {
            val dirs = listOfNotNull(System.getenv("ProgramFiles(x86)"), System.getenv("ProgramFiles"), System.getenv("LOCALAPPDATA"))
            dirs.flatMap { d ->
                listOf("Microsoft/Edge/Application/msedge.exe", "Google/Chrome/Application/chrome.exe", "BraveSoftware/Brave-Browser/Application/brave.exe", "Chromium/Application/chrome.exe")
                    .map { File(d, it) }
            }
        } else {
            val names = listOf("google-chrome", "google-chrome-stable", "chromium", "chromium-browser", "microsoft-edge", "microsoft-edge-stable", "brave-browser")
            System.getenv("PATH").orEmpty().split(File.pathSeparatorChar).flatMap { d -> names.map { File(d, it) } }
        }
        return candidates.firstOrNull { it.isFile && it.canExecute() }
    }

    sealed interface Result {
        data object Done : Result
        data object Closed : Result
        data class Failed(val reason: String) : Result
    }

    suspend fun login(login: Login): Result = withContext<Result>(Dispatchers.IO) {
        val exe = browser() ?: return@withContext Result.Failed("Edge·Chrome 같은 브라우저를 찾지 못했습니다")
        val profile = File(profileRoot(exe), UUID.randomUUID().toString()).apply { mkdirs() }
        val portFile = File(profile, "DevToolsActivePort")
        val p = ProcessBuilder(
            exe.path,
            "--user-data-dir=${profile.path}",
            "--remote-debugging-port=0", // the browser picks a free port and writes it to portFile
            "--remote-allow-origins=http://127.0.0.1",
            "--no-first-run",
            "--no-default-browser-check",
            "--window-size=520,820",
            "--app=${login.url}",
        ).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()

        try {
            var port: Int? = null
            repeat(100) {
                if (port == null) {
                    port = portFile.takeIf { it.isFile }?.readLines()?.firstOrNull()?.trim()?.toIntOrNull()
                    if (port == null) delay(150)
                }
            }
            val ws = port?.let { open(it) } ?: return@withContext Result.Failed("브라우저와 연결하지 못했습니다")
            try {
                while (true) {
                    val cookies = runCatching { ws.call("Storage.getCookies").getJSONArray("cookies") }.getOrElse {
                        // The window was closed (the socket dies with the browser).
                        return@withContext Result.Closed
                    }
                    val mine = (0 until cookies.length()).map { cookies.getJSONObject(it) }.filter { matches(it.optString("domain"), login.domain) }
                    if (mine.any { it.optString("name") == login.cookie && it.optString("value").isNotEmpty() }) {
                        write(Paths.cookieFile(login.domain), mine)
                        runCatching { ws.call("Browser.close") }
                        return@withContext Result.Done
                    }
                    // Edge may stay alive in the background after its last window is closed.
                    val targets = runCatching { ws.call("Target.getTargets").getJSONArray("targetInfos") }.getOrNull()
                    val open = targets != null && (0 until targets.length()).any { targets.getJSONObject(it).optString("type") == "page" }
                    if (!open) {
                        runCatching { ws.call("Browser.close") }
                        return@withContext Result.Closed
                    }
                    delay(1200)
                }
                @Suppress("UNREACHABLE_CODE")
                Result.Closed
            } finally {
                ws.close()
            }
        } finally {
            if (!p.waitFor(3, TimeUnit.SECONDS)) {
                p.descendants().forEach { it.destroyForcibly() }
                p.destroyForcibly()
            }
            // The browser lets go of its files a moment after it exits.
            for (i in 1..20) { if (profile.deleteRecursively()) break; Thread.sleep(150) }
        }
    }

    /** Ubuntu's Chromium is a snap, which cannot open hidden folders like ~/.local. */
    private fun profileRoot(exe: File): File {
        val snap = !Paths.windows && exe.name.startsWith("chromium") && File("/snap/bin/chromium").exists()
        return if (snap) File(System.getProperty("user.home"), "snap/chromium/common/magpie-login") else Paths.web
    }

    private fun matches(cookieDomain: String, domain: String): Boolean {
        val d = cookieDomain.removePrefix(".")
        return d == domain || d.endsWith(".$domain")
    }

    /** Netscape cookie file, the format yt-dlp reads. Readable by this user only. */
    private fun write(file: File, cookies: List<JSONObject>) {
        val year = System.currentTimeMillis() / 1000 + 365 * 86_400L
        val text = buildString {
            append("# Netscape HTTP Cookie File\n")
            for (c in cookies) {
                val host = c.getString("domain")
                val expires = c.optDouble("expires", -1.0).toLong().takeIf { it > 0 } ?: year
                append("$host\t${if (host.startsWith(".")) "TRUE" else "FALSE"}\t${c.optString("path", "/")}\t${if (c.optBoolean("secure")) "TRUE" else "FALSE"}\t$expires\t${c.getString("name")}\t${c.getString("value")}\n")
            }
        }
        file.parentFile.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeText(text)
        tmp.setReadable(false, false); tmp.setReadable(true, true)
        if (!tmp.renameTo(file)) { tmp.copyTo(file, overwrite = true); tmp.delete() }
    }

    private class Cdp(private val socket: WebSocket, private val replies: ConcurrentHashMap<Int, CompletableFuture<JSONObject>>) {
        private val ids = AtomicInteger()
        fun call(method: String): JSONObject {
            val id = ids.incrementAndGet()
            val reply = CompletableFuture<JSONObject>().also { replies[id] = it }
            socket.sendText(JSONObject().put("id", id).put("method", method).put("params", JSONObject()).toString(), true)
            val msg = reply.get(5, TimeUnit.SECONDS)
            msg.optJSONObject("error")?.let { throw IllegalStateException(it.optString("message")) }
            return msg.optJSONObject("result") ?: JSONObject()
        }
        fun close() { runCatching { socket.sendClose(WebSocket.NORMAL_CLOSURE, "").get(1, TimeUnit.SECONDS) } }
    }

    private fun open(port: Int): Cdp? {
        val http = HttpClient.newHttpClient()
        val url = runCatching {
            val body = http.send(java.net.http.HttpRequest.newBuilder(URI("http://127.0.0.1:$port/json/version")).build(),
                java.net.http.HttpResponse.BodyHandlers.ofString()).body()
            JSONObject(body).getString("webSocketDebuggerUrl")
        }.getOrNull() ?: return null
        val replies = ConcurrentHashMap<Int, CompletableFuture<JSONObject>>()
        val buffer = StringBuilder()
        val socket = http.newWebSocketBuilder().buildAsync(URI(url), object : WebSocket.Listener {
            override fun onText(ws: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
                buffer.append(data)
                if (last) {
                    val msg = runCatching { JSONObject(buffer.toString()) }.getOrNull()
                    buffer.setLength(0)
                    msg?.optInt("id", -1)?.takeIf { it >= 0 }?.let { replies.remove(it)?.complete(msg) }
                }
                ws.request(1)
                return null
            }
            override fun onClose(ws: WebSocket, code: Int, reason: String): CompletionStage<*>? {
                replies.values.forEach { it.completeExceptionally(IllegalStateException("closed")) }
                return null
            }
            override fun onError(ws: WebSocket, error: Throwable) {
                replies.values.forEach { it.completeExceptionally(error) }
            }
        }).get(5, TimeUnit.SECONDS)
        return Cdp(socket, replies)
    }
}

