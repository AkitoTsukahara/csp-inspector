package dev.cspinspector.adapter.report

import com.google.gson.GsonBuilder
import dev.cspinspector.adapter.i18n.guidance
import dev.cspinspector.adapter.i18n.label
import dev.cspinspector.adapter.report.json.JsonReportSchema.CONFIGURATION
import dev.cspinspector.adapter.report.json.JsonReportSchema.HIDDEN_UNKNOWN
import dev.cspinspector.adapter.report.json.JsonReportSchema.SINCE_BUILD
import dev.cspinspector.adapter.report.json.JsonReportSchema.STATUS
import dev.cspinspector.adapter.report.json.JsonReportSchema.UNTIL_BUILD
import dev.cspinspector.application.i18n.DiagnosticLanguage
import dev.cspinspector.application.scan.ScanFile
import dev.cspinspector.application.scan.ScanFinding
import dev.cspinspector.application.scan.ScanResult
import dev.cspinspector.domain.evaluation.UnknownReason
import java.io.Writer
import java.util.Locale

internal const val REPORT_TOOL_NAME = "CSP Inspector"
private val gson = GsonBuilder().setPrettyPrinting().create()

internal fun fileStatus(file: ScanFile, language: DiagnosticLanguage) = mapOf(
    STATUS to file.status.reportName,
    CONFIGURATION to file.configuration,
    HIDDEN_UNKNOWN to file.hiddenUnknown,
    "hiddenUnknownByReason" to unknownBreakdown(file.hiddenUnknownReasons, language),
    "error" to file.error
)

internal fun summary(result: ScanResult) = mapOf(
    "files" to result.files.size,
    "inspected" to result.inspected,
    "findings" to result.findings,
    "accepted" to result.accepted.takeIf { it > 0 },
    "unknown" to result.unknown,
    "hiddenUnknown" to result.hiddenUnknown,
    "hiddenUnknownByReason" to unknownBreakdown(result.hiddenUnknownReasons, result.language),
    "excluded" to result.excluded,
    "failed" to result.failed,
    "byRule" to result.byRule
)

private fun unknownBreakdown(reasons: Map<UnknownReason, Int>, language: DiagnosticLanguage) =
    reasons.toSortedMap().takeIf { it.isNotEmpty() }?.map { (reason, count) ->
        mapOf(
            "reasonId" to reason.name.lowercase(Locale.ROOT),
            "count" to count,
            "reason" to reason.label(language),
            "guidance" to reason.guidance(language)
        )
    }

internal fun ScanResult.ideBuildRangeFields() = ideBuildRange?.let {
    mapOf(SINCE_BUILD to it.sinceBuild, UNTIL_BUILD to it.untilBuild)
}

internal fun verdict(finding: ScanFinding) = finding.kind.name.lowercase(Locale.ROOT)
internal fun languageTag(language: DiagnosticLanguage) = if (language == DiagnosticLanguage.JAPANESE) "ja" else "en"

internal fun writeStructuredReport(writer: Writer, value: Map<String, Any?>) {
    gson.toJson(value, writer)
    writer.write("\n")
}
