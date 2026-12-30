// SPDX-License-Identifier: MPL-2.0
package com.ribat.browser

import com.ribat.core.WebUrls

fun domain(url: String) = WebUrls.parse(url)?.host?.removePrefix("www.").orEmpty()

enum class Swipe { NEXT, PREVIOUS, SWITCHER, REFRESH, BACK, FORWARD, NONE }

fun gesture(dx: Float, dy: Float, rtl: Boolean, bar: Boolean, edge: Boolean = false,
            atTop: Boolean = false): Swipe {
    val x = if (rtl) -dx else dx
    val horizontal = kotlin.math.abs(x) > kotlin.math.abs(dy) * 1.6f
    if (horizontal && kotlin.math.abs(x) >= 60) {
        if (bar) return if (x < 0) Swipe.NEXT else Swipe.PREVIOUS
        if (edge) return if (x < 0) Swipe.FORWARD else Swipe.BACK
    }
    if (kotlin.math.abs(dx) * 2 < kotlin.math.abs(dy)) {
        if (bar && dy < -46) return Swipe.SWITCHER
        if (!bar && atTop && dy > 106) return Swipe.REFRESH
    }
    return Swipe.NONE
}

fun tabCount(count: Int) = if (count > 99) "99+" else count.toString()
fun tabMatches(query: String, title: String, url: String, group: String) =
    query.trim().split(' ').all { term -> listOf(title, url, group).any { it.contains(term, true) } }

fun recentPages(open: List<String>, history: List<String>, privateMode: Boolean) =
    if (privateMode) emptyList() else (open + history).filter { domain(it).isNotBlank() }.distinct().take(5)
