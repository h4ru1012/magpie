package com.h4ru.magpie

import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import org.json.JSONObject

/** A newer version for this platform. [file] is relative to where the list was found. */
data class Release(val version: String, val notes: String, val file: String, val size: Long, val sha256: String)

/**
 * Finds and fetches new versions. `latest.json` lists one file per platform and is signed
 * (`latest.json.sig`, made by tools/release.sh with a key that is not in the repository),
 * and each file must match the checksum in it. So whoever controls the server or the
 * connection still cannot make the app install something else.
 */
class Updates(private val platform: String, base: String? = null) {
    private val base = (base ?: BASE).trimEnd('/') + "/"

    /** The newer release, or null when [current] is the newest. Throws when it cannot tell. */
    fun check(current: String): Release? {
        val list = open("latest.json").use { it.readBytes() }
        val signature = open("latest.json.sig").use { it.readBytes() }
        check(signed(list, String(signature).trim())) { "업데이트 목록의 서명이 맞지 않습니다" }
        return parse(String(list), platform)?.takeIf { newer(it.version, current) }
    }

    /** Downloads into [dir] and returns the checked file. A finished earlier download is reused. */
    fun download(release: Release, dir: File, progress: (Float) -> Unit = {}): File {
        require(release.file.matches(Regex("[A-Za-z0-9._-]+"))) { "파일 이름이 이상합니다" }
        dir.mkdirs()
        val target = File(dir, release.file)
        dir.listFiles().orEmpty().filter { it != target }.forEach { it.delete() } // older versions
        if (target.isFile && sha256(target) == release.sha256) return target
        val part = File(dir, release.file + ".part")
        open(release.file).use { input ->
            part.outputStream().use { out ->
                val buf = ByteArray(1 shl 16)
                var done = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    done += n
                    check(done <= release.size) { "파일이 목록에 적힌 것보다 큽니다" }
                    out.write(buf, 0, n)
                    progress(done.toFloat() / release.size)
                }
            }
        }
        if (sha256(part) != release.sha256) { part.delete(); error("받은 파일이 원본과 다릅니다") }
        target.delete()
        check(part.renameTo(target)) { "받은 파일을 옮기지 못했습니다" }
        return target
    }

    private fun open(name: String): InputStream {
        val c = URL(base + name).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        c.useCaches = false
        if (c.responseCode != 200) { c.disconnect(); error("업데이트 서버 응답 ${c.responseCode}") }
        return c.inputStream
    }

    companion object {
        const val BASE = "https://github.com/h4ru1012/magpie/releases/latest/download/"
        private const val KEY = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE2QI+cFbgg4QlXo7FL61RMrIHd303+OHEXOzat9I3FMThr6quoo0vBiVw736LZKolBzeh6KQbLQpX1CxlJDtoCQ=="

        fun signed(data: ByteArray, signature: String, key: String = KEY): Boolean = try {
            Signature.getInstance("SHA256withECDSA").run {
                initVerify(KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(key))))
                update(data)
                verify(Base64.getDecoder().decode(signature))
            }
        } catch (_: Exception) { false }

        fun parse(json: String, platform: String): Release? {
            val root = JSONObject(json)
            val f = root.getJSONObject("files").optJSONObject(platform) ?: return null
            return Release(root.getString("version"), root.optString("notes"), f.getString("name"), f.getLong("size"), f.getString("sha256").lowercase())
        }

        /** 0.10.0 is newer than 0.9.1. */
        fun newer(a: String, b: String): Boolean {
            val x = a.split('.').map { it.toIntOrNull() ?: 0 }
            val y = b.split('.').map { it.toIntOrNull() ?: 0 }
            for (i in 0 until maxOf(x.size, y.size)) {
                val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
                if (d != 0) return d > 0
            }
            return false
        }

        fun sha256(f: File): String = f.inputStream().use(::sha256)

        fun sha256(input: InputStream): String {
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(1 shl 16)
            while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
