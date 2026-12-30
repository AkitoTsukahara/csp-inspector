package dev.cspinspector.core

import dev.cspinspector.domain.evaluation.EvaluationReason
import dev.cspinspector.domain.evaluation.InlineResource
import dev.cspinspector.domain.evaluation.PolicyEvaluator
import dev.cspinspector.domain.evaluation.ResourceKind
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
            val reason = when (val actual = result.reason) {
                is EvaluationReason -> actual.name
                is UnknownReason -> actual.name
            }
            assertEquals(name, fields.last(), reason)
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
}
