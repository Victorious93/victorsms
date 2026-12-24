package com.victorious.sms.ui.screens

import java.text.Normalizer
import java.util.Locale

/**
 * Search inside one chat (roadmap 10e, like Signal and Google Messages). Pure Kotlin, JVM-tested. Every word of the query
 * must appear in a message; case and accents are ignored ("cafe" finds "Café"). Nothing leaves the phone.
 */
object ChatSearch {
    private val marks = Regex("\\p{M}+")

    fun fold(s: String): String = marks.replace(Normalizer.normalize(s, Normalizer.Form.NFD), "").lowercase(Locale.ROOT)

    fun words(query: String): List<String> = fold(query).split(Regex("\\s+")).filter { it.isNotEmpty() }.distinct()

    /** Positions in [texts] (oldest first) that hold every word of [query], newest first. Empty for a blank query. */
    fun matches(texts: List<String>, query: String): List<Int> {
        val w = words(query)
        if (w.isEmpty()) return emptyList()
        return texts.indices.reversed().filter { i -> val t = fold(texts[i]); w.all { t.contains(it) } }
    }

    /** "2 of 5", "No matches", or null before anything is typed. [current] counts from 0. */
    fun label(query: String, count: Int, current: Int): String? = when {
        words(query).isEmpty() -> null
        count == 0 -> "No matches"
        else -> "${current.coerceIn(0, count - 1) + 1} of $count"
    }

    /** Next position after [current] when stepping to older (+1) or newer (-1) matches, wrapping around. */
    fun step(current: Int, count: Int, delta: Int): Int = if (count == 0) 0 else Math.floorMod(current + delta, count)
}
