package com.h4ru.magpie

/** What a user can send along when a link does not work. Nothing in it may tell who that is or let anybody in. */
object Report {
    /** Parts of an address that say which post it is. Any other may be a key to somebody's account. */
    private val NEEDED = setOf("v", "list", "id", "no", "p", "t")
    private val LINK = Regex("""https?://[^\s"'<>]+""")
    private val HOME = Regex("""(?i)([a-z]:[\\/]+users[\\/]+|/home/|/Users/|/data/user/\d+/)[^\\/\s'"]+""")
    private val SECRET = Regex("""(?i)((?:cookie|authorization|token|password|passwd|session|auth_token|ct0|sid)\s*[=:]\s*)\S.*""")
    private val LONG = Regex("""[A-Za-z0-9+/=_-]{48,}""")

    fun link(url: String): String {
        val plain = url.substringBefore('#').replace(Regex("""^(https?://)[^/@?]*@"""), "$1")
        val query = plain.substringAfter('?', "").split('&').filter { it.substringBefore('=') in NEEDED }
        return plain.substringBefore('?') + if (query.isEmpty()) "" else "?" + query.joinToString("&")
    }

    fun clean(text: String): String = text.replace(LINK) { link(it.value) }.replace(HOME, "$1…").replace(SECRET, "$1…").replace(LONG, "…")

    fun of(about: String, url: String, error: String, said: String): String =
        listOf(about, "링크: ${link(url)}", "오류: ${clean(error)}", clean(said).trim().take(1200)).filter { it.isNotBlank() }.joinToString("\n")
}
