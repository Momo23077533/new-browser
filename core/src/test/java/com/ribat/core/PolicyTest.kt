// SPDX-License-Identifier: Apache-2.0
package com.ribat.core

import org.junit.Assert.*
import org.junit.Test

class PolicyTest {
    private fun parse(value: String) = requireNotNull(WebUrls.parse(value))

    @Test fun internationalHostAndDotSegments() {
        assertEquals(SiteUrl("xn--bcher-kva.example", "/b/c", "q=hello there"),
            parse("HTTPS://BÜCHER.Example.:443/a/%2E%2e/b%2fc?q=hello+there#ignored"))
    }

    @Test fun malformedUrlsAreRejected() {
        listOf("", "/relative", "https:bad", "http://", "file:///x", "https://u:p@a/",
            "https://a:0", "https://a:65536", "https://a/%GG", "http://bad..host",
            "https://host/%00", "https://host/%5cfoo", "https://a/?q=%ff",
            "https://bad\\host/").forEach { assertNull(it, WebUrls.parse(it)) }
    }

    @Test fun exactHostAndPathBoundaries() {
        val rule = SiteRule("example.org", "/feed")
        assertTrue(rule.matches(parse("https://example.org/feed?q=hi")))
        assertFalse(rule.matches(parse("https://a.example.org/feed")))
        assertFalse(rule.matches(parse("https://example.org/Feed")))
        assertFalse(rule.matches(parse("https://example.org/feeds")))
    }

    @Test fun subdomainGlobAndPathBacktracking() {
        val rule = SiteRule("*.example.org", "/a**b*c")
        assertTrue(rule.matches(parse("https://x.y.example.org/abb/bc")))
        assertTrue(rule.matches(parse("https://x.example.org/abc")))
        assertFalse(rule.matches(parse("https://example.org/abc")))
        assertFalse(rule.matches(parse("https://badexample.org/abc")))
        assertFalse(rule.matches(parse("https://a.example.org/abcd")))
    }

    @Test fun termsAreDecodedAndWordBounded() {
        val snapshot = PolicySnapshot.restore(1, 1, terms = listOf("ＦＯＯ\u200B bar", "رِبَاط"))
        assertTrue(snapshot.matches(parse("https://a/?q=fo%6F---Bar")))
        assertTrue(snapshot.matches(parse("https://a/?q=رِبَاط")))
        assertFalse(snapshot.matches(parse("https://a/?q=food+bar")))
    }

    @Test fun defensiveCopiesAndVersionLimits() {
        val rules = mutableListOf(SiteRule("a"))
        val original = PolicySnapshot.restore(7, 1, rules)
        rules.clear()
        assertEquals(1, original.rules.size)
        assertEquals(8L, original.next().revision)
        assertEquals(7L, original.revision)
        assertThrows(UnsupportedOperationException::class.java) {
            (original.rules as MutableList).clear()
        }
        assertThrows(IllegalArgumentException::class.java) { PolicySnapshot.restore(0, 1) }
        assertThrows(IllegalArgumentException::class.java) { PolicySnapshot.restore(1, 2) }
        assertThrows(IllegalArgumentException::class.java) {
            PolicySnapshot.restore(PolicySnapshot.MAX_REVISION, 1).next()
        }
    }
}
