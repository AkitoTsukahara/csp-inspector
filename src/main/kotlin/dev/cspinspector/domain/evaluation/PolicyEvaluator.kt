package dev.cspinspector.domain.evaluation

import dev.cspinspector.domain.policy.Directive
import dev.cspinspector.domain.evaluation.EvaluationReason.*
import dev.cspinspector.domain.policy.Policy
import dev.cspinspector.domain.policy.SourceExpression
import dev.cspinspector.domain.policy.SourceKeyword
import java.net.URI
import java.security.MessageDigest
import java.util.Base64
import java.util.Locale

/**
 * Conservative CSP3 subset. An unsupported possibility is UNKNOWN, not BLOCKED.
 * No network, no IDE APIs, no claim to emulate a browser.
 */
class PolicyEvaluator(private val policy: Policy, private val origin: URI? = null) {
    private val sources = SourceMatcher(policy, origin)

    private fun result(d: Directive?, v: Verdict, reason: EvaluationReason) = Decision(v, d?.name, reason)
    private fun unknown(d: Directive, reason: UnknownReason) =
        Decision(Verdict.UNKNOWN, d.name, reason)
    private fun unrestricted() = result(null, Verdict.ALLOWED, NO_DIRECTIVE)
    fun evaluateInline(resource: InlineResource): Decision {
        val directive = policy.effective(resource.kind) ?: return unrestricted()
        val nonces = directive.nonces
        val hashes = directive.hashes
        if (resource.kind == ResourceKind.EVAL) {
            if (directive.has(SourceKeyword.UNSAFE_EVAL))
                return result(directive, Verdict.ALLOWED, STRING_EVALUATION_ALLOWED)
            if (resource.dynamic) return unknown(directive, UnknownReason.STRING_EVALUATION)
            if (directive.has(SourceKeyword.TRUSTED_TYPES_EVAL) && policy.directives["require-trusted-types-for"]?.has(SourceKeyword.SCRIPT) == true)
                return unknown(directive, UnknownReason.TRUSTED_TYPES)
            return result(directive, Verdict.BLOCKED, STRING_EVALUATION_BLOCKED)
        }
        val strictDynamic = resource.kind.isScript && directive.has(SourceKeyword.STRICT_DYNAMIC)
        // Nonces never authorize style attributes, inline handlers, or javascript: URLs.
        if (!resource.kind.isAttribute && nonces.isNotEmpty() && resource.nonce in nonces)
            return result(directive, Verdict.ALLOWED, INLINE_NONCE)
        val hashesApplicable = !resource.kind.isAttribute || directive.has(SourceKeyword.UNSAFE_HASHES)
        if (hashesApplicable && hashes.isNotEmpty() && resource.text != null && !resource.dynamic &&
            hashes.any { matchesHash(it, resource.text) })
            return result(directive, Verdict.ALLOWED, INLINE_HASH)
        // CSP3 ignores unsafe-inline when nonce/hash sources or strict-dynamic are present.
        if (directive.has(SourceKeyword.UNSAFE_INLINE) && nonces.isEmpty() && hashes.isEmpty() && !strictDynamic)
            return result(directive, Verdict.ALLOWED, UNSAFE_INLINE)
        if (!resource.kind.isAttribute && resource.hasNonce && (resource.nonce == null || resource.dynamic) && nonces.isNotEmpty())
            return unknown(directive, UnknownReason.NONCE)
        if (hashesApplicable && hashes.isNotEmpty() && (resource.text == null || resource.dynamic))
            return unknown(directive, UnknownReason.HASH)
        if (resource.dynamic)
            return unknown(directive, UnknownReason.RENDERED_MARKUP)
        if (strictDynamic)
            return unknown(directive, UnknownReason.STRICT_DYNAMIC)
        if (directive.has(SourceKeyword.REPORT_SAMPLE) && resource.text == null && directive.sources.size == 1)
            return result(directive, Verdict.BLOCKED, NO_INLINE_SOURCE)
        return result(directive, Verdict.BLOCKED, INLINE_BLOCKED)
    }

    fun evaluateExternal(resource: ExternalResource): Decision {
        val directive = policy.effective(resource.kind) ?: return unrestricted()
        if (resource.dynamic)
            return unknown(directive, if (resource.kind == ResourceKind.CONNECT) UnknownReason.FETCH_URL else UnknownReason.DYNAMIC_URL)
        val scriptElement = resource.kind == ResourceKind.SCRIPT_ELEMENT
        val strictDynamic = scriptElement && directive.has(SourceKeyword.STRICT_DYNAMIC)
        val nonces = directive.nonces
        val styleElement = resource.kind == ResourceKind.STYLE_ELEMENT
        if ((scriptElement || styleElement) && resource.nonce in nonces)
            return result(directive, Verdict.ALLOWED, if (scriptElement) SCRIPT_NONCE else STYLE_NONCE)
        if ((scriptElement || styleElement) && resource.hasNonce && nonces.isNotEmpty() &&
            (resource.nonce == null || scriptElement && (!strictDynamic || !resource.parserInsertedClassic)))
            return unknown(directive, UnknownReason.NONCE)
        if (resource.hasIntegrity && directive.hashes.isNotEmpty() && scriptElement)
            return unknown(directive, UnknownReason.INTEGRITY)
        if (strictDynamic && !resource.parserInsertedClassic)
            return unknown(directive, UnknownReason.STRICT_DYNAMIC)

        val connection = resource.kind == ResourceKind.CONNECT
        val text = if (connection) resource.url.trim { it <= ' ' } else resource.url.trim()
        val raw = runCatching { URI(text) }.getOrNull()
            ?: return unknown(directive, UnknownReason.BROWSER_URL)
        if (connection && !sources.isSupportedConnection(raw))
            return unknown(directive, UnknownReason.FETCH_URL)
        if (!raw.isAbsolute && resource.baseMayDiffer) return unknown(directive, UnknownReason.DOCUMENT_BASE)
        if (strictDynamic) {
            // CSP3 checks nonce and integrity first, then rejects a parser-inserted request.
            // Host and scheme sources cannot authorize this request, even without a configured origin.
            if (text.isEmpty() || text.startsWith("///") || '\\' in text ||
                (raw.isAbsolute && (raw.scheme.lowercase(Locale.ROOT) !in setOf("http", "https") || raw.host == null)) ||
                (raw.rawAuthority != null && (raw.host == null || raw.rawUserInfo != null || raw.port == 0 || raw.port > 65535)))
                return unknown(directive, UnknownReason.BROWSER_URL)
            return result(directive, Verdict.BLOCKED, PARSER_INSERTED_SCRIPT_BLOCKED)
        }
        if (!raw.isAbsolute && origin == null) return unknown(directive, UnknownReason.MISSING_ORIGIN)
        val url = if (raw.isAbsolute) raw else origin!!.resolve(raw)
        if (url.scheme.lowercase(Locale.ROOT) in setOf("http", "https", "ws", "wss") && url.host == null)
            return unknown(directive, UnknownReason.BROWSER_URL)
        if (url.scheme.equals("javascript", true))
            return unknown(directive, UnknownReason.JAVASCRIPT_URL)
        if (url.scheme.equals("blob", true) || url.scheme.equals("filesystem", true))
            return unknown(directive, UnknownReason.OBJECT_URL)
        val outcomes = directive.entries.map { sources.match(it.expression, url, raw, connection) }
        return when {
            Verdict.ALLOWED in outcomes -> result(directive, Verdict.ALLOWED, URL_ALLOWED)
            Verdict.UNKNOWN in outcomes -> {
                val needsOrigin = origin == null && outcomes.indices.all { index ->
                    outcomes[index] != Verdict.UNKNOWN ||
                        (directive.entries[index].expression as? SourceExpression.Keyword)?.value == SourceKeyword.SELF
                }
                unknown(directive, if (needsOrigin) UnknownReason.MISSING_ORIGIN else UnknownReason.SOURCE_EXPRESSION)
            }
            else -> result(directive, Verdict.BLOCKED, URL_BLOCKED)
        }
    }

    private fun matchesHash(hash: SourceExpression.Hash, text: String): Boolean {
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
        val actual = MessageDigest.getInstance(hash.algorithm).digest(normalized.toByteArray(Charsets.UTF_8))
        val expected = runCatching {
            Base64.getDecoder().decode(hash.encodedDigest.replace('-', '+').replace('_', '/'))
        }.getOrNull() ?: return false
        return MessageDigest.isEqual(actual, expected)
    }
}
