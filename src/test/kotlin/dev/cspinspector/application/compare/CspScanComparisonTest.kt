package dev.cspinspector.application.compare

import dev.cspinspector.adapter.report.json.JsonReportWriter
import dev.cspinspector.adapter.report.json.CspPreviousReportReader
import dev.cspinspector.adapter.report.json.InvalidPreviousReport
import dev.cspinspector.application.i18n.DiagnosticLanguage
import dev.cspinspector.application.scan.ScanExclusions
import dev.cspinspector.application.scan.ScanFile
import dev.cspinspector.application.scan.ScanFileConditions
import dev.cspinspector.application.scan.ScanFileStatus
import dev.cspinspector.application.scan.ScanFinding
import dev.cspinspector.application.finding.FindingKind
import dev.cspinspector.application.scan.ScanResult
import java.io.StringReader
import java.io.StringWriter
import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class CspScanComparisonTest {
    @Test fun changingPositionsDoesNotPairDifferentOccurrencesOrCountThemAsResolved() {
        val previous = scan(checked("a.html", blocked(2), blocked(10), blocked(20)))
        val current = scan(checked("a.html", blocked(6), blocked(10), blocked(12, rule = "CSP001")),
            checked("new.html", blocked(1)))
        val result = CspScanComparison.compare(previous, current)
        assertEquals(2, result.entries.count { it.change == ScanChange.NEW })
        assertEquals(0, result.entries.count { it.change == ScanChange.RESOLVED || it.change == ScanChange.CONTINUED })
        val ambiguous = result.entries.filter { it.reason == IncompleteScan.AMBIGUOUS_MATCH }
        assertTrue(ambiguous.all { it.change == ScanChange.UNCONFIRMED })
        assertEquals(setOf(2 to null, 10 to 10, 20 to null, null to 6),
            ambiguous.map { it.previous?.line to it.current?.line }.toSet())
    }

    @Test fun changingCountsAtOverlappingPositionsIsAmbiguousInEitherDirection() {
        val previous = scan(checked("a.html", blocked(2), blocked(8)))
        val fewer = scan(checked("a.html", blocked(8)))
        for ((before, after) in listOf(previous to fewer, fewer to previous)) {
            val compared = CspScanComparison.compare(before, after)
            assertEquals(2, compared.entries.size)
            assertTrue(compared.entries.all {
                it.change == ScanChange.UNCONFIRMED && it.reason == IncompleteScan.AMBIGUOUS_MATCH
            })
        }
    }

    @Test fun identicalPositionsUseTheSameLocationsForLegacyReportsWithoutSourceIdentifiers() {
        val previous = CspPreviousReportReader.read(StringReader(json(scan(checked("a.html", blocked(8), blocked(2))))))
        val current = scan(checked("a.html", blocked(2), blocked(8)))
        val compared = CspScanComparison.compare(previous, current)
        assertEquals(listOf(2 to 2, 8 to 8), compared.entries.map { it.previous?.line to it.current?.line })
        assertTrue(compared.entries.all { it.change == ScanChange.CONTINUED && it.reason == null })
    }

    @Test fun losingCoverageDoesNotCountAsResolution() {
        val paths = listOf("excluded", "failed", "invalid", "unknown", "hidden", "missing", "allowed")
        val previous = scan(*paths.map { checked("$it.html", blocked(2)) }.toTypedArray())
        val current = scan(
            ScanFile("excluded.html", ScanFileStatus.EXCLUDED),
            ScanFile("failed.html", ScanFileStatus.FAILED),
            ScanFile("invalid.html", ScanFileStatus.INVALID_CONFIG),
            checked("unknown.html", blocked(3).copy(kind = FindingKind.UNKNOWN)),
            checked("hidden.html").copy(hiddenUnknown = 1),
            checked("allowed.html", blocked(3, rule = "CSP001").copy(kind = FindingKind.UNKNOWN))
        )
        val result = CspScanComparison.compare(previous, current)
        assertEquals("allowed.html", result.entries.single { it.change == ScanChange.RESOLVED }.path)
        val unconfirmed = result.entries.filter { it.change == ScanChange.UNCONFIRMED }
        assertEquals(mapOf(
            "excluded.html" to IncompleteScan.EXCLUDED, "failed.html" to IncompleteScan.FAILED,
            "invalid.html" to IncompleteScan.INVALID_CONFIG, "unknown.html" to IncompleteScan.UNKNOWN,
            "hidden.html" to IncompleteScan.UNKNOWN, "missing.html" to IncompleteScan.NOT_LISTED
        ), unconfirmed.associate { it.path to it.reason })
    }

    @Test fun changedScopesCannotTurnUninspectedFindingsIntoNewOrResolved() {
        val previous = scan(checked("one/old.html", blocked(2))).copy(scope = "one")
        val current = scan(checked("two/new.html", blocked(3))).copy(scope = "two")
        val result = CspScanComparison.compare(previous, current)
        assertEquals(2, result.entries.size)
        assertTrue(result.entries.all { it.change == ScanChange.UNCONFIRMED && it.reason == IncompleteScan.OUTSIDE_SCOPE })
        assertEquals(ScanConditionDifference(ConditionChange.SCOPE, previous = "one", current = "two"),
            result.conditions.single())
    }

    @Test fun comparesConditionsFromJsonEvenWhenCountsStayTheSame() {
        val oldFile = checked("a.html", blocked(1)).copy(conditions = ScanFileConditions(1_000, false))
        val newFile = checked("a.html", blocked(1)).copy(conditions = ScanFileConditions(2_000, true))
        val previous = scan(oldFile).copy(exclusions = ScanExclusions(1, "a".repeat(64)))
        val actual = CspPreviousReportReader.read(StringReader(json(previous)))
        assertEquals(previous, actual)
        val current = scan(newFile, checked("b.html", blocked(1)))
            .copy(extensions = setOf("html", "js"), version = "new", exclusions = ScanExclusions(1, "b".repeat(64)))
        val result = CspScanComparison.compare(actual, current)
        assertFalse(result.limitedConditions)
        assertEquals(setOf(ConditionChange.EXTENSIONS, ConditionChange.EXCLUSIONS, ConditionChange.PLUGIN_VERSION,
            ConditionChange.MODIFIED_AT, ConditionChange.REPORT_UNKNOWN), result.conditions.map { it.change }.toSet())
    }

    @Test fun readsLegacyReportsAndRejectsUnsupportedOrMalformedInput() {
        val previous = scan(checked("a.html", blocked(1)))
        val payload = json(previous)
        val imported = CspPreviousReportReader.read(StringReader(payload))
        assertTrue(CspScanComparison.compare(imported, previous).limitedConditions)
        val unsupported = assertThrows(InvalidPreviousReport::class.java) {
            CspPreviousReportReader.read(StringReader(payload.replace("\"schemaVersion\": 1", "\"schemaVersion\": 2")))
        }
        assertTrue(unsupported.unsupportedSchema)
        for (invalid in listOf(payload + "{}", payload.replace("\"a.html\"", "\"../a.html\""),
            payload.replace("\"line\": 1", "\"line\": 0"))) {
            assertThrows(InvalidPreviousReport::class.java) { CspPreviousReportReader.read(StringReader(invalid)) }
        }
        val cancel = IllegalStateException("cancel")
        assertSame(cancel, assertThrows(IllegalStateException::class.java) {
            CspPreviousReportReader.read(StringReader(payload)) { throw cancel }
        })
    }

    @Test fun changingConfigurationPathIsVisibleWithoutSavingItsValue() {
        val oldFile = checked("a.html", blocked(1))
        val newFile = oldFile.copy(configuration = "child/csp-inspector.json")
        val result = CspScanComparison.compare(scan(oldFile), scan(newFile))
        assertEquals(ScanChange.CONTINUED, result.entries.single().change)
        assertEquals(ScanConditionDifference(ConditionChange.CONFIGURATION, "a.html",
            "csp-inspector.json", "child/csp-inspector.json"), result.conditions.single())
    }

    private fun scan(vararg files: ScanFile) = ScanResult(".", setOf("html"), "test", DiagnosticLanguage.ENGLISH,
        Instant.EPOCH, files.toList())

    private fun checked(path: String, vararg findings: ScanFinding) =
        ScanFile(path, ScanFileStatus.POLICY, "csp-inspector.json", findings.toList())

    private fun blocked(line: Int, rule: String = "CSP002") =
        ScanFinding(rule, line, 1, FindingKind.BLOCKED, "default-src", "Diagnostic")

    private fun json(result: ScanResult) = StringWriter().let {
        JsonReportWriter.write(it, result)
        it.toString()
    }
}
