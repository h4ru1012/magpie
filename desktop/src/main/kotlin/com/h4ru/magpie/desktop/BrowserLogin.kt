package com.h4ru.magpie.desktop

import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.WebSocket
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Logs in with a Chromium browser that is already on the computer (Edge, Chrome,
 * Chromium, Brave): opens the login page in a window on a fresh profile of this app's
 * own, watches that profile's cookies through DevTools and closes the window once the
 * login cookie is there. Only the browser is asked for cookies, the page is not touched.
 *
 * The DevTools port must be a real number. With port 0 ("pick one") the browser tells
 * sites it is run by automation (`navigator.webdriver`) and X refuses the login. Reading
 * the profile after the window was closed is no way out: session cookies are gone then.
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
        val found = candidates.filter { it.isFile && it.canExecute() }
        // The browser the user normally uses, when it is one of these.
        val usual = usual() ?: return found.firstOrNull()
        return found.firstOrNull { usual in it.path.lowercase() } ?: found.firstOrNull()
    }

    /** A word from the path of the default browser: edge, chrome, brave or chromium. */
    private fun usual(): String? = runCatching {
        val ask = if (Paths.windows) listOf("reg", "query", """HKCU\Software\Microsoft\Windows\Shell\Associations\UrlAssociations\https\UserChoice""", "/v", "ProgId")
        else listOf("xdg-settings", "get", "default-web-browser")
        val p = ProcessBuilder(ask).redirectErrorStream(true).start()
        val text = p.inputStream.bufferedReader().readText().lowercase()
        when {
            "brave" in text -> "brave"
            "msedge" in text || "microsoft-edge" in text -> "edge"
            "chromium" in text -> "chromium"
            "chrome" in text -> "chrome"
            else -> null
        }
    }.getOrNull()

    /**
     * Takes logins out of a cookies.txt the user exported from a browser, for sites that turn
     * the login window away. Only sites this app knows are kept. Returns those found.
     */
    fun import(file: File): List<Login> {
        val rows = file.readLines().map { it.removePrefix("#HttpOnly_") }
            .filter { !it.startsWith("#") && it.count { c -> c == '\t' } == 6 }
        return Login.all.filter { login ->
            val mine = rows.filter { matches(it.substringBefore('\t'), login.domain) }
            val ok = mine.any { r -> r.split('\t').let { it[5] == login.cookie && it[6].isNotBlank() } }
            if (ok) save(Paths.cookieFile(login.domain), "# Netscape HTTP Cookie File\n" + mine.joinToString("\n", postfix = "\n"))
            ok
        }
    }

    sealed interface Result {
        data object Done : Result
        data object Closed : Result
        data class Failed(val reason: String) : Result
    }

    suspend fun login(login: Login): Result = withContext<Result>(Dispatchers.IO) {
        val exe = browser() ?: return@withContext Result.Failed("Edge·Chrome 같은 브라우저를 찾지 못했습니다")
        val profile = File(profileRoot(exe), Paths.runName()).apply { mkdirs() }
        val port = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }
        log("${login.domain}: ${exe.name}", fresh = true)
        val window = ProcessBuilder(
            exe.path,
            "--user-data-dir=${profile.path}",
            "--remote-debugging-port=$port",
            "--no-first-run",
            "--no-default-browser-check",
            "--disable-background-mode", // so that closing the window ends the browser
            "--window-size=520,820",
            "--app=${login.url}",
        ).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
        var cdp: Cdp? = null
        val end = {
            cdp?.let { runCatching { it.call("Browser.close") }; it.close() }
            if (!window.waitFor(3, TimeUnit.SECONDS)) { window.descendants().forEach { it.destroyForcibly() }; window.destroyForcibly() }
            // The browser lets go of its files a moment after it exits.
            for (i in 1..20) { if (profile.deleteRecursively()) break; Thread.sleep(150) }
        }
        // Closing the app ends the process without coming to the finally below.
        val hook = Thread { end() }
        Runtime.getRuntime().addShutdownHook(hook)
        try {
            for (i in 1..60) { cdp = open(port); if (cdp != null) break; delay(250) }
            val browser = cdp ?: return@withContext Result.Failed("브라우저를 열지 못했습니다").also { log("no DevTools, process alive: ${window.isAlive}") }
            var seen = emptySet<String>()
            var last = emptyList<JSONObject>()
            // Ends when the browser stops answering, which is when its window was closed. The
            // process started above says nothing: a browser may hand over to another one.
            while (true) {
                val mine = try { siteCookies(browser, login) } catch (_: TimeoutException) { log("no answer yet"); continue } // busy, but still there
                if (mine == null) {
                    log("window closed")
                    if (login.cookie.isNotEmpty() || last.isEmpty()) return@withContext Result.Closed
                    write(Paths.cookieFile(login.domain), last)
                    return@withContext Result.Done
                }
                last = mine
                val names = mine.map { it.optString("name") }.toSet()
                if (names != seen) { seen = names; log("cookies: ${names.sorted().joinToString(" ")}") } // names only, never values
                if (mine.any { it.optString("name") == login.cookie && it.optString("value").isNotEmpty() }) {
                    delay(1500) // the site sets a few more right after
                    write(Paths.cookieFile(login.domain), runCatching { siteCookies(browser, login) }.getOrNull() ?: mine)
                    log("done")
                    return@withContext Result.Done
                }
                delay(500)
            }
            @Suppress("UNREACHABLE_CODE") Result.Closed
        } finally {
            end()
            runCatching { Runtime.getRuntime().removeShutdownHook(hook) } // refused while the process is ending
        }
    }

    /** Profiles of runs that were killed: they still hold a login. */
    fun removeOld() {
        for (root in setOf(Paths.web, snapRoot)) root.listFiles().orEmpty().filter { Paths.abandoned(it.name) }.forEach { it.deleteRecursively() }
    }

    private val snapRoot = File(System.getProperty("user.home"), "snap/chromium/common/magpie-login")

    /** Null when the browser is gone. Throws a [TimeoutException] when it only does not answer. */
    private fun siteCookies(cdp: Cdp, login: Login): List<JSONObject>? {
        val all = try { cdp.call("Storage.getCookies").getJSONArray("cookies") } catch (e: TimeoutException) { throw e } catch (_: Exception) { return null }
        return (0 until all.length()).map { all.getJSONObject(it) }.filter { matches(it.optString("domain"), login.domain) }
    }

    /** What happened in the last login, to find out why one failed. */
    private fun log(line: String, fresh: Boolean = false) {
        runCatching {
            val f = File(Paths.data, "login.log")
            if (fresh) f.writeText("")
            f.appendText("${java.time.LocalTime.now().withNano(0)} $line\n")
        }
    }

    /** Ubuntu's Chromium is a snap, which cannot open hidden folders like ~/.local. */
    private fun profileRoot(exe: File): File {
        val snap = !Paths.windows && exe.name.startsWith("chromium") && File("/snap/bin/chromium").exists()
        return if (snap) snapRoot else Paths.web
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
        save(file, text)
    }

    private fun save(file: File, text: String) {
        val tmp = Paths.privately(File(file.path + ".tmp"), text.toByteArray())
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    private class Cdp(private val socket: WebSocket, private val replies: ConcurrentHashMap<Int, CompletableFuture<JSONObject>>) {
        private val ids = AtomicInteger()
        fun call(method: String): JSONObject {
            val id = ids.incrementAndGet()
            val reply = CompletableFuture<JSONObject>().also { replies[id] = it }
            // On a connection that was closed no reply comes any more, only this fails.
            socket.sendText(JSONObject().put("id", id).put("method", method).put("params", JSONObject()).toString(), true).whenComplete { _, e -> if (e != null) reply.completeExceptionally(e) }
            if (socket.isInputClosed) reply.completeExceptionally(IllegalStateException("closed"))
            val msg = try { reply.get(5, TimeUnit.SECONDS) } finally { replies.remove(id) }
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

