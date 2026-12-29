package dev.cspinspector.domain.policy

import dev.cspinspector.domain.evaluation.ResourceKind

data class Directive(val name: String, val sources: List<String>)

internal data class DirectiveLocation(val name: String, val nameRange: IntRange, val sourceRanges: List<IntRange>)

internal val nonceSourcePattern = Regex("^'nonce-([A-Za-z0-9+/_-]+={0,2})'$", RegexOption.IGNORE_CASE)
internal val hashSourcePattern = Regex("^'(sha256|sha384|sha512)-([A-Za-z0-9+/_-]+={0,2})'$", RegexOption.IGNORE_CASE)
internal fun Directive.has(keyword: String): Boolean = sources.any { it.equals(keyword, ignoreCase = true) }

/** Single serialized CSP policy. First occurrence of a directive wins. */
class Policy internal constructor(
    val directives: Map<String, Directive>,
    internal val locations: List<DirectiveLocation>
) {
    fun effective(kind: ResourceKind): Directive? =
        kind.fallback.firstNotNullOfOrNull { directives[it] }


    companion object {
        fun parse(input: String): Policy = PolicyParser.parse(input)
    }
}
