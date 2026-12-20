package com.h4ru.magpie

import android.webkit.CookieManager
import android.webkit.WebStorage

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

    fun save() = CookieManager.getInstance().flush()

    fun logout(done: () -> Unit) {
        WebStorage.getInstance().deleteAllData()
        CookieManager.getInstance().removeAllCookies { save(); done() }
    }
}
