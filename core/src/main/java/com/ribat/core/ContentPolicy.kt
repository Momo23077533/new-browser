// SPDX-License-Identifier: Apache-2.0
package com.ribat.core

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale

enum class Reason { SITE, TERMS, UNSAFE, SHORTS, REELS, TIKTOK, SCHEME, INVALID, WAITING, FOCUS, SCHEDULE, QUOTA, CLOCK, EXTERNAL }

sealed interface Decision {
    data object Allow : Decision
    data class Redirect(val target: String) : Decision
    data class Block(val reason: Reason) : Decision
}

object FeedHosts {
    val tiktok = listOf("tiktok.com", "tiktokv.com", "tiktokcdn.com", "musical.ly", "byteoversea.com")
}

fun Decision.popupTarget(original: String): String? = when (this) {
    Decision.Allow -> original
    is Decision.Redirect -> target
    is Decision.Block -> null
}

internal fun String.within(domain: String) = this == domain || endsWith(".$domain")

/** Compiled once. Exact lookups use hash buckets. Wildcard lookups walk DNS boundaries only. */
class BaseIndex(lines: List<String>) {
    private val exact = HashSet<String>()
    private val suffix = HashSet<String>()
    private val prefix = HashSet<String>()
    private val paths = HashMap<String, MutableList<Pair<String, String?>>>()
    private val schemes = HashSet<String>()

    init {
        for (line in lines) {
            val item = line.trim().lowercase(Locale.ROOT)
            require(item.isNotEmpty())
            when {
                "://" in item -> schemes.add(item)
                item.startsWith("*.") -> suffix.add(WebUrls.host(item.drop(2)))
                item.endsWith(".*") -> prefix.add(WebUrls.host(item.dropLast(2)))
                '/' in item -> {
                    val path = "/" + item.substringAfter('/').substringBefore('?')
                    val query = if ('?' in item) {
                        val pattern = item.substringAfter('?')
                        require(pattern.startsWith('*') && pattern.endsWith('*'))
                        Terms.normalize(pattern.trim('*'))
                    } else null
                    paths.getOrPut(WebUrls.host(item.substringBefore('/')).removePrefix("www.")) { mutableListOf() }
                        .add(path to query)
                }
                else -> exact.add(WebUrls.host(item))
            }
        }
    }

    fun listedScheme(input: String) = input.lowercase(Locale.ROOT) in schemes

    fun matches(url: SiteUrl): Boolean {
        val host = url.host.removePrefix("www.")
        if (host in exact || url.host in exact) return true
        var dot = url.host.indexOf('.')
        while (dot > 0) {
            if (url.host.substring(dot + 1) in suffix) return true
            dot = url.host.indexOf('.', dot + 1)
        }
        dot = host.indexOf('.')
        while (dot > 0) {
            if (host.substring(0, dot) in prefix) return true
            dot = host.indexOf('.', dot + 1)
        }
        val bucket = paths[host] ?: return false
        val query = Terms.normalize(url.query)
        return bucket.any { (path, token) ->
            url.path.startsWith(path, ignoreCase = true) && (token == null || token in query)
        }
    }
}

object AddressBar {
    private val scheme = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")
    private val port = Regex("""^[^/:\s]+:[0-9]{1,5}(?:/|$)""")

    fun resolve(text: String): String {
        val value = text.trim()
        val authority = value.substringBefore('/').substringBefore('?').substringBefore('#')
        return when {
            scheme.containsMatchIn(value) && !(port.containsMatchIn(value) &&
                (authority.substringBefore(':').equals("localhost", true) ||
                    ('.' in authority && !value.startsWith("vnd.", true)))) -> value
            value.none(Char::isWhitespace) && ('.' in authority || authority.startsWith("[") ||
                authority.substringBefore(':').equals("localhost", true)) -> "https://$value"
            else -> "https://www.google.com/search?q=" + URLEncoder.encode(value, "UTF-8")
        }
    }
}

private val generic = setOf("s", "p", "text", "term", "words")
private val searchRoute = Regex("""(?:^|/)(?:search|results|images|videos|find|query|i\.js|v\.js|d\.js)(?:/|$)""")
private val searchKeys = setOf("q", "query", "search_query", "p", "wd", "text", "search", "keyword", "keywords", "term", "s", "oq", "words")
private val google = Regex("""(?:www\.|images\.|video\.|m\.)?google\.(?:com|[a-z]{2,3}|(?:com|co)\.[a-z]{2})""")
private val yandex = Regex("""(?:www\.|m\.)?yandex\.(?:ru|com|com\.tr|by|kz|uz|az|eu)""")
private val yahoo = Regex("""(?:[a-z]{2}\.)?(?:images\.|video\.)?search\.yahoo\.(?:com|co\.jp)""")

private fun decode(value: String) = URLDecoder.decode(value, "UTF-8")
private fun searchParts(raw: String): List<Pair<String, String>> =
    raw.split('&').map { decode(it.substringBefore('=')).lowercase(Locale.ROOT) to it }

class ContentPolicy(lines: List<String>, terms: List<String>) {
    private val index = BaseIndex(lines)
    private val words = terms.map(Terms::normalize).filter { it.isNotEmpty() && ' ' !in it }.toSet()
    private val phrases = terms.map(Terms::normalize).filter { ' ' in it }.toSet()

    private fun explicit(value: String): Boolean {
        val normalized = Terms.normalize(value)
        return normalized.split(' ').any { it in words } ||
            phrases.any { " $it " in " $normalized " }
    }

    fun decide(input: String, snapshot: PolicySnapshot, document: Boolean = true): Decision {
        val url = WebUrls.parse(input) ?: return Decision.Block(when {
            index.listedScheme(input) -> Reason.SITE
            input.startsWith("https:", true) || input.startsWith("http:", true) -> Reason.INVALID
            else -> Reason.SCHEME
        })
        if (index.matches(url) || snapshot.matches(url)) return Decision.Block(Reason.SITE)
        val host = url.host
        val path = url.path.lowercase(Locale.ROOT)
        val flags = snapshot.feeds
        if (flags.tiktok && FeedHosts.tiktok.any(host::within)) return Decision.Block(Reason.TIKTOK)
        val segments = path.split('/')
        if (flags.shorts && ((host.within("youtube.com") && "shorts" in segments) ||
                ((host.within("youtube.com") || host == "youtubei.googleapis.com") &&
                    (path == "/youtubei/v1/reel" || path.startsWith("/youtubei/v1/reel/"))))) {
            return Decision.Block(Reason.SHORTS)
        }
        if (flags.reels && host.within("instagram.com") &&
            ("reels" in segments || "reel" in segments)) {
            return Decision.Block(Reason.REELS)
        }
        val uri = URI(WebUrls.tolerated(input))
        val search = document || searchRoute.containsMatchIn(path)
        val parts = searchParts(uri.rawQuery.orEmpty())
        if (explicit(host) || explicit(url.path) || parts.any { (key, raw) ->
                key in searchKeys && (search || key !in generic) && explicit(decode(raw.substringAfter('=', "")))
            } || explicit(uri.fragment.orEmpty())) {
            return Decision.Block(Reason.TERMS)
        }
        val duck = host in setOf("duckduckgo.com", "www.duckduckgo.com", "safe.duckduckgo.com",
            "html.duckduckgo.com", "lite.duckduckgo.com", "duck.com", "www.duck.com", "ddg.gg", "www.ddg.gg")
        if (duck && "!safeoff" in url.query.lowercase(Locale.ROOT)) return Decision.Block(Reason.UNSAFE)
        val route = path.trimEnd('/')
        val (key, value) = when {
            google.matches(host) && route in setOf("/search", "/images", "/videos", "/webhp", "/imgres", "/news", "/imghp", "/custom", "/m/search", "") ->
                "safe" to "active"
            host in setOf("bing.com", "www.bing.com", "m.bing.com", "cn.bing.com", "www2.bing.com") &&
                (route in setOf("", "/search", "/images", "/videos") ||
                    route.startsWith("/images/") || route.startsWith("/videos/")) -> "adlt" to "strict"
            duck && route in setOf("", "/html", "/lite", "/search", "/i.js", "/v.js", "/d.js") -> "kp" to "1"
            yahoo.matches(host) && route.startsWith("/search") -> "vm" to "r"
            host == "search.brave.com" && route in setOf("/search", "/images", "/videos") ->
                "safesearch" to "strict"
            host in setOf("startpage.com", "www.startpage.com") &&
                (route.startsWith("/sp/") || route == "/search") -> "qadf" to "heavy"
            host in setOf("ecosia.org", "www.ecosia.org") &&
                route in setOf("/search", "/images", "/videos") -> "safesearch" to "strict"
            host in setOf("qwant.com", "www.qwant.com") &&
                route in setOf("", "/search", "/images", "/videos") -> "safesearch" to "2"
            (yandex.matches(host) || host in setOf("ya.ru", "www.ya.ru")) && (route.startsWith("/search") || route.startsWith("/images") ||
                route.startsWith("/video")) -> "family" to "yes"
            else -> return Decision.Allow
        }
        val authority = if (duck && route !in setOf("/i.js", "/v.js", "/d.js"))
            "safe.duckduckgo.com" else uri.rawAuthority
        if (uri.scheme.equals("https", true) && authority == uri.rawAuthority &&
            parts.singleOrNull { it.first == key }?.second == "$key=$value") return Decision.Allow
        val fields = parts.filter { it.first != key && it.second.isNotEmpty() }.map { it.second }
        val query = (fields + "$key=$value").joinToString("&")
        val result = "https://" + authority + uri.rawPath.ifEmpty { "/" } + "?" + query +
            (uri.rawFragment?.let { "#$it" } ?: "")
        return if (result == input) Decision.Allow else Decision.Redirect(result)
    }
}
