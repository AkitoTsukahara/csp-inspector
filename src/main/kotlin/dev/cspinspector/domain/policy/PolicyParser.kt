package dev.cspinspector.domain.policy

import java.util.Locale

internal object PolicyParser {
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
            result.putIfAbsent(name, Directive(name, sources.map { SourceExpressionParser.parse(it.value) }))
        }
        require(result.isNotEmpty()) { "policy must contain a directive" }
        return Policy(result.toMap(), locations.toList())
    }
}
