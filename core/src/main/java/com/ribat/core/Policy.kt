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
    private val stray = Regex("%(?![0-9a-fA-F]{2})")
    internal fun tolerated(input: String) = stray.replace(input, "%25")
    private val authority = Regex("""(\[[0-9A-Fa-f:.]+\]|[^:@\[\]]+)(?::([0-9]{1,5}))?""")

    internal fun host(input: String): String {
        if (input.startsWith("[")) {
            require(input.endsWith("]") && ':' in input && URI("http://$input/").host != null)
            return input.lowercase(Locale.ROOT)
        }
        val ascii = IDN.toASCII(input, IDN.USE_STD3_ASCII_RULES)
            .removeSuffix(".").lowercase(Locale.ROOT)
        require(ascii.length in 1..253 && ascii.split('.').all { it.isNotEmpty() })
        return ascii
    }

    override fun parse(input: String): SiteUrl? = try {
        require(input.length <= 16384 && '\\' !in input)
        val uri = URI(tolerated(input))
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
    private val invisible = Regex("""[\p{Cf}\u034F\u0640\u0610-\u061A\u064B-\u065F\u0670\u06D6-\u06ED\uFE00-\uFE0F\x{E0100}-\x{E01EF}]+""")
    private val alef = Regex("[أإآٱ]")
    private val separator = Regex("""[^\p{L}\p{M}\p{N}]+""")

    fun normalize(text: String): String {
        val folded = Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
        return separator.replace(alef.replace(invisible.replace(folded, ""), "ا")
            .replace('ة', 'ه').replace('ى', 'ي'), " ").trim()
    }
}

fun interface RuleMatcher {
    fun matches(url: SiteUrl): Boolean
}

/** A leading *. requires a real subdomain. Path globs are case sensitive. */
data class SiteRule(val hostPattern: String, val pathPattern: String = "/*") : RuleMatcher {
    private val suffixWildcard = hostPattern.endsWith(".*")
    private val subdomains = hostPattern.startsWith("*.")
    internal val domain = WebUrls.host(hostPattern.removePrefix("*.").removeSuffix(".*"))

    init {
        require(pathPattern.startsWith('/') && pathPattern.length <= 512)
    }

    override fun matches(url: SiteUrl): Boolean {
        val hostMatches = when {
            subdomains -> url.host.endsWith(".$domain")
            suffixWildcard -> url.host.startsWith("$domain.")
            else -> url.host == domain
        }
        if (!hostMatches) return false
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

data class FeedSettings(val shorts: Boolean = true, val reels: Boolean = true, val tiktok: Boolean = true) {
    fun bits() = (if (shorts) 1 else 0) or (if (reels) 2 else 0) or (if (tiktok) 4 else 0)

    companion object {
        fun fromBits(mask: Int): FeedSettings {
            require(mask in 0..7)
            return FeedSettings(mask and 1 != 0, mask and 2 != 0, mask and 4 != 0)
        }
    }
}

data class VoiceSettings(val enabled: Boolean = false, val stereo: Boolean = false)

class PolicySnapshot private constructor(
    val revision: Long,
    val schemaVersion: Int,
    val generation: Long,
    val focus: FocusState,
    val feeds: FeedSettings,
    val voice: VoiceSettings,
    val vision: VisionMode,
    rules: Collection<SiteRule>,
    terms: Collection<String>,
) : RuleMatcher {
    init { require(rules.size <= 4096 && terms.size <= 4096) }
    val rules: List<SiteRule> = Collections.unmodifiableList(rules.toList())
    private val buckets = this.rules.groupBy { it.domain }
    val terms: List<String> = Collections.unmodifiableList(terms.map(Terms::normalize).distinct())

    init {
        require(schemaVersion >= 3 || voice == VoiceSettings())
        require(schemaVersion == 4 || vision == VisionMode.OFF)
        require(schemaVersion in 1..4 && revision in 1..MAX_REVISION && generation in revision..MAX_REVISION)
        if (schemaVersion == 1) require(generation == revision && !focus.locked && focus.rules.isEmpty() &&
            focus.verifiedFloor == 0L)
        require(this.terms.none { it.isBlank() })
    }

    fun next(
        rules: Collection<SiteRule> = this.rules,
        terms: Collection<String> = this.terms,
        feeds: FeedSettings = this.feeds,
        focus: FocusState = this.focus,
        voice: VoiceSettings = this.voice,
        vision: VisionMode = this.vision,
    ): PolicySnapshot {
        this.focus.validate(focus)
        if (this.focus.locked) {
            require(vision.code >= this.vision.code)
            require(!this.voice.enabled || voice.enabled)
            require(feeds.bits() and this.feeds.bits() == this.feeds.bits())
            require(rules.containsAll(this.rules) && terms.containsAll(this.terms))
        }
        return PolicySnapshot(revision + 1, 4, generation + 1, focus, feeds, voice, vision, rules, terms)
    }

    /** Publish a lock expiry to every frame without consuming a second storage generation. */
    fun checkpoint(ledger: FocusState, trustedUtc: Long?): PolicySnapshot {
        require(ledger.rules == focus.rules && ledger.untilUtcMs == focus.untilUtcMs &&
            ledger.verifiedFloor == focus.verifiedFloor)
        focus.validate(ledger)
        val verified = ledger.verified(trustedUtc)
        val nextRevision = if (vision != VisionMode.OFF && focus.locked && !verified.locked) revision + 1 else revision
        return PolicySnapshot(nextRevision, 4, generation + 1, verified, feeds, voice, vision, rules, terms)
    }

    fun importBackup(other: PolicySnapshot): PolicySnapshot {
        require(other.schemaVersion in 2..4)
        if (focus.locked) {
            focus.validate(other.focus)
            // A foreign backup cannot claim a newer day to clear local usage.
            focus.usage.forEach { (target, spent) -> require(other.focus.usage[target]?.day == spent.day) }
        }
        val spent = other.focus.usage.toMutableMap()
        for (rule in other.focus.rules.filter { it.kind == RuleKind.DAILY_QUOTA }) {
            val local = focus.usage[rule.target] ?: continue
            val remote = spent[rule.target]
            if (remote == null || local.day > remote.day ||
                (local.day == remote.day && local.millis > remote.millis)) spent[rule.target] = local
        }
        val merged = FocusState(other.focus.rules, spent, other.focus.untilUtcMs,
            maxOf(focus.verifiedFloor, other.focus.verifiedFloor))
        return next(other.rules, other.terms, other.feeds, merged, other.voice, other.vision)
    }

    override fun matches(url: SiteUrl): Boolean {
        if (buckets.isNotEmpty()) {
            fun hit(name: String) = buckets[name]?.any { it.matches(url) } == true
            if (hit(url.host)) return true
            var dot = url.host.indexOf('.')
            while (dot > 0) {
                if (hit(url.host.substring(0, dot)) || hit(url.host.substring(dot + 1))) return true
                dot = url.host.indexOf('.', dot + 1)
            }
        }
        if (terms.isEmpty()) return false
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
            feeds: FeedSettings = FeedSettings(),
            focus: FocusState = FocusState(),
            generation: Long = revision,
            voice: VoiceSettings = VoiceSettings(),
            vision: VisionMode = VisionMode.OFF,
        ) = PolicySnapshot(revision, schemaVersion, generation, focus, feeds, voice, vision, rules, terms)
    }
}
