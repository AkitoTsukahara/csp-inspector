package dev.cspinspector.adapter.report

import dev.cspinspector.adapter.i18n.message
import dev.cspinspector.application.config.ConfigProblem
import dev.cspinspector.application.config.INCLUDE_DEFAULT_EXCLUDED
import dev.cspinspector.application.i18n.DiagnosticLanguage
import dev.cspinspector.application.scan.IdeBuildRange
import dev.cspinspector.application.scan.ScanExclusions
import dev.cspinspector.application.scan.ScanFile
import dev.cspinspector.application.scan.ScanFileConditions
import dev.cspinspector.application.scan.ScanFileStatus
import dev.cspinspector.application.scan.ScanFinding
import dev.cspinspector.application.finding.FindingKind
import dev.cspinspector.application.scan.ScanResult
import dev.cspinspector.domain.evaluation.Decision
import dev.cspinspector.domain.evaluation.EvaluationReason
import dev.cspinspector.domain.evaluation.UnknownReason
import dev.cspinspector.domain.evaluation.Verdict
import dev.cspinspector.domain.policy.Policy
import dev.cspinspector.domain.review.PolicyDiagnostics
import dev.cspinspector.domain.rule.CspRule
import dev.cspinspector.ide.inspection.presentDiagnostic
import java.nio.file.Files
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CspOutputContractTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun diagnosticsInBothLanguages() {
        val blocked = Decision(Verdict.BLOCKED, "script-src", EvaluationReason.INLINE_BLOCKED)
        val unknown = Decision(Verdict.UNKNOWN, "script-src", UnknownReason.RENDERED_MARKUP)
        val review = PolicyDiagnostics.inspect(Policy.parse(
            "script-src 'unsafe-eval' 'unsafe-inline' self; script-src 'self'; stle-src 'self'; img-src 'none' https:"
        ))
        for (language in DiagnosticLanguage.entries) {
            val text = buildString {
                for (rule in CspRule.entries) {
                    val violation = requireNotNull(presentDiagnostic(rule, blocked, false, false, language, false))
                    val adoption = requireNotNull(presentDiagnostic(rule, blocked, true, false, language, false))
                    appendLine("${violation.emphasis} ${violation.message}")
                    appendLine("${adoption.emphasis} ${adoption.message}")
                }
                for (reason in UnknownReason.entries) {
                    val finding = requireNotNull(presentDiagnostic(CspRule.EXTERNAL_SCRIPT, unknown.copy(reason = reason),
                        false, true, language, false))
                    appendLine("${finding.emphasis} ${finding.message}")
                }
                for (finding in review) appendLine(finding.message(language))
                for (problem in ConfigProblem.entries) {
                    val field = when (problem) {
                        ConfigProblem.PROJECT_ROOT_ONLY -> INCLUDE_DEFAULT_EXCLUDED
                        ConfigProblem.EXCLUDE_ARRAY, ConfigProblem.EXCLUDE_STRING, ConfigProblem.INVALID_GLOB -> "exclude"
                        else -> "policy"
                    }
                    appendLine(problem.message(language, field))
                }
            }
            assertSnapshot("diagnostics-${language.name.lowercase()}.txt", text)
        }
    }

    @Test fun reportsInBothLanguages() {
        for (language in DiagnosticLanguage.entries) {
            val reason = UnknownReason.MISSING_ORIGIN
            val unknown = Decision(Verdict.UNKNOWN, "script-src", reason)
            val message = requireNotNull(presentDiagnostic(CspRule.EXTERNAL_SCRIPT, unknown, false, true, language, false)).message
            val result = ScanResult(".", setOf("js", "html"), "0.1.6-SNAPSHOT", language, Instant.EPOCH, listOf(
                ScanFile("a<&.html", ScanFileStatus.POLICY, "csp-inspector.json",
                    listOf(ScanFinding("CSP009", 2, 9, FindingKind.UNKNOWN, "script-src", message)),
                    hiddenUnknown = 2, conditions = ScanFileConditions(42, true), hiddenUnknownReasons = mapOf(reason to 2)),
                ScanFile("onboarding.html", ScanFileStatus.ADOPTION),
                ScanFile("excluded.html", ScanFileStatus.EXCLUDED),
                ScanFile("failed.js", ScanFileStatus.FAILED)
            ), ScanExclusions(0, "0123456789abcdef".repeat(4)), IdeBuildRange("261", "263.*"))
            for (format in ScanReportFormat.entries) {
                val name = "report-${language.name.lowercase()}.${format.extension}"
                val output = folder.root.toPath().resolve(name)
                CspScanReport.save(output, result, format)
                assertSnapshot(name, Files.readString(output))
            }
        }
    }

    private fun assertSnapshot(name: String, output: String) {
        val expected = requireNotNull(javaClass.getResource("/contracts/$name")) { "Missing snapshot $name" }
        assertEquals(name, expected.readText(Charsets.UTF_8), output)
    }
}
