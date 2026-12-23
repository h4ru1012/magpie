package com.h4ru.magpie.desktop

import com.h4ru.magpie.Site
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.util.Locale
import java.util.Properties
import java.util.UUID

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

    /** A new name for something only this run uses. It begins with the process number, for [abandoned]. */
    fun runName() = "${ProcessHandle.current().pid()}-${UUID.randomUUID()}"

    /** Whether the run that made this name has ended. Before 0.6.3 most names had no process number. */
    fun abandoned(name: String): Boolean {
        val pid = Regex("""(\d+)-[0-9a-f]{8}-.*""").matchEntire(name)?.groupValues?.get(1)?.toLongOrNull() ?: return true
        return !ProcessHandle.of(pid).isPresent
    }

    /** Removes what runs that were killed left behind. Some of it holds logins. */
    fun removeOld(saveDir: File, keep: Set<String>) {
        // A day: the number may belong to another program by now, and no download takes that long.
        work.listFiles().orEmpty().filter { it.name !in keep }.filter { abandoned(it.name) || System.currentTimeMillis() - it.lastModified() > 86_400_000L }.forEach { it.deleteRecursively() }
        val part = Regex("""\.magpie-([0-9a-f-]{36,})\.part""")
        saveDir.listFiles().orEmpty().filter { f -> part.matchEntire(f.name)?.let { abandoned(it.groupValues[1]) } == true }.forEach { it.delete() }
    }

    /** Writes a file that other users of the computer cannot read, at no moment. */
    fun privately(file: File, bytes: ByteArray): File {
        file.parentFile.mkdirs()
        file.delete()
        if (!windows) Files.createFile(file.toPath(), PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
        file.writeBytes(bytes)
        return file
    }
}

/** A site the user can log in to from the app. On the desktop X also goes through yt-dlp. */
data class Login(val label: String, val domain: String, val url: String, val cookie: String) {
    companion object {
        val X = Login("X", "x.com", "https://x.com/i/flow/login", "auth_token")
        val all = listOf(X) + Site.entries.map { Login(it.label, it.domain, it.login, it.cookie) }
        fun of(key: String) = all.firstOrNull { it.domain == key }
        fun forUrl(url: String): Login? {
            val host = com.h4ru.magpie.Links.run { home(host(url) ?: return null) }
            if (host == "twitter.com" || host.endsWith(".twitter.com")) return X
            return all.firstOrNull { host == it.domain || host.endsWith("." + it.domain) }
                ?: custom(host).takeIf { it.loggedIn }
        }

        /** Any other site: there is no knowing which cookie means "logged in", so all are kept when the window is closed. */
        fun custom(host: String) = com.h4ru.magpie.Links.domain(host).let { Login(it, it, "https://$host/", "") }

        /**
         * Up to 0.6.0 a login to a.pe.kr was kept as pe.kr.txt, where it is no longer looked for.
         * Its cookies say which site they are of, so they go into that site's file.
         */
        fun moveOld() {
            // Short addresses (youtu.be) use the login of their site since 0.6.2.
            for (f in Paths.cookies.listFiles().orEmpty()) f.name.removeSuffix(".txt").let { if (com.h4ru.magpie.Links.home(it) != it) f.delete() }
            for (f in Paths.cookies.listFiles().orEmpty().filter { it.name.endsWith(".txt") && com.h4ru.magpie.Links.shared(it.name.removeSuffix(".txt")) }) runCatching {
                val rows = f.readLines().filter { it.count { c -> c == '\t' } == 6 }
                for ((domain, mine) in rows.groupBy { com.h4ru.magpie.Links.domain(it.substringBefore('\t').removePrefix(".")) }) {
                    val to = Paths.cookieFile(domain)
                    if (!to.exists() && !com.h4ru.magpie.Links.shared(domain)) Paths.privately(to, ("# Netscape HTTP Cookie File\n" + mine.joinToString("\n", postfix = "\n")).toByteArray())
                }
                f.delete()
            }.onFailure { System.err.println("login ${f.name}: ${it.message}") }
        }

        /** The other sites with a stored login. */
        fun customs(): List<Login> = Paths.cookies.listFiles().orEmpty().filter { it.name.endsWith(".txt") }
            .map { it.name.removeSuffix(".txt") }.filter { of(it) == null }.sorted().map(::custom)
    }

    /** When it ends, in milliseconds; null when that is not known. */
    val until: Long? get() = Paths.cookieFile(domain).takeIf { cookie.isNotEmpty() && it.isFile }?.readLines()?.map { it.split('\t') }?.firstOrNull { it.getOrNull(5) == cookie }?.getOrNull(4)?.toLongOrNull()?.takeIf { it > 0 }?.times(1000)

    val loggedIn get() = Paths.cookieFile(domain).let { f -> f.isFile && f.readText().lines().any { l -> l.split('\t').getOrNull(5).let { it != null && (cookie.isEmpty() || it == cookie) } } }
}

/** A few values kept between runs. */
object Settings {
    private val file = File(Paths.data, "settings.properties")
    private val props = Properties().apply { if (file.isFile) file.inputStream().use(::load) }

    /** Moved into place whole, as the history is: a full disk must not cost the settings. */
    @Synchronized private fun save() {
        runCatching {
            val part = Paths.privately(File(Paths.data, "settings.properties.part"), ByteArrayOutputStream().also { props.store(it, null) }.toByteArray())
            Files.move(part.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }.onFailure { System.err.println("settings: ${it.message}") }
    }

    var saveDir: File
        get() = props.getProperty("saveDir")?.let(::File) ?: Paths.defaultSaveDir
        set(v) { props.setProperty("saveDir", v.path); save() }

    fun get(key: String): String? = props.getProperty(key)
    fun put(key: String, value: String) { props.setProperty(key, value); save() }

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
