package dev.cspinspector.adapter.report.sarif

import dev.cspinspector.adapter.i18n.label
import dev.cspinspector.adapter.report.REPORT_TOOL_NAME
import dev.cspinspector.adapter.report.fileStatus
import dev.cspinspector.adapter.report.ideBuildRangeFields
import dev.cspinspector.adapter.report.json.JsonReportSchema.IDE_BUILD_RANGE
import dev.cspinspector.adapter.report.languageTag
import dev.cspinspector.adapter.report.summary
import dev.cspinspector.adapter.report.verdict
import dev.cspinspector.adapter.report.writeStructuredReport
import dev.cspinspector.application.finding.FindingKind
import dev.cspinspector.application.scan.ScanFinding
import dev.cspinspector.application.scan.ReportWriter
import dev.cspinspector.application.scan.ScanResult
import dev.cspinspector.domain.rule.CspRule
import java.io.Writer
import java.net.URI

internal object SarifReportWriter : ReportWriter {
    private const val sarifSchema =
        "https://docs.oasis-open.org/sarif/sarif/v2.1.0/errata01/os/schemas/sarif-schema-2.1.0.json"

    override fun write(writer: Writer, result: ScanResult) {
        val artifacts = result.files.map { artifactLocation(it.path) }
        val rules = CspRule.entries.sortedBy(CspRule::id)
        val ruleIndexes = rules.withIndex().associate { (index, rule) -> rule.id to index }
        val driver = mapOf(
            "name" to REPORT_TOOL_NAME,
            "version" to result.version,
            "language" to languageTag(result.language),
            "properties" to result.ideBuildRangeFields()?.let { mapOf(IDE_BUILD_RANGE to it) },
            "rules" to rules.map { rule ->
                mapOf("id" to rule.id, "shortDescription" to message(rule.label(result.language)))
            }
        )
        val run = mapOf(
            "tool" to mapOf("driver" to driver),
            "language" to languageTag(result.language),
            "columnKind" to "utf16CodeUnits",
            "invocations" to listOf(mapOf(
                "executionSuccessful" to (result.failed == 0),
                "startTimeUtc" to result.started.toString()
            )),
            "artifacts" to result.files.mapIndexed { index, file ->
                mapOf("location" to artifacts[index], "properties" to fileStatus(file, result.language))
            },
            "results" to result.files.flatMapIndexed { index, file ->
                file.findings.map { finding ->
                    sarifResult(finding, artifacts[index] + ("index" to index), ruleIndexes.getValue(finding.rule))
                }
            },
            "properties" to mapOf(
                "scanScope" to result.scope,
                "extensions" to result.extensions.sorted(),
                "scanSummary" to summary(result)
            )
        )
        writeStructuredReport(writer, mapOf("\$schema" to sarifSchema, "version" to "2.1.0", "runs" to listOf(run)))
    }

    private fun sarifResult(finding: ScanFinding, artifact: Map<String, Any>, ruleIndex: Int): Map<String, Any?> {
        val (kind, level) = when (finding.kind) {
            FindingKind.BLOCKED -> "fail" to "warning"
            FindingKind.ADOPTION -> "review" to "none"
            FindingKind.UNKNOWN -> "open" to "none"
        }
        return mapOf(
            "ruleId" to finding.rule,
            "ruleIndex" to ruleIndex,
            "kind" to kind,
            "level" to level,
            "message" to message(finding.message),
            "locations" to listOf(mapOf("physicalLocation" to mapOf(
                "artifactLocation" to artifact,
                "region" to mapOf(
                    "startLine" to finding.line, "startColumn" to finding.column,
                    "endLine" to finding.line, "endColumn" to finding.column + finding.anchorWidth
                )
            ))),
            "suppressions" to if (finding.accepted) listOf(mapOf("kind" to "external", "status" to "accepted")) else null,
            "properties" to mapOf("verdict" to verdict(finding), "directive" to finding.directive)
        )
    }

    private fun artifactLocation(path: String) = mapOf(
        "uri" to URI(null, null, "/$path", null).toASCIIString().removePrefix("/").replace(":", "%3A"),
        "uriBaseId" to "SRCROOT"
    )

    private fun message(text: String) = mapOf("text" to text)
}
