package dev.cspinspector.core

import dev.cspinspector.domain.evaluation.EvaluationReason
import dev.cspinspector.domain.evaluation.InlineResource
import dev.cspinspector.domain.evaluation.PolicyEvaluator
import dev.cspinspector.domain.evaluation.ResourceKind
import dev.cspinspector.domain.evaluation.ReasonCode
import dev.cspinspector.domain.evaluation.UnknownReason
import dev.cspinspector.domain.policy.Policy
import dev.cspinspector.domain.review.PolicyDiagnostics
import java.nio.file.Files
import java.nio.file.Path
import org.junit.Assert.assertEquals
import org.junit.Test

class PolicyParityTest {
    @Test fun stringCompilationMatchesSharedContract() {
        val rows = Files.readAllLines(Path.of("fixtures/core/string-compilation.tsv")).drop(1)
        for (row in rows) {
            val fields = row.split('\t')
            assertEquals("Fixture columns", 6, fields.size)
            val (name, policy, dynamic, directive, verdict) = fields
            val result = PolicyEvaluator(Policy.parse(policy))
                .evaluateInline(InlineResource(ResourceKind.EVAL, dynamic = dynamic.toBooleanStrict()))
            assertEquals(name, directive, result.directive ?: "-")
            assertEquals(name, verdict, result.verdict.name)
            assertEquals(name, fields.last(), result.reason.stableName())
        }
    }

    @Test fun policyReviewMatchesSharedContract() {
        val rows = Files.readAllLines(Path.of("fixtures/core/policy-review.tsv")).drop(1)
        for (row in rows) {
            val fields = row.split('	')
            assertEquals("Fixture columns", 3, fields.size)
            val (name, policy, expected) = fields
            val actual = PolicyDiagnostics.inspect(Policy.parse(policy)).joinToString(",") {
                "${it.rule.id}:${it.kind.name}:${it.directive}"
            }
            assertEquals(name, expected, actual.ifEmpty { "-" })
        }
    }

    @Test fun inlineMatchesSharedContract() {
        val rows = Files.readAllLines(Path.of("fixtures/core/inline.tsv")).drop(1)
        for (row in rows) {
            val fields = row.split('\t')
            assertEquals("Fixture columns", 10, fields.size)
            val (name, policy, kind, text, nonce) = fields
            val (hasNonce, dynamic, directive, verdict, reason) = fields.drop(5)
            val resource = InlineResource(
                kind = ResourceKind.valueOf(kind),
                text = text.takeUnless { it == "-" },
                nonce = nonce.takeUnless { it == "-" },
                hasNonce = hasNonce.toBooleanStrict(),
                dynamic = dynamic.toBooleanStrict()
            )
            val result = PolicyEvaluator(Policy.parse(policy)).evaluateInline(resource)
            assertEquals(name, directive, result.directive ?: "-")
            assertEquals(name, verdict, result.verdict.name)
            assertEquals(name, reason, result.reason.stableName())
        }
    }

    private fun ReasonCode.stableName(): String = when (this) {
        is EvaluationReason -> name
        is UnknownReason -> name
    }
}
