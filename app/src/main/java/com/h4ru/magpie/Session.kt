package com.h4ru.magpie

import android.webkit.CookieManager
import android.webkit.WebStorage

/** The X login lives only in this app's WebView cookie store. */
object Session {
    const val HOME = "https://x.com"
    const val LOGIN = "https://x.com/login"
    const val SENSITIVE = "https://x.com/settings/content_you_see"

    fun loggedIn(): Boolean =
        CookieManager.getInstance().getCookie(HOME).orEmpty()
            .split(';').any { it.trim().startsWith("auth_token=") && it.substringAfter('=').isNotBlank() }

    fun save() = CookieManager.getInstance().flush()

    fun logout(done: () -> Unit) {
        WebStorage.getInstance().deleteAllData()
        CookieManager.getInstance().removeAllCookies { save(); done() }
    }
}
