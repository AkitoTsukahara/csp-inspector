package dev.cspinspector.domain.review

import dev.cspinspector.domain.evaluation.ResourceKind
import dev.cspinspector.domain.policy.Policy
import dev.cspinspector.domain.policy.has
import dev.cspinspector.domain.policy.hashSourcePattern
import dev.cspinspector.domain.policy.nonceSourcePattern
import java.util.Locale

internal enum class PolicyFindingKind { CONFIGURATION, REVIEW, UNKNOWN }

internal enum class PolicyRule(
    val id: String,
    val kind: PolicyFindingKind
) {
    DUPLICATE("CSPP001", PolicyFindingKind.CONFIGURATION),
    MIXED_NONE("CSPP002", PolicyFindingKind.CONFIGURATION),
    UNSAFE_EVAL("CSPP003", PolicyFindingKind.REVIEW),
    UNSAFE_INLINE("CSPP004", PolicyFindingKind.REVIEW),
    MISSING_BASE_URI("CSPP005", PolicyFindingKind.REVIEW),
    MISSING_FRAME_ANCESTORS("CSPP006", PolicyFindingKind.REVIEW),
    POSSIBLE_DIRECTIVE_TYPO("CSPP007", PolicyFindingKind.REVIEW),
    POSSIBLE_UNQUOTED_SOURCE("CSPP008", PolicyFindingKind.REVIEW)
}

internal data class PolicyFinding(
    val rule: PolicyRule,
    val directive: String,
    val range: IntRange? = null,
    val kind: PolicyFindingKind = rule.kind
)

/** Review one configured header value, independently from any resource verdict. */
internal object PolicyDiagnostics {
    private val sourceLists = setOf(
        "base-uri", "child-src", "connect-src", "default-src", "font-src",
        "form-action", "frame-ancestors", "frame-src", "img-src", "manifest-src", "media-src",
        "object-src", "script-src", "script-src-attr", "script-src-elem", "style-src",
        "style-src-attr", "style-src-elem", "worker-src"
    )
    private val knownDirectives = sourceLists + setOf(
        "report-to", "report-uri", "require-trusted-types-for", "sandbox", "trusted-types", "upgrade-insecure-requests"
    )
    private val unquotedKeywords = setOf(
        "self", "none", "unsafe-inline", "unsafe-eval", "strict-dynamic", "unsafe-hashes", "report-sample",
        "wasm-unsafe-eval", "inline-speculation-rules", "trusted-types-eval", "unsafe-allow-redirects",
        "report-sha256", "report-sha384", "report-sha512", "unsafe-webtransport-hashes"
    )
    private val possibleNonceOrHash = Regex("^'(?:nonce|sha256|sha384|sha512)-.*", RegexOption.IGNORE_CASE)

    fun inspect(policy: Policy): List<PolicyFinding> = buildList {
        val evalName = policy.effective(ResourceKind.EVAL)?.name
        val inlineNames = listOf(ResourceKind.SCRIPT_ELEMENT, ResourceKind.SCRIPT_ATTRIBUTE)
            .mapNotNull { policy.effective(it)?.name }.toSet()
        val seen = mutableSetOf<String>()
        for ((name, range, sourceRanges) in policy.locations) {
            if (name !in knownDirectives) {
                val suggestion = knownDirectives.singleOrNull { isOneEditAway(name, it) }
                if (suggestion != null) add(PolicyFinding(PolicyRule.POSSIBLE_DIRECTIVE_TYPO, suggestion, range))
                continue
            }
            if (!seen.add(name)) {
                add(PolicyFinding(PolicyRule.DUPLICATE, name, range))
                continue
            }
            val directive = policy.directives.getValue(name)
            if (name in sourceLists) {
                for ((index, source) in directive.sources.withIndex()) {
                    if (isPossiblyUnquoted(source)) {
                        add(PolicyFinding(PolicyRule.POSSIBLE_UNQUOTED_SOURCE, name, sourceRanges[index]))
                    }
                }
            }
            if (name in sourceLists && directive.has("'none'") &&
                directive.sources.any { !it.equals("'none'", true) }) {
                add(PolicyFinding(PolicyRule.MIXED_NONE, name, range))
            }
            if (name == evalName && directive.has("'unsafe-eval'")) {
                add(PolicyFinding(PolicyRule.UNSAFE_EVAL, name, range))
            }
            if (name in inlineNames && directive.has("'unsafe-inline'") && !directive.has("'strict-dynamic'") &&
                directive.sources.none { nonceSourcePattern.matches(it) || hashSourcePattern.matches(it) }) {
                val kind = if (directive.sources.any(possibleNonceOrHash::matches))
                    PolicyFindingKind.UNKNOWN else PolicyFindingKind.REVIEW
                add(PolicyFinding(PolicyRule.UNSAFE_INLINE, name, range, kind))
            }
        }
        if ("base-uri" !in policy.directives) add(PolicyFinding(PolicyRule.MISSING_BASE_URI, "base-uri"))
        if ("frame-ancestors" !in policy.directives) add(PolicyFinding(PolicyRule.MISSING_FRAME_ANCESTORS, "frame-ancestors"))
    }

    private fun isPossiblyUnquoted(source: String): Boolean {
        if (source.startsWith('\'') || source.endsWith('\'')) return false
        if (source.lowercase(Locale.ROOT) in unquotedKeywords) return true
        val quoted = "'$source'"
        return nonceSourcePattern.matches(quoted) || hashSourcePattern.matches(quoted)
    }

    private fun isOneEditAway(name: String, known: String): Boolean {
        if (kotlin.math.abs(name.length - known.length) > 1) return false
        val (shorter, longer) = if (name.length <= known.length) name to known else known to name
        val first = shorter.commonPrefixWith(longer).length
        if (shorter.length < longer.length) return shorter.substring(first) == longer.substring(first + 1)
        if (first == shorter.length) return false
        if (shorter.substring(first + 1) == longer.substring(first + 1)) return true
        return first + 1 < shorter.length && shorter[first] == longer[first + 1] &&
            shorter[first + 1] == longer[first] && shorter.substring(first + 2) == longer.substring(first + 2)
    }
}
