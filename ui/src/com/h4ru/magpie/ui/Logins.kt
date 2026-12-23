package com.h4ru.magpie.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.h4ru.magpie.Cookies
import com.h4ru.magpie.Links
import org.json.JSONObject

/** A site the user is logged in to. [until] in milliseconds, null when it is not known. */
class Account(val domain: String, val label: String, val until: Long?)

/** Tells about logins that end or have ended before downloads fail because of them. */
class Logins(private val host: Host) {
    class Note(val domain: String, val text: String)

    /** What there is to say now, about one login at a time. */
    var note by mutableStateOf<Note?>(null)
        private set

    /** By domain: "label", "until" which the user was told of, "bad" when the site refused it. */
    private val known = host.get(KEY)?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()

    private fun save() = host.put(KEY, known.toString())

    @Synchronized fun check(now: Long = System.currentTimeMillis()) {
        val here = host.logins().associateBy { it.domain }
        val before = known.toString()
        for (a in here.values) (known.optJSONObject(a.domain) ?: JSONObject().also { known.put(a.domain, it) }).put("label", a.label)
        note = known.keys().asSequence().toList().sorted().firstNotNullOfOrNull { domain ->
            val k = known.getJSONObject(domain)
            val label = k.optString("label", domain)
            val a = here[domain]
            val text = when {
                a == null -> "$label 로그인이 끝났습니다"
                k.optBoolean("bad") -> "${label}에서 다시 로그인하라고 합니다"
                a.until != null && a.until == k.optLong("until") -> null
                else -> Cookies.ending(label, a.until, now)
            }
            text?.let { Note(domain, it) }
        }
        if (known.toString() != before) save()
    }

    /** A download of [url] failed with [message]. */
    @Synchronized fun failed(url: String, message: String) {
        if (!Cookies.refused(message)) return
        val site = Links.domain(Links.host(url) ?: return).let { if (it == "twitter.com") "x.com" else it }
        if (host.logins().none { it.domain == site }) return
        check()
        known.optJSONObject(site)?.put("bad", true)
        save()
        check()
    }

    fun bad(domain: String) = known.optJSONObject(domain)?.optBoolean("bad") ?: false

    /** The user knows and does not want to hear it again. */
    @Synchronized fun hush() {
        val domain = note?.domain ?: return
        val a = host.logins().firstOrNull { it.domain == domain }
        if (a == null) known.remove(domain) else known.optJSONObject(domain)?.apply { remove("bad"); a.until?.let { put("until", it) } }
        save()
        check()
    }

    fun renew(domain: String) {
        known.optJSONObject(domain)?.remove("bad")
        save()
        host.login(domain)
    }

    /** Logged out on purpose; null: everywhere. */
    @Synchronized fun forget(domain: String?) {
        if (domain != null) known.remove(domain) else known.keys().asSequence().toList().forEach(known::remove)
        save()
        check()
    }

    private companion object { const val KEY = "logins" }
}
