package dev.cspinspector.core

import dev.cspinspector.application.finding.classifyFinding
import dev.cspinspector.domain.evaluation.Decision
import dev.cspinspector.domain.evaluation.EvaluationReason
import dev.cspinspector.domain.evaluation.UnknownReason
import dev.cspinspector.domain.evaluation.Verdict
import dev.cspinspector.domain.rule.CspRule
import java.nio.file.Files
import java.nio.file.Path
import org.junit.Assert.assertEquals
import org.junit.Test

class FindingContractParityTest {
    @Test fun rulesMatchTheSharedIdRegistry() {
        val expected = Files.readAllLines(Path.of("fixtures/core/rule-ids.tsv")).drop(1)
        val actual = CspRule.entries.map { "${it.name}\t${it.id}" }
        assertEquals(expected, actual)
    }

    @Test fun classificationsMatchSharedContract() {
        val rows = Files.readAllLines(Path.of("fixtures/core/finding-disposition.tsv")).drop(1)
        for (row in rows) {
            val (verdict, adoption, reportUnknown, kind, hidden) = row.split('\t')
            val decision = when (Verdict.valueOf(verdict)) {
                Verdict.ALLOWED -> Decision(Verdict.ALLOWED, null, EvaluationReason.NO_DIRECTIVE)
                Verdict.BLOCKED -> Decision(Verdict.BLOCKED, "script-src", EvaluationReason.INLINE_BLOCKED)
                Verdict.UNKNOWN -> Decision(Verdict.UNKNOWN, "script-src", UnknownReason.RENDERED_MARKUP)
            }
            val result = classifyFinding(
                CspRule.INLINE_SCRIPT, 0, decision, adoption.toBooleanStrict(), reportUnknown.toBooleanStrict()
            )
            assertEquals(row, kind, result?.kind?.name ?: "-")
            assertEquals(row, hidden.toBooleanStrict(), result?.hidden ?: false)
        }
    }
}
