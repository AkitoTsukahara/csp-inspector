package dev.cspinspector.domain.policy

import java.net.URI
import java.util.Locale

internal data class SourceEntry(
    val text: String,
    val expression: SourceExpression,
    val possiblyUnquoted: Boolean,
    val looksLikeAuthorization: Boolean
)

internal sealed interface SourceExpression {
    data object Wildcard : SourceExpression
    data class Keyword(val value: SourceKeyword) : SourceExpression
    data class Nonce(val value: String) : SourceExpression
    data class Hash(val algorithm: String, val encodedDigest: String) : SourceExpression
    data class Scheme(val name: String) : SourceExpression
    data class Host(val scheme: String?, val name: String, val port: SourcePort, val path: String) : SourceExpression
    data object Unsupported : SourceExpression
}

internal enum class SourceKeyword(val text: String) {
    SELF("self"),
    NONE("none"),
    UNSAFE_INLINE("unsafe-inline"),
    UNSAFE_EVAL("unsafe-eval"),
    WASM_UNSAFE_EVAL("wasm-unsafe-eval"),
    UNSAFE_HASHES("unsafe-hashes"),
    REPORT_SAMPLE("report-sample"),
    STRICT_DYNAMIC("strict-dynamic"),
    INLINE_SPECULATION_RULES("inline-speculation-rules"),
    TRUSTED_TYPES_EVAL("trusted-types-eval"),
    UNSAFE_ALLOW_REDIRECTS("unsafe-allow-redirects"),
    REPORT_SHA256("report-sha256"),
    REPORT_SHA384("report-sha384"),
    REPORT_SHA512("report-sha512"),
    UNSAFE_WEBTRANSPORT_HASHES("unsafe-webtransport-hashes"),
    SCRIPT("script")
}

internal sealed interface SourcePort {
    data object Default : SourcePort
    data object Any : SourcePort
    data class Exact(val number: Int) : SourcePort
    data object Unsupported : SourcePort
}

internal object SourceExpressionParser {
    private val nonce = Regex("^'nonce-([A-Za-z0-9+/_-]+={0,2})'$", RegexOption.IGNORE_CASE)
    private val hash = Regex("^'(sha256|sha384|sha512)-([A-Za-z0-9+/_-]+={0,2})'$", RegexOption.IGNORE_CASE)
    private val authorizationPrefix = Regex("^'(?:nonce|sha256|sha384|sha512)-.*", RegexOption.IGNORE_CASE)
    private val scheme = Regex("^[A-Za-z][A-Za-z0-9+.-]*:$")
    private val host = Regex(
        "(?i:(https?://))?(\\*|(?:\\*\\.)?[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)*\\.?)" +
            "(?::([0-9]+|\\*))?(/(?!/)[A-Za-z0-9._~!$&'()*+=:@%/-]*)?"
    )
    private val keywords = SourceKeyword.entries.associateBy(SourceKeyword::text)

    fun parse(text: String): SourceEntry {
        val normalized = text.lowercase(Locale.ROOT)
        val possiblyUnquoted = if (text.startsWith('\'') || text.endsWith('\'')) {
            false
        } else {
            val quoted = "'$text'"
            normalized in keywords && normalized != SourceKeyword.SCRIPT.text ||
                nonce.matches(quoted) || hash.matches(quoted)
        }
        return SourceEntry(text, parseExpression(text, normalized), possiblyUnquoted, authorizationPrefix.matches(text))
    }

    private fun parseExpression(text: String, normalized: String): SourceExpression {
        if (text == "*") return SourceExpression.Wildcard
        if (text.startsWith('\'') && text.endsWith('\'')) {
            keywords[normalized.removeSurrounding("'")]?.let { return SourceExpression.Keyword(it) }
            nonce.matchEntire(text)?.let { return SourceExpression.Nonce(it.groupValues[1]) }
            hash.matchEntire(text)?.let {
                val algorithm = it.groupValues[1].uppercase(Locale.ROOT).replace("SHA", "SHA-")
                return SourceExpression.Hash(algorithm, it.groupValues[2])
            }
        }
        if (scheme.matches(text)) return SourceExpression.Scheme(normalized.dropLast(1))
        val (prefix, name, port, path) = host.matchEntire(text)?.destructured ?: return SourceExpression.Unsupported
        if ('%' in path && runCatching { URI(path) }.isFailure) return SourceExpression.Unsupported
        val sourcePort = when (port) {
            "" -> SourcePort.Default
            "*" -> SourcePort.Any
            else -> port.toIntOrNull()?.let { SourcePort.Exact(it) } ?: SourcePort.Unsupported
        }
        return SourceExpression.Host(prefix.removeSuffix("://").ifEmpty { null }, name, sourcePort, path)
    }
}
