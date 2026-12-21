package com.h4ru.magpie

import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatesTest {
    // Signed once with the real key; the file "a.exe" is the three bytes "abc".
    private val list = """{"version":"9.0.0","notes":"n","files":{"windows-x64":{"name":"a.exe","size":3,"sha256":"ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"}}}"""
    private val sig = "MEUCIQDmgyObz1NsvUCH/iQFYf7ZTyGEHAaRa9A7CGiLunQYqQIgASKTe1RJ7k83akot/bwPWYB3qRxysIIx+3zJf3NcTwQ="

    private fun <T> server(vararg files: Pair<String, String>, use: (String) -> T): T {
        val map = files.toMap()
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/") { x ->
            val body = map[x.requestURI.path.drop(1)]?.toByteArray()
            x.sendResponseHeaders(if (body == null) 404 else 200, body?.size?.toLong() ?: -1)
            body?.let { b -> x.responseBody.use { it.write(b) } }
            x.close()
        }
        s.start()
        try { return use("http://127.0.0.1:${s.address.port}") } finally { s.stop(0) }
    }

    @Test fun comparesNumbersNotText() {
        assertTrue(Updates.newer("0.10.0", "0.9.1"))
        assertTrue(Updates.newer("1.0", "0.99.9"))
        assertFalse(Updates.newer("0.4.0", "0.4.0"))
        assertFalse(Updates.newer("0.3.9", "0.4.0"))
    }

    @Test fun acceptsOnlyTheSignedList() {
        assertTrue(Updates.signed(list.toByteArray(), sig))
        assertFalse(Updates.signed(list.replace("9.0.0", "9.0.1").toByteArray(), sig))
        assertFalse(Updates.signed(list.toByteArray(), "not a signature"))
    }

    @Test fun findsAndDownloads() = server("latest.json" to list, "latest.json.sig" to sig, "a.exe" to "abc") { url ->
        val dir = File.createTempFile("magpie", "").apply { delete(); mkdirs() }
        File(dir, "old.exe").writeText("x")
        val r = Updates("windows-x64", url).check("0.4.0")!!
        assertEquals("9.0.0", r.version)
        assertEquals("abc", Updates("windows-x64", url).download(r, dir).readText())
        assertEquals(listOf("a.exe"), dir.list()!!.toList())
        assertNull(Updates("windows-x64", url).check("9.0.0"))
        assertNull(Updates("solaris", url).check("0.4.0"))
        dir.deleteRecursively()
        Unit
    }

    @Test fun refusesATamperedListOrFile() {
        server("latest.json" to list.replace("9.0.0", "9.9.9"), "latest.json.sig" to sig) { url ->
            assertThrows(IllegalStateException::class.java) { Updates("windows-x64", url).check("0.4.0") }
        }
        server("latest.json" to list, "latest.json.sig" to sig, "a.exe" to "abd") { url ->
            val dir = File.createTempFile("magpie", "").apply { delete(); mkdirs() }
            val r = Updates("windows-x64", url).check("0.4.0")!!
            assertThrows(IllegalStateException::class.java) { Updates("windows-x64", url).download(r, dir) }
            assertEquals(0, dir.list()!!.size)
            dir.deleteRecursively()
        }
    }
}
