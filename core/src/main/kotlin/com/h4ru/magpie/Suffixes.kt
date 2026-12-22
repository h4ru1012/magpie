package com.h4ru.magpie

import java.net.IDN

/**
 * Names under which anyone can register a site (com, co.kr, pe.kr, github.io), from
 * publicsuffix.org. A login must never be shared across one of these.
 */
internal object Suffixes {
    private val rules: Set<String> by lazy {
        Suffixes::class.java.getResourceAsStream("/public_suffix_list.dat")!!.bufferedReader().useLines { lines ->
            lines.map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("//") }.map(::ascii).toHashSet()
        }
    }

    /** Addresses arrive in their xn-- form, the list has the real letters. */
    private fun ascii(rule: String) = if (rule.all { it.code < 128 }) rule else {
        val mark = rule.takeWhile { it in "!*." }
        mark + IDN.toASCII(rule.removePrefix(mark), IDN.ALLOW_UNASSIGNED)
    }

    fun isSuffix(host: String) = "!$host" !in rules && (host in rules || "*." + host.substringAfter('.', "") in rules)

    /** The registered name [host] belongs to, or [host] itself when it is a suffix. */
    fun registered(host: String): String {
        val p = host.split('.')
        for (i in p.indices) {
            val name = p.drop(i).joinToString(".")
            if ("!$name" in rules) return name // an exception to a * rule
            val under = p.drop(i + 1).joinToString(".")
            if (name in rules || under.isNotEmpty() && "*.$under" in rules) return p.drop(maxOf(i - 1, 0)).joinToString(".")
        }
        return p.takeLast(2).joinToString(".")
    }
}
