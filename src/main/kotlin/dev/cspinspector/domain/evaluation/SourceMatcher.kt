package dev.cspinspector.domain.evaluation

import dev.cspinspector.domain.policy.Policy
import dev.cspinspector.domain.policy.SourceExpression
import dev.cspinspector.domain.policy.SourceKeyword
import dev.cspinspector.domain.policy.SourcePort
import java.net.URI
import java.net.URLDecoder
import java.util.Locale

internal class SourceMatcher(private val policy: Policy, private val origin: URI?) {
    private val ipv4Number = Regex("(?:[0-9]+|0x[0-9a-f]*)", RegexOption.IGNORE_CASE)
    private val ambiguousPathEscape = Regex("%(?:2f|5c|[89a-f][0-9a-f])", RegexOption.IGNORE_CASE)

    fun isSupportedConnection(url: URI): Boolean {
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

    fun match(source: SourceExpression, url: URI, raw: URI, connection: Boolean): Verdict {
        val scheme = url.scheme?.lowercase(Locale.ROOT) ?: return Verdict.UNKNOWN
        return when (source) {
            SourceExpression.Wildcard -> when {
                scheme == "http" || scheme == "https" || scheme.equals(origin?.scheme, true) -> Verdict.ALLOWED
                scheme == "data" && origin != null -> Verdict.BLOCKED
                else -> Verdict.UNKNOWN
            }
            is SourceExpression.Keyword -> when (source.value) {
                SourceKeyword.SELF -> matchSelf(url, scheme, connection)
                SourceKeyword.NONE, SourceKeyword.UNSAFE_INLINE, SourceKeyword.UNSAFE_EVAL,
                SourceKeyword.WASM_UNSAFE_EVAL, SourceKeyword.UNSAFE_HASHES, SourceKeyword.REPORT_SAMPLE,
                SourceKeyword.STRICT_DYNAMIC, SourceKeyword.INLINE_SPECULATION_RULES -> Verdict.BLOCKED
                else -> Verdict.UNKNOWN
            }
            is SourceExpression.Nonce, is SourceExpression.Hash -> Verdict.BLOCKED
            is SourceExpression.Scheme -> matchScheme(source.name, scheme)
            is SourceExpression.Host -> matchHost(source, url, raw, scheme, connection)
            SourceExpression.Unsupported -> Verdict.UNKNOWN
        }
    }

    private fun matchSelf(url: URI, scheme: String, connection: Boolean): Verdict {
        val base = origin ?: return Verdict.UNKNOWN
        if (base.host == null || url.host == null) return Verdict.BLOCKED
        if (connection && !isSupportedConnectionHost(base.host)) return Verdict.UNKNOWN
        if (!base.host.equals(url.host, true)) return Verdict.BLOCKED
        if (base.scheme.equals(scheme, true) && port(base) == port(url)) return Verdict.ALLOWED
        // Upgrade/WebSocket and nonstandard-port cases are deliberately conservative.
        return Verdict.UNKNOWN
    }

    private fun matchScheme(expected: String, actual: String): Verdict = when {
        expected == actual || expected == "http" && actual == "https" || expected == "ws" && actual == "wss" ->
            Verdict.ALLOWED
        expected == "ws" || expected == "wss" -> Verdict.UNKNOWN
        else -> Verdict.BLOCKED
    }

    private fun matchHost(source: SourceExpression.Host, url: URI, raw: URI, scheme: String, connection: Boolean): Verdict {
        val sourceHost = source.name
        val path = source.path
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
        val expectedScheme = source.scheme ?: origin?.scheme ?: return Verdict.UNKNOWN
        if (!expectedScheme.equals(scheme, true)) {
            if (expectedScheme.equals("http", true) && scheme == "https") return Verdict.UNKNOWN
            return Verdict.BLOCKED
        }
        val expectedPort = when (val sourcePort = source.port) {
            SourcePort.Default -> defaultPort(scheme)
            SourcePort.Any -> port(url)
            is SourcePort.Exact -> sourcePort.number
            SourcePort.Unsupported -> return Verdict.UNKNOWN
        }
        if (port(url) != expectedPort) return Verdict.BLOCKED
        if (path.isEmpty() || path == "/") return Verdict.ALLOWED
        // An origin supplies the host but not the document directory.
        if (!raw.isAbsolute && raw.rawAuthority == null && !raw.rawPath.startsWith('/')) return Verdict.UNKNOWN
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
}
