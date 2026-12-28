package com.h4ru.magpie

import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.webkit.CookieManagerCompat
import androidx.webkit.WebViewFeature
import com.h4ru.magpie.ui.Account

/** Logins live only in this app's WebView cookie store. */
object Session {
    const val HOME = "https://x.com"
    const val LOGIN = "https://x.com/login"
    const val SENSITIVE = "https://x.com/settings/content_you_see"

    fun loggedIn(): Boolean = has(HOME, "auth_token")
    fun loggedIn(site: Site): Boolean = has("https://www.${site.domain}", site.cookie)

    fun has(url: String, cookie: String): Boolean =
        CookieManager.getInstance().getCookie(url).orEmpty()
            .split(';').any { it.trim().startsWith("$cookie=") && it.substringAfter('=').isNotBlank() }

    /** As a browser sends them. */
    fun cookies(domain: String): String? = CookieManager.getInstance().getCookie("https://www.$domain")

    /** When the login ends, in milliseconds; null when that is not known. */
    fun until(url: String, cookie: String): Long? = if (!WebViewFeature.isFeatureSupported(WebViewFeature.GET_COOKIE_INFO)) null
        else CookieManagerCompat.getCookieInfo(CookieManager.getInstance(), url).firstOrNull { it.startsWith("$cookie=") }?.let { Cookies.until(it, System.currentTimeMillis()) }

    fun accounts(): List<Account> = listOfNotNull(Account("x.com", "X", until(HOME, "auth_token")).takeIf { loggedIn() }) +
        Site.entries.filter(::loggedIn).map { Account(it.domain, it.label, until("https://www.${it.domain}", it.cookie)) }

    /** Takes back only what says "logged in", or the site would not show its login page. */
    fun end(domain: String) {
        val name = if (domain == "x.com") "auth_token" else Site.entries.firstOrNull { it.domain == domain }?.cookie ?: return
        val m = CookieManager.getInstance()
        for (host in listOf("https://$domain", "https://www.$domain")) for (part in listOf("", "; Domain=.$domain")) m.setCookie(host, "$name=; Max-Age=0; Path=/$part")
        save()
    }

    fun save() = CookieManager.getInstance().flush()

    fun logout(done: () -> Unit) {
        WebStorage.getInstance().deleteAllData()
        CookieManager.getInstance().removeAllCookies { save(); done() }
    }
}
