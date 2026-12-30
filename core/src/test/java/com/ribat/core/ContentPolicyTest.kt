// SPDX-License-Identifier: Apache-2.0
package com.ribat.core

import java.net.URLEncoder
import javax.crypto.KeyGenerator
import org.junit.Assert.*
import org.junit.Test

class ContentPolicyTest {
    private fun lines(name: String) = requireNotNull(javaClass.getResourceAsStream("/$name"))
        .bufferedReader().use { it.readLines() }

    private val base = lines("ribat_base_blocklist.txt")
    private val terms = lines("terms.txt")
    private val engine = ContentPolicy(base, terms)
    private val snapshot = PolicySnapshot.restore(1, 1)

    @Test fun everySuppliedRuleIsEffective() {
        assertEquals(705, base.distinct().size)
        for (rule in base) {
            val url = when {
                "://" in rule -> rule
                "?*" in rule -> "https://" + rule.substringBefore('?') + "?q=" +
                    URLEncoder.encode(rule.substringAfter("?*").dropLast(1), "UTF-8")
                else -> "https://" + rule.replace("*.", "probe.").replace(".*", ".example")
            }
            assertEquals(rule, Decision.Block(Reason.SITE), engine.decide(url, snapshot))
        }
    }

    @Test fun nativeExtensionParityAndStableRedirects() {
        val providers = ContentPolicy(emptyList(), terms)
        for (line in lines("parity.tsv")) {
            val (mask, expected, url) = line.split('\t')
            val policy = if (mask == "-") providers else engine
            val state = snapshot.next(feeds = FeedSettings.fromBits(mask.toIntOrNull() ?: 7))
            val actual = when (val action = policy.decide(url, state)) {
                Decision.Allow -> "ALLOW"
                is Decision.Block -> action.reason.name
                is Decision.Redirect -> {
                    assertEquals(line, Decision.Allow, policy.decide(action.target, state))
                    action.target
                }
            }
            assertEquals(line, expected, actual)
        }
    }

    @Test fun addressAndIpv6() {
        assertEquals("http://[::1]:8080/", AddressBar.resolve("http://[::1]:8080/"))
        assertEquals("[::1]", WebUrls.parse("http://[::1]:8080/")?.host)
        assertNull(WebUrls.parse("http://[:::1]:8080/"))
        assertEquals("https://[::1]:8080/", AddressBar.resolve("[::1]:8080/"))
        assertEquals("https://localhost:8787/test", AddressBar.resolve("localhost:8787/test"))
        assertEquals("https://example.org", AddressBar.resolve("example.org"))
        assertEquals("https://www.google.com/search?q=one+%26+two", AddressBar.resolve("one & two"))
        assertEquals(Decision.Block(Reason.SCHEME), engine.decide(AddressBar.resolve("tg:join"), snapshot))
    }

    @Test fun internationalHostBucketsAndNonMatchingBoundaries() {
        val policy = ContentPolicy(listOf("bücher.example", "*.other", "4get.*"), terms)
        assertEquals(Decision.Block(Reason.SITE), policy.decide("https://xn--bcher-kva.example/", snapshot))
        assertEquals(Decision.Allow, policy.decide("https://other/", snapshot))
        assertEquals(Decision.Allow, policy.decide("https://4getter.org/", snapshot))
        val custom = snapshot.next(rules = listOf(SiteRule("*.example"), SiteRule("test.*")))
        assertTrue(custom.matches(requireNotNull(WebUrls.parse("https://test.co.uk/"))))
        assertTrue(custom.matches(requireNotNull(WebUrls.parse("https://nested.site.example/"))))
    }

    @Test fun keyAliasesAndUnicode() {
        for (key in listOf("q", "query", "search_query", "p", "wd", "text", "s", "keyword", "%71")) {
            for (term in listOf("ＰＯＲＮ", "p\u200corn", "إِبَاْحِيّ", "سـ\u200bكس")) {
                assertEquals("$key/$term", Decision.Block(Reason.TERMS),
                    engine.decide("https://example.org/?$key=$term", snapshot))
            }
        }
    }

    @Test fun allFeedCombinationsAreAuthenticatedAndIndependent() {
        val secret = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val codec = GcmStateCodec(Edition("com.ribat.browser"), secret)
        for (bits in 0..7) {
            val policy = snapshot.next(feeds = FeedSettings.fromBits(bits))
            val restored = codec.open(codec.seal(policy, 1), 2)
            assertEquals(bits, restored.feeds.bits())
            assertEquals(7, snapshot.feeds.bits())
            assertEquals(Decision.Allow, engine.decide("https://m.youtube.com/results?search_query=sky", restored))
            assertEquals(Decision.Allow, engine.decide("https://youtube.com/watch?v=abc", restored))
        }
        assertThrows(IllegalArgumentException::class.java) { FeedSettings.fromBits(8) }
    }
}
