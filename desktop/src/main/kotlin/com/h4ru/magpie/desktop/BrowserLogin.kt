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
 * Chromium, Brave), in two steps:
 *
 * 1. An ordinary window of that browser, on a fresh profile of this app's own. The user
 *    logs in there and closes it. Nothing is attached to it: with DevTools on, the
 *    browser tells sites it is run by automation and X refuses the login.
 * 2. The same profile is opened once more without a window or a page, only to read the
 *    login cookies through DevTools (they are encrypted on disk, the browser itself has
 *    to read them).
 *
 * The profile is deleted afterwards, so the login is kept in one place (the cookie file)
 * and logging out really forgets it.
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
        try {
            val window = start(exe, profile, "--window-size=520,820", "--app=${login.url}")
            try {
                while (window.isAlive) delay(300)
            } finally {
                stop(window)
            }
            val mine = cookies(exe, profile)?.filter { matches(it.optString("domain"), login.domain) }
                ?: return@withContext Result.Failed("브라우저에서 로그인 정보를 읽지 못했습니다")
            if (mine.none { it.optString("name") == login.cookie && it.optString("value").isNotEmpty() }) return@withContext Result.Closed
            write(Paths.cookieFile(login.domain), mine)
            Result.Done
        } finally {
            // The browser lets go of its files a moment after it exits.
            for (i in 1..20) { if (profile.deleteRecursively()) break; Thread.sleep(150) }
        }
    }

    private fun start(exe: File, profile: File, vararg more: String): Process = ProcessBuilder(
        exe.path,
        "--user-data-dir=${profile.path}",
        "--no-first-run",
        "--no-default-browser-check",
        "--disable-background-mode", // so that closing the window ends the browser
        *more,
    ).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()

    private fun stop(p: Process) {
        if (p.waitFor(3, TimeUnit.SECONDS)) return
        p.descendants().forEach { it.destroyForcibly() }
        p.destroyForcibly()
    }

    /** Every cookie of [profile], read by the browser itself without showing or loading anything. */
    private suspend fun cookies(exe: File, profile: File): List<JSONObject>? {
        // The browser picks a free port and writes it here.
        val portFile = File(profile, "DevToolsActivePort").apply { delete() }
        val p = start(exe, profile, "--headless=new", "--remote-debugging-port=0", "about:blank")
        try {
            for (i in 1..100) {
                val port = portFile.takeIf { it.isFile }?.readLines()?.firstOrNull()?.trim()?.toIntOrNull()
                val cdp = port?.let { open(it) }
                if (cdp != null) {
                    val all = runCatching { cdp.call("Storage.getCookies").getJSONArray("cookies") }.getOrNull()
                    runCatching { cdp.call("Browser.close") }
                    cdp.close()
                    return all?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
                }
                delay(150)
            }
            return null
        } finally {
            stop(p)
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

