package com.h4ru.magpie.desktop

import com.h4ru.magpie.Site
import java.io.File
import java.util.Locale
import java.util.Properties

/** Where the app keeps its tools, logins and settings, per operating system. */
object Paths {
    val windows = System.getProperty("os.name").startsWith("Windows")
    val arm = System.getProperty("os.arch").let { it == "aarch64" || it == "arm64" }
    val korean = Locale.getDefault().language == "ko"
    val appName = if (korean) "까치" else "Magpie"
    private val home = File(System.getProperty("user.home"))

    val data: File = if (windows) {
        File(System.getenv("LOCALAPPDATA") ?: File(home, "AppData/Local").path, "Magpie")
    } else {
        File(System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() } ?: File(home, ".local/share").path, "magpie")
    }
    val tools = File(data, "tools")
    val cookies = File(data, "cookies")
    val work = File(data, "work")
    val web = File(data, "web")
    val updates = File(data, "updates")

    val defaultSaveDir: File by lazy { File(videos(), "Magpie") }

    private fun videos(): File {
        if (!windows) {
            // Linux desktops may name the folder in the user's language.
            runCatching {
                val p = ProcessBuilder("xdg-user-dir", "VIDEOS").redirectErrorStream(true).start()
                val dir = p.inputStream.bufferedReader().readText().trim()
                if (p.waitFor() == 0 && dir.isNotEmpty() && File(dir) != home) return File(dir)
            }
        }
        return File(home, "Videos")
    }

    fun cookieFile(domain: String) = File(cookies, "$domain.txt")
}

/** A site the user can log in to from the app. On the desktop X also goes through yt-dlp. */
data class Login(val label: String, val domain: String, val url: String, val cookie: String) {
    companion object {
        val X = Login("X", "x.com", "https://x.com/i/flow/login", "auth_token")
        val all = listOf(X) + Site.entries.map { Login(it.label, it.domain, it.login, it.cookie) }
        fun of(key: String) = all.firstOrNull { it.domain == key }
        fun forUrl(url: String): Login? {
            val host = com.h4ru.magpie.Links.host(url) ?: return null
            if (host == "twitter.com" || host.endsWith(".twitter.com")) return X
            return all.firstOrNull { host == it.domain || host.endsWith("." + it.domain) }
                ?: custom(host).takeIf { it.loggedIn }
        }

        /** Any other site: there is no knowing which cookie means "logged in", so all are kept when the window is closed. */
        fun custom(host: String) = com.h4ru.magpie.Links.domain(host).let { Login(it, it, "https://$host/", "") }

        /** The other sites with a stored login. */
        fun customs(): List<Login> = Paths.cookies.listFiles().orEmpty().filter { it.name.endsWith(".txt") }
            .map { it.name.removeSuffix(".txt") }.filter { of(it) == null }.sorted().map(::custom)
    }

    val loggedIn get() = Paths.cookieFile(domain).let { f -> f.isFile && f.readText().lines().any { l -> l.split('\t').getOrNull(5).let { it != null && (cookie.isEmpty() || it == cookie) } } }
}

/** A few values kept between runs. */
object Settings {
    private val file = File(Paths.data, "settings.properties")
    private val props = Properties().apply { if (file.isFile) file.inputStream().use(::load) }

    @Synchronized private fun save() { Paths.data.mkdirs(); file.outputStream().use { props.store(it, null) } }

    var saveDir: File
        get() = props.getProperty("saveDir")?.let(::File) ?: Paths.defaultSaveDir
        set(v) { props.setProperty("saveDir", v.path); save() }

    var best: Boolean
        get() = props.getProperty("best") == "true"
        set(v) { props.setProperty("best", v.toString()); save() }

    /** Let yt-dlp read Firefox's logins for sites not logged in here. */
    var firefox: Boolean
        get() = props.getProperty("firefox") == "true"
        set(v) { props.setProperty("firefox", v.toString()); save() }

    var updated: Long
        get() = props.getProperty("updated")?.toLongOrNull() ?: 0
        set(v) { props.setProperty("updated", v.toString()); save() }

    var galleryChecked: Long
        get() = props.getProperty("galleryChecked")?.toLongOrNull() ?: 0
        set(v) { props.setProperty("galleryChecked", v.toString()); save() }

    var galleryVersion: String?
        get() = props.getProperty("galleryVersion")
        set(v) { props.setProperty("galleryVersion", v.orEmpty()); save() }
}
