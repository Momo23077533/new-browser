// SPDX-License-Identifier: Apache-2.0
package com.ribat.core

import java.net.IDN
import java.net.URI
import java.net.URLDecoder
import java.text.Normalizer
import java.util.Collections
import java.util.Locale

data class SiteUrl(val host: String, val path: String, val query: String)

fun interface UrlCanonicalizer {
    fun parse(input: String): SiteUrl?
}

object WebUrls : UrlCanonicalizer {
    private val authority = Regex("""([^:@]+)(?::([0-9]{1,5}))?""")

    internal fun host(input: String): String {
        val ascii = IDN.toASCII(input, IDN.USE_STD3_ASCII_RULES)
            .removeSuffix(".").lowercase(Locale.ROOT)
        require(ascii.length in 1..253 && ascii.split('.').all { it.isNotEmpty() })
        return ascii
    }

    override fun parse(input: String): SiteUrl? = try {
        require(input.length <= 16384 && '\\' !in input)
        val uri = URI(input)
        require(uri.scheme?.lowercase(Locale.ROOT) in setOf("https", "http"))
        val match = requireNotNull(authority.matchEntire(requireNotNull(uri.rawAuthority)))
        val port = match.groupValues[2]
        require(port.isEmpty() || port.toInt() in 1..65535)
        val path = uri.path.ifEmpty { "/" }
        require(path.none { it.isISOControl() || it == '\\' || it == '\uFFFD' })
        val segments = mutableListOf<String>()
        for (part in path.split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> if (segments.isNotEmpty()) segments.removeAt(segments.lastIndex)
                else -> segments.add(part)
            }
        }
        val suffix = if (segments.isNotEmpty() &&
            (path.endsWith('/') || path.endsWith("/.") || path.endsWith("/.."))) "/" else ""
        val query = URLDecoder.decode(uri.rawQuery.orEmpty(), "UTF-8")
        require('\uFFFD' !in query)
        SiteUrl(host(match.groupValues[1]), "/" + segments.joinToString("/") + suffix, query)
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: java.net.URISyntaxException) {
        null
    }
}

object Terms {
    private val invisible = Regex("""\p{Cf}+""")
    private val separator = Regex("""[^\p{L}\p{M}\p{N}]+""")

    fun normalize(text: String): String {
        val folded = Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
        return separator.replace(invisible.replace(folded, ""), " ").trim()
    }
}

fun interface RuleMatcher {
    fun matches(url: SiteUrl): Boolean
}

/** A leading *. requires a real subdomain. Path globs are case sensitive. */
data class SiteRule(val hostPattern: String, val pathPattern: String = "/*") : RuleMatcher {
    private val subdomains = hostPattern.startsWith("*.")
    private val domain = WebUrls.host(hostPattern.removePrefix("*."))

    init {
        require(pathPattern.startsWith('/') && pathPattern.length <= 512)
    }

    override fun matches(url: SiteUrl): Boolean {
        if (subdomains && !url.host.endsWith(".$domain")) return false
        if (!subdomains && url.host != domain) return false
        var i = 0
        var j = 0
        var star = -1
        var retry = 0
        while (i < url.path.length) {
            when {
                pathPattern.getOrNull(j) == '*' -> { star = j++; retry = i }
                pathPattern.getOrNull(j) == url.path[i] -> { i++; j++ }
                star >= 0 -> { j = star + 1; i = ++retry }
                else -> return false
            }
        }
        return pathPattern.drop(j).all { it == '*' }
    }
}

class PolicySnapshot private constructor(
    val revision: Long,
    val schemaVersion: Int,
    rules: Collection<SiteRule>,
    terms: Collection<String>,
) : RuleMatcher {
    val rules: List<SiteRule> = Collections.unmodifiableList(rules.toList())
    val terms: List<String> = Collections.unmodifiableList(terms.map(Terms::normalize).distinct())

    init {
        require(schemaVersion == 1 && revision in 1..MAX_REVISION)
        require(this.terms.none { it.isBlank() })
    }

    fun next(rules: Collection<SiteRule> = this.rules, terms: Collection<String> = this.terms) =
        PolicySnapshot(revision + 1, schemaVersion, rules, terms)

    override fun matches(url: SiteUrl): Boolean {
        if (rules.any { it.matches(url) }) return true
        val words = " " + Terms.normalize(url.query) + " "
        return terms.any { " $it " in words }
    }

    companion object {
        const val MAX_REVISION = 9007199254740991L
        fun restore(
            revision: Long,
            schemaVersion: Int,
            rules: Collection<SiteRule> = emptyList(),
            terms: Collection<String> = emptyList(),
        ) = PolicySnapshot(revision, schemaVersion, rules, terms)
    }
}
