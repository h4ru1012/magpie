package com.h4ru.magpie

import java.text.SimpleDateFormat
import java.util.Locale

/** How long logins last. */
object Cookies {
    private const val DAY = 86_400_000L

    /** From "name=value; Domain=…; Expires=…", in milliseconds; null when it does not say. */
    fun until(set: String, now: Long): Long? {
        fun value(name: String) = set.split(';').firstOrNull { it.trim().startsWith("$name=", true) }?.substringAfter('=')?.trim()
        value("Max-Age")?.toLongOrNull()?.let { return now + it * 1000 }
        return value("Expires")?.let { runCatching { SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).parse(it.replace('-', ' '))?.time }.getOrNull() }
    }

    /** What to say of a login to [site] that lasts [until], null as long as there is time. */
    fun ending(site: String, until: Long?, now: Long): String? = when {
        until == null || until - now > 7 * DAY -> null
        until <= now -> "$site 로그인이 만료됐습니다"
        until - now < DAY -> "$site 로그인이 오늘 만료됩니다"
        else -> "$site 로그인이 ${(until - now) / DAY}일 뒤 만료됩니다"
    }

    /** Whether a download that failed with [message] says that the login is no longer good. */
    fun refused(message: String) = "로그인이 만료" in message || "로그인이 필요합니다" in message
}
