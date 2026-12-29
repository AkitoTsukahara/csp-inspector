package dev.cspinspector.core

import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Base64
import java.util.Locale

enum class Verdict { ALLOWED, BLOCKED, UNKNOWN }

enum class ResourceKind(val fallback: List<String>) {
    SCRIPT_ELEMENT(listOf("script-src-elem", "script-src", "default-src")),
    SCRIPT_ATTRIBUTE(listOf("script-src-attr", "script-src", "default-src")),
    STYLE_ELEMENT(listOf("style-src-elem", "style-src", "default-src")),
    STYLE_ATTRIBUTE(listOf("style-src-attr", "style-src", "default-src")),
    JAVASCRIPT_URL(listOf("script-src-elem", "script-src", "default-src")),
    EVAL(listOf("script-src", "default-src")),
    IMAGE(listOf("img-src", "default-src")),
    FRAME(listOf("frame-src", "child-src", "default-src")),
    CONNECT(listOf("connect-src", "default-src"));

    val isAttribute: Boolean
        get() = this == SCRIPT_ATTRIBUTE || this == STYLE_ATTRIBUTE || this == JAVASCRIPT_URL
    val isScript: Boolean
        get() = this == SCRIPT_ELEMENT || this == SCRIPT_ATTRIBUTE || this == JAVASCRIPT_URL || this == EVAL
}

data class Decision(val verdict: Verdict, val directive: String?, val reason: String, val unknownReason: UnknownReason? = null)
data class Directive(val name: String, val sources: List<String>)

internal data class DirectiveLocation(val name: String, val nameRange: IntRange, val sourceRanges: List<IntRange>)

internal val nonceSourcePattern = Regex("^'nonce-([A-Za-z0-9+/_-]+={0,2})'$", RegexOption.IGNORE_CASE)
internal val hashSourcePattern = Regex("^'(sha256|sha384|sha512)-([A-Za-z0-9+/_-]+={0,2})'$", RegexOption.IGNORE_CASE)
internal fun Directive.has(keyword: String): Boolean = sources.any { it.equals(keyword, ignoreCase = true) }

/** Single serialized CSP policy. First occurrence of a directive wins. */
class Policy private constructor(
    val directives: Map<String, Directive>,
    internal val locations: List<DirectiveLocation>
) {
    fun effective(kind: ResourceKind): Directive? =
        kind.fallback.firstNotNullOfOrNull { directives[it] }

    companion object {
        private val directiveName = Regex("[A-Za-z][A-Za-z0-9-]*")
        private val token = Regex("[^ \\t\\n\\r\\u000C]+")
        fun parse(input: String): Policy {
            require(input.isNotBlank()) { "policy must not be empty" }
            require(',' !in input) { "Multiple policies (or commas in sources) are not supported" }
            require(input.none { it == '\u0000' }) { "Unexpected NUL in policy" }
            val result = linkedMapOf<String, Directive>()
            val locations = mutableListOf<DirectiveLocation>()
            var offset = 0
            for (part in input.split(';')) {
                val first = part.indexOfFirst { !it.isWhitespace() }
                val start = offset + first
                offset += part.length + 1
                if (first == -1) continue
                val pieces = token.findAll(part.trim()).toList()
                val originalName = pieces.first().value
                require(directiveName.matches(originalName)) { "Invalid CSP directive name" }
                val name = originalName.lowercase(Locale.ROOT)
                val sources = pieces.drop(1)
                val sourceRanges = sources.map { start + it.range.first..start + it.range.last }
                locations.add(DirectiveLocation(name, start until start + originalName.length, sourceRanges))
                result.putIfAbsent(name, Directive(name, sources.map { it.value }))
            }
            require(result.isNotEmpty()) { "policy must contain a directive" }
            return Policy(result.toMap(), locations.toList())
        }
    }
}

data class InlineResource(
    val kind: ResourceKind,
    /** Exact rendered text only; null if not known. */
    val text: String? = null,
    /** Literal nonce only; null if absent or dynamically generated. */
    val nonce: String? = null,
    val hasNonce: Boolean = nonce != null,
    val dynamic: Boolean = false
)

data class ExternalResource(
    val kind: ResourceKind,
    val url: String,
    val nonce: String? = null,
    val hasNonce: Boolean = nonce != null,
    val hasIntegrity: Boolean = false,
    val baseMayDiffer: Boolean = false,
    val dynamic: Boolean = false
)

/**
 * Conservative CSP3 subset. An unsupported possibility is UNKNOWN, not BLOCKED.
 * No network, no IDE APIs, no claim to emulate a browser.
 */
class PolicyEvaluator(private val policy: Policy, private val origin: URI? = null) {
    private val schemePattern = Regex("^[A-Za-z][A-Za-z0-9+.-]*:$")
    private val hostSource = Regex(
        "(?i:(https?://))?(\\*|(?:\\*\\.)?[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)*\\.?)" +
            "(?::([0-9]+|\\*))?(/(?!/)[A-Za-z0-9._~!$&'()*+=:@%/-]*)?"
    )
    private val ipv4Number = Regex("(?:[0-9]+|0x[0-9a-f]*)", RegexOption.IGNORE_CASE)
    private val ambiguousPathEscape = Regex("%(?:2f|5c|[89a-f][0-9a-f])", RegexOption.IGNORE_CASE)

    private fun result(d: Directive?, v: Verdict, reason: String) = Decision(v, d?.name, reason)
    private fun unknown(d: Directive, reason: UnknownReason) =
        Decision(Verdict.UNKNOWN, d.name, reason.label(DiagnosticLanguage.ENGLISH), reason)
    private fun unrestricted() = result(null, Verdict.ALLOWED, "No applicable fetch directive")
    private fun Directive.nonces() = sources.mapNotNull { nonceSourcePattern.matchEntire(it)?.groupValues?.get(1) }
    private fun Directive.hashes() = sources.mapNotNull { hashSourcePattern.matchEntire(it) }

    fun evaluateInline(resource: InlineResource): Decision {
        val directive = policy.effective(resource.kind) ?: return unrestricted()
        val nonces = directive.nonces()
        val hashes = directive.hashes()
        if (resource.kind == ResourceKind.EVAL) {
            if (directive.has("'unsafe-eval'"))
                return result(directive, Verdict.ALLOWED, "JavaScript string evaluation is allowed")
            if (resource.dynamic) return unknown(directive, UnknownReason.STRING_EVALUATION)
            if (directive.has("'trusted-types-eval'") && policy.directives["require-trusted-types-for"]?.has("'script'") == true)
                return unknown(directive, UnknownReason.TRUSTED_TYPES)
            return result(directive, Verdict.BLOCKED, "JavaScript string evaluation is not allowed")
        }
        val strictDynamic = resource.kind.isScript && directive.has("'strict-dynamic'")
        // Nonces never authorize style attributes, inline handlers, or javascript: URLs.
        if (!resource.kind.isAttribute && nonces.isNotEmpty() && resource.nonce in nonces)
            return result(directive, Verdict.ALLOWED, "Nonce matches the configured policy")
        val hashesApplicable = !resource.kind.isAttribute || directive.has("'unsafe-hashes'")
        if (hashesApplicable && hashes.isNotEmpty() && resource.text != null && !resource.dynamic &&
            hashes.any { matchesHash(it, resource.text) })
            return result(directive, Verdict.ALLOWED, "Hash matches the configured policy")
        // CSP3 ignores unsafe-inline when nonce/hash sources or strict-dynamic are present.
        if (directive.has("'unsafe-inline'") && nonces.isEmpty() && hashes.isEmpty() && !strictDynamic)
            return result(directive, Verdict.ALLOWED, "Inline execution/style is allowed by policy")
        if (!resource.kind.isAttribute && resource.hasNonce && (resource.nonce == null || resource.dynamic) && nonces.isNotEmpty())
            return unknown(directive, UnknownReason.NONCE)
        if (hashesApplicable && hashes.isNotEmpty() && (resource.text == null || resource.dynamic))
            return unknown(directive, UnknownReason.HASH)
        if (resource.dynamic)
            return unknown(directive, UnknownReason.RENDERED_MARKUP)
        if (strictDynamic)
            return unknown(directive, UnknownReason.STRICT_DYNAMIC)
        if (directive.has("'report-sample'") && resource.text == null && directive.sources.size == 1)
            return result(directive, Verdict.BLOCKED, "No inline source is authorized")
        return result(directive, Verdict.BLOCKED, "Inline execution/style is not authorized by the policy")
    }

    fun evaluateExternal(resource: ExternalResource): Decision {
        val directive = policy.effective(resource.kind) ?: return unrestricted()
        if (resource.dynamic)
            return unknown(directive, if (resource.kind == ResourceKind.CONNECT) UnknownReason.FETCH_URL else UnknownReason.DYNAMIC_URL)
        val nonces = directive.nonces()
        if (resource.kind == ResourceKind.SCRIPT_ELEMENT && resource.nonce in nonces)
            return result(directive, Verdict.ALLOWED, "Script nonce matches the configured policy")
        if (resource.hasNonce && nonces.isNotEmpty())
            return unknown(directive, UnknownReason.NONCE)
        if (resource.kind == ResourceKind.SCRIPT_ELEMENT && directive.has("'strict-dynamic'"))
            return unknown(directive, UnknownReason.STRICT_DYNAMIC)
        if (resource.hasIntegrity && directive.hashes().isNotEmpty() && resource.kind == ResourceKind.SCRIPT_ELEMENT)
            return unknown(directive, UnknownReason.INTEGRITY)

        val connection = resource.kind == ResourceKind.CONNECT
        val text = if (connection) resource.url.trim { it <= ' ' } else resource.url.trim()
        val raw = runCatching { URI(text) }.getOrNull()
            ?: return unknown(directive, UnknownReason.BROWSER_URL)
        if (connection && !isSupportedConnection(raw))
            return unknown(directive, UnknownReason.FETCH_URL)
        if (!raw.isAbsolute && resource.baseMayDiffer) return unknown(directive, UnknownReason.DOCUMENT_BASE)
        if (!raw.isAbsolute && origin == null) return unknown(directive, UnknownReason.MISSING_ORIGIN)
        val url = if (raw.isAbsolute) raw else origin!!.resolve(raw)
        if (url.scheme.lowercase(Locale.ROOT) in setOf("http", "https", "ws", "wss") && url.host == null)
            return unknown(directive, UnknownReason.BROWSER_URL)
        if (url.scheme.equals("javascript", true))
            return unknown(directive, UnknownReason.JAVASCRIPT_URL)
        if (url.scheme.equals("blob", true) || url.scheme.equals("filesystem", true))
            return unknown(directive, UnknownReason.OBJECT_URL)
        val outcomes = directive.sources.map { matchSource(it, url, raw, connection) }
        return when {
            Verdict.ALLOWED in outcomes -> result(directive, Verdict.ALLOWED, "URL matches a source expression")
            Verdict.UNKNOWN in outcomes -> {
                val needsOrigin = origin == null && outcomes.indices.all { index ->
                    outcomes[index] != Verdict.UNKNOWN || directive.sources[index].equals("'self'", ignoreCase = true)
                }
                unknown(directive, if (needsOrigin) UnknownReason.MISSING_ORIGIN else UnknownReason.SOURCE_EXPRESSION)
            }
            else -> result(directive, Verdict.BLOCKED, "URL does not match the configured sources")
        }
    }

    private fun isSupportedConnection(url: URI): Boolean {
        val host = url.host ?: return false
        val scheme = url.scheme?.lowercase(Locale.ROOT)
        if (scheme !in setOf("http", "https") || url.rawUserInfo != null || url.port == 0 || url.port > 65535) return false
        if (scheme == "http" && "upgrade-insecure-requests" in policy.directives) return false
        return isSupportedConnectionHost(host)
    }

    private fun isSupportedConnectionHost(host: String): Boolean {
        // Browsers can normalize or reject these spellings differently from java.net.URI.
        if (':' in host || host.endsWith('.')) return false
        if (!ipv4Number.matches(host.substringAfterLast('.'))) return true
        val parts = host.split('.')
        return parts.size == 4 && parts.all { part ->
            val octet = part.toIntOrNull()
            octet != null && octet in 0..255 && part == octet.toString()
        }
    }

    private fun matchSource(source: String, url: URI, raw: URI, connection: Boolean): Verdict {
        val src = source.lowercase(Locale.ROOT)
        val scheme = url.scheme?.lowercase(Locale.ROOT) ?: return Verdict.UNKNOWN
        if (src == "'self'") {
            val base = origin ?: return Verdict.UNKNOWN
            if (base.host == null || url.host == null) return Verdict.BLOCKED
            if (connection && !isSupportedConnectionHost(base.host)) return Verdict.UNKNOWN
            if (!base.host.equals(url.host, true)) return Verdict.BLOCKED
            if (base.scheme.equals(scheme, true) && port(base) == port(url)) return Verdict.ALLOWED
            // Upgrade/WebSocket and nonstandard-port cases are deliberately conservative.
            return Verdict.UNKNOWN
        }
        if (src == "*") return when {
            scheme == "http" || scheme == "https" || scheme.equals(origin?.scheme, true) -> Verdict.ALLOWED
            scheme == "data" && origin != null -> Verdict.BLOCKED
            else -> Verdict.UNKNOWN
        }
        if (src in setOf("'none'", "'unsafe-inline'", "'unsafe-eval'", "'wasm-unsafe-eval'",
                "'unsafe-hashes'", "'report-sample'", "'strict-dynamic'", "'inline-speculation-rules'") ||
            nonceSourcePattern.matches(source) || hashSourcePattern.matches(source)) return Verdict.BLOCKED
        if (schemePattern.matches(source)) {
            val expected = src.dropLast(1)
            return if (expected == scheme || expected == "http" && scheme == "https" ||
                expected == "ws" && scheme == "wss") Verdict.ALLOWED
            else if (expected == "ws" || expected == "wss") Verdict.UNKNOWN else Verdict.BLOCKED
        }
        val (schemePrefix, sourceHost, portText, path) = hostSource.matchEntire(source)?.destructured
            ?: return Verdict.UNKNOWN
        if ('%' in path && runCatching { URI(path) }.isFailure) return Verdict.UNKNOWN
        val urlHost = url.host ?: return Verdict.BLOCKED
        if (sourceHost.startsWith('*') && urlHost.endsWith('.')) return Verdict.UNKNOWN
        val hostMatches = when {
            sourceHost == "*" -> true
            sourceHost.startsWith("*.") -> urlHost.endsWith(sourceHost.substring(1), ignoreCase = true)
            else -> sourceHost.equals(urlHost, ignoreCase = true)
        }
        if (!hostMatches) return Verdict.BLOCKED
        if (scheme == "http" && "upgrade-insecure-requests" in policy.directives) return Verdict.UNKNOWN
        // Literal IP host sources have changed across CSP versions and browser implementations.
        if (sourceHost.startsWith('*') && (!isSupportedConnectionHost(urlHost) ||
                ipv4Number.matches(urlHost.substringAfterLast('.')))) return Verdict.UNKNOWN
        if (connection && ipv4Number.matches(sourceHost.substringAfterLast('.'))) return Verdict.UNKNOWN
        val expectedScheme = schemePrefix.removeSuffix("://").ifEmpty { origin?.scheme ?: return Verdict.UNKNOWN }
        if (!expectedScheme.equals(scheme, true)) {
            if (expectedScheme.equals("http", true) && scheme == "https") return Verdict.UNKNOWN
            return Verdict.BLOCKED
        }
        if (portText != "*") {
            val expectedPort = if (portText.isEmpty()) defaultPort(scheme) else portText.toIntOrNull() ?: return Verdict.UNKNOWN
            if (port(url) != expectedPort) return Verdict.BLOCKED
        }
        if (path.isEmpty() || path == "/") return Verdict.ALLOWED
        return matchPath(path, url.rawPath, raw)
    }

    private fun matchPath(sourcePath: String, urlPath: String, raw: URI): Verdict {
        val rawPath = raw.rawPath.orEmpty()
        // Browser normalization and decoding can differ around dot segments, encoded separators, and non-ASCII bytes.
        if (ambiguousPathEscape.containsMatchIn(sourcePath) || ambiguousPathEscape.containsMatchIn(urlPath) ||
            rawPath.any { it > '\u007f' } || !raw.isAbsolute && "//" in rawPath ||
            rawPath.split('/').any { decodePathSegment(it) in setOf(".", "..") }) return Verdict.UNKNOWN

        val expected = sourcePath.split('/')
        val actual = urlPath.ifEmpty { "/" }.split('/')
        val isPrefix = sourcePath.endsWith('/')
        if (expected.size > actual.size || !isPrefix && expected.size != actual.size) return Verdict.BLOCKED
        val comparedSegments = if (isPrefix) expected.dropLast(1) else expected
        return if (comparedSegments.indices.all { decodePathSegment(comparedSegments[it]) == decodePathSegment(actual[it]) })
            Verdict.ALLOWED else Verdict.BLOCKED
    }

    // Compare decoded bytes per segment while preserving literal plus signs.
    private fun decodePathSegment(segment: String): String =
        URLDecoder.decode(segment.replace("+", "%2B"), Charsets.ISO_8859_1)

    private fun port(uri: URI): Int = if (uri.port != -1) uri.port else defaultPort(uri.scheme)
    private fun defaultPort(scheme: String?): Int = when (scheme?.lowercase(Locale.ROOT)) {
        "http", "ws" -> 80
        "https", "wss" -> 443
        else -> -1
    }

    private fun matchesHash(match: MatchResult, text: String): Boolean {
        val algorithm = match.groupValues[1].uppercase(Locale.ROOT).replace("SHA", "SHA-")
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
        val actual = MessageDigest.getInstance(algorithm).digest(normalized.toByteArray(Charsets.UTF_8))
        val expected = runCatching {
            Base64.getDecoder().decode(match.groupValues[2].replace('-', '+').replace('_', '/'))
        }.getOrNull() ?: return false
        return MessageDigest.isEqual(actual, expected)
    }
}
