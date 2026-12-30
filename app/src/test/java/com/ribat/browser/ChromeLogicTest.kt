// SPDX-License-Identifier: MPL-2.0
package com.ribat.browser

import org.junit.Assert.*
import org.junit.Test

class ChromeLogicTest {
    @Test fun omniboxDoesNotDisplayCredentialsOrPath() {
        assertEquals("example.org", domain("https://www.Example.org:8080/a/b#page"))
        assertEquals("xn--bcher-kva.de", domain("https://bücher.de/"))
        assertEquals("", domain("about:blank"))
    }

    @Test fun adjacentAndHistorySwipesMirror() {
        for (rtl in listOf(false, true)) {
            val next = if (rtl) 75f else -75f
            assertEquals(Swipe.NEXT, gesture(next, 2f, rtl, true))
            assertEquals(Swipe.PREVIOUS, gesture(-next, 0f, rtl, true))
            assertEquals(Swipe.FORWARD, gesture(next, 0f, rtl, false, edge = true))
            assertEquals(Swipe.BACK, gesture(-next, 0f, rtl, false, edge = true))
            assertEquals(Swipe.NONE, gesture(next, 0f, rtl, false))
            assertEquals(Swipe.SWITCHER, gesture(2f, -62f, rtl, true))
        }
    }

    @Test fun accidentalDragsDoNotRefreshOrNavigate() {
        assertEquals(Swipe.NONE, gesture(20f, 30f, false, true))
        assertEquals(Swipe.NONE, gesture(98f, 80f, false, true))
        assertEquals(Swipe.NONE, gesture(2f, 144f, false, false))
        assertEquals(Swipe.NONE, gesture(2f, 80f, false, false, atTop = true))
        assertEquals(Swipe.REFRESH, gesture(2f, 144f, false, false, atTop = true))
    }

    @Test fun recentsPreferOpenTabsAndNeverPopulatePrivateHome() {
        val pages = (0..8).map { "https://example.org/$it" }
        val open = listOf("about:blank", pages[3], pages[3])
        assertTrue(recentPages(open, pages, true).isEmpty())
        assertEquals(listOf(3, 0, 1, 2, 4).map { pages[it] }, recentPages(open, pages, false))
    }

    @Test fun tabSearchCombinesTitleAddressAndGroup() {
        fun matches(query: String) = tabMatches(query, "Time zones", "https://example.org", "دراسة")
        assertTrue(matches(" zones   EXAMPLE دراسة "))
        assertTrue(matches(""))
        assertFalse(matches("zones research"))
    }

    @Test fun tabCounterFitsControl() {
        assertEquals("1", tabCount(1))
        assertEquals("99", tabCount(99))
        assertEquals("99+", tabCount(100))
    }
}
