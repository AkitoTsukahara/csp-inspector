package dev.cspinspector.core

import dev.cspinspector.domain.evaluation.EvaluationReason
import dev.cspinspector.domain.evaluation.ExternalResource
import dev.cspinspector.domain.evaluation.PolicyEvaluator
import dev.cspinspector.domain.evaluation.ResourceKind
import dev.cspinspector.domain.evaluation.UnknownReason
import dev.cspinspector.domain.policy.Policy
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import org.junit.Assert.assertEquals
import org.junit.Test

class ExternalPolicyParityTest {
    @Test fun externalMatchesSharedContract() {
        val rows = Files.readAllLines(Path.of("fixtures/core/external.tsv")).drop(1)
        for (row in rows) {
            val fields = row.split('\t')
            assertEquals("Fixture columns", 12, fields.size)
            val (name, policy, kind, origin, literal) = fields
            val (flags, nonce, directive, verdict, reason) = fields.drop(7)
            val resource = ExternalResource(
                kind = when (kind) {
                    "SCRIPT" -> ResourceKind.SCRIPT_ELEMENT
                    "STYLE" -> ResourceKind.STYLE_ELEMENT
                    else -> ResourceKind.valueOf(kind)
                },
                url = literal,
                nonce = nonce.takeUnless { it == "-" },
                hasNonce = "nonce" in flags.split(','),
                hasIntegrity = "integrity" in flags.split(','),
                baseMayDiffer = "base" in flags.split(','),
                dynamic = "dynamic" in flags.split(','),
                parserInsertedClassic = "parser" in flags.split(',')
            )
            val result = PolicyEvaluator(Policy.parse(policy), origin(origin)).evaluateExternal(resource)
            assertEquals(name, directive, result.directive ?: "-")
            assertEquals(name, verdict, result.verdict.name)
            assertEquals(name, reason, when (val actual = result.reason) {
                is EvaluationReason -> actual.name
                is UnknownReason -> actual.name
            })
        }
    }

    private fun origin(facts: String): URI? {
        if (facts == "-") return null
        val (scheme, host, port, path) = facts.split('|')
        return URI(scheme, null, host, port.toIntOrNull() ?: -1, path, null, null)
    }
}
