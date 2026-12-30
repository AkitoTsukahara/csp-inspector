package dev.cspinspector.domain.policy

import dev.cspinspector.domain.evaluation.ResourceKind

class Directive internal constructor(val name: String, internal val entries: List<SourceEntry>) {
    val sources: List<String> = entries.map(SourceEntry::text)
    internal val nonces = entries.mapNotNull { (it.expression as? SourceExpression.Nonce)?.value }
    internal val hashes = entries.mapNotNull { it.expression as? SourceExpression.Hash }

    internal fun has(keyword: SourceKeyword): Boolean =
        entries.any { (it.expression as? SourceExpression.Keyword)?.value == keyword }
}

internal data class DirectiveLocation(val name: String, val nameRange: IntRange, val sourceRanges: List<IntRange>)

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
