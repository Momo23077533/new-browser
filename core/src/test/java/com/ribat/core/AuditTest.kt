// SPDX-License-Identifier: Apache-2.0
package com.ribat.core

import org.junit.Assert.*
import org.junit.Test

class AuditTest {
    private val snapshot = PolicySnapshot.restore(1, 2)
    private val engine = ContentPolicy(listOf("www.example.org/blocked"), listOf("", "  ", "هدى", "إباحية"))

    @Test fun arabicHarakatAndInvisibleSelectors() {
        assertEquals("اااا ه ي", Terms.normalize("أإآٱ ة ى"))
        for (code in listOf(0x640, 0x610, 0x61A, 0x64B, 0x65F, 0x670, 0x6D6, 0x6ED,
                0x34F, 0xFE00, 0xFE0F, 0xE0100, 0xE01EF, 0x200B)) {
            assertEquals("هدي", Terms.normalize("هـد" + String(Character.toChars(code)) + "ى"))
        }
        assertEquals(Decision.Block(Reason.TERMS), engine.decide("https://example.org/?q=اِبَـاحِيه", snapshot))
    }

    @Test fun percentSignsAndMalformedOctetsAreDistinct() {
        val url = requireNotNull(WebUrls.parse("https://example.org/100%/%GG?r=50%&q=%25#100%"))
        assertEquals("/100%/%GG", url.path)
        assertEquals("r=50%&q=%", url.query)
        assertEquals(Decision.Allow, engine.decide("https://example.org/?r=100%#100%", snapshot))
        assertNull(WebUrls.parse("https://example.org/?r=%ff"))
        assertEquals(Decision.Redirect("https://google.com/search?q=50%25&safe=active"),
            engine.decide("https://google.com/search?q=50%", snapshot))
    }

    @Test fun commonParametersOnlyOnDocumentsAndSearchEndpoints() {
        for (key in listOf("p", "text", "term", "words", "s")) {
            val plain = "https://images.example.org/a.jpg?$key=هدي"
            assertEquals(Decision.Allow, engine.decide(plain, snapshot, false))
            assertEquals(Decision.Block(Reason.TERMS), engine.decide(plain, snapshot))
            assertEquals(Decision.Block(Reason.TERMS), engine.decide(plain.replace("/a.jpg", "/v2/search"), snapshot, false))
        }
    }

    @Test fun wwwPathKeyAndSchemeHandling() {
        for (host in listOf("example.org", "www.example.org")) {
            assertEquals(Decision.Block(Reason.SITE), engine.decide("https://$host/blocked/more", snapshot))
        }
        for (scheme in listOf("tel:12345", "tg:12345", "vnd.youtube:12345", "sms:12")) {
            assertEquals(scheme, AddressBar.resolve(scheme))
            assertEquals(Decision.Block(Reason.SCHEME), engine.decide(scheme, snapshot))
        }
        assertEquals("https://example.org:8080/path", AddressBar.resolve("example.org:8080/path"))
    }

    @Test fun popupUsesPolicyTargetOrRejects() {
        val raw = "https://www.google.com/search?q=maps"
        val target = "$raw&safe=active"
        assertEquals(target, engine.decide(raw, snapshot).popupTarget(raw))
        assertEquals(target, engine.decide(target, snapshot).popupTarget(target))
        assertNull(engine.decide("tel:123", snapshot).popupTarget("tel:123"))
        assertNull(engine.decide("https://example.org/blocked", snapshot).popupTarget(raw))
    }
}
