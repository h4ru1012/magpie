package com.h4ru.magpie.desktop

import com.h4ru.magpie.Links
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.Executors
import org.json.JSONObject

/**
 * Listens on this computer only: for the browser extension, for a second start of the app,
 * which only brings the window of the first one to the front, and for the installer, which has to close it.
 */
object Local {
    /** Known to the extension. */
    private const val PORT = 47813
    private val file = File(Paths.data, "instance.json")

    /** True when the app is running with the same data already; it shows itself then. */
    fun shown(): Boolean = runCatching {
        val o = JSONObject(file.readText())
        val c = URI("http://127.0.0.1:${o.getInt("port")}/show").toURL().openConnection() as HttpURLConnection
        c.connectTimeout = 1000
        c.readTimeout = 2000
        c.requestMethod = "POST"
        c.setRequestProperty("X-Magpie", o.getString("token"))
        c.responseCode == 200
    }.getOrDefault(false)

    fun start(show: () -> Unit, quit: () -> Unit) {
        val here = InetAddress.getByName("127.0.0.1")
        val server = try { HttpServer.create(InetSocketAddress(here, PORT), 0) } catch (_: IOException) {
            runCatching { HttpServer.create(InetSocketAddress(here, 0), 0) }.getOrNull() ?: return
        }
        val token = UUID.randomUUID().toString()
        server.executor = Executors.newSingleThreadExecutor { Thread(it, "local").apply { isDaemon = true } }
        for ((path, run) in listOf("/show" to show, "/quit" to quit)) server.createContext(path) { x ->
            val ok = MessageDigest.isEqual(x.requestHeaders.getFirst("X-Magpie").orEmpty().toByteArray(), token.toByteArray())
            answer(x, if (ok) 200 else 403)
            if (ok) run()
        }
        server.createContext("/add") { x ->
            // A browser says itself where a request comes from, so no web page can pass for the extension.
            val from = x.requestHeaders.getFirst("Origin").orEmpty()
            val ok = x.requestMethod == "POST" && Desk.lib.prefs.extension && (from.startsWith("chrome-extension://") || from.startsWith("moz-extension://"))
            val link = if (ok) Links.first(String(x.requestBody.readNBytes(10_000))) else null
            if (link != null) { Desk.lib.offer(link); if (Desk.lib.asking.isNotEmpty() || Desk.lib.again != null) show() }
            answer(x, if (link != null) 200 else if (ok) 400 else 403)
        }
        server.start()
        runCatching { Paths.privately(file, JSONObject().put("port", server.address.port).put("token", token).toString().toByteArray()) }
    }

    private fun answer(x: HttpExchange, code: Int) = x.use { it.sendResponseHeaders(code, -1) }

    /** Puts the extension where the browser can load it from. */
    fun unpackExtension(): File = File(Paths.data, "extension").apply {
        mkdirs()
        for (n in listOf("manifest.json", "background.js", "icon.png")) Local::class.java.getResourceAsStream("/extension/$n")!!.use { File(this, n).writeBytes(it.readAllBytes()) }
    }
}
