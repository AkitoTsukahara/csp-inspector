package dev.cspinspector.adapter.report.json

import dev.cspinspector.adapter.report.REPORT_TOOL_NAME
import dev.cspinspector.adapter.report.fileStatus
import dev.cspinspector.adapter.report.json.JsonReportSchema.ACCEPTED
import dev.cspinspector.adapter.report.json.JsonReportSchema.COLUMN
import dev.cspinspector.adapter.report.json.JsonReportSchema.CONFIGURATION_MODIFIED_AT
import dev.cspinspector.adapter.report.json.JsonReportSchema.COUNT
import dev.cspinspector.adapter.report.json.JsonReportSchema.DIRECTIVE
import dev.cspinspector.adapter.report.json.JsonReportSchema.EXTENSIONS
import dev.cspinspector.adapter.report.json.JsonReportSchema.FILES
import dev.cspinspector.adapter.report.json.JsonReportSchema.FINDINGS
import dev.cspinspector.adapter.report.json.JsonReportSchema.FINGERPRINT
import dev.cspinspector.adapter.report.json.JsonReportSchema.JSON_SCHEMA_VERSION
import dev.cspinspector.adapter.report.json.JsonReportSchema.IDE_BUILD_RANGE
import dev.cspinspector.adapter.report.json.JsonReportSchema.LANGUAGE
import dev.cspinspector.adapter.report.json.JsonReportSchema.LINE
import dev.cspinspector.adapter.report.json.JsonReportSchema.MESSAGE
import dev.cspinspector.adapter.report.json.JsonReportSchema.NAME
import dev.cspinspector.adapter.report.json.JsonReportSchema.PATH
import dev.cspinspector.adapter.report.json.JsonReportSchema.REPORT_UNKNOWN
import dev.cspinspector.adapter.report.json.JsonReportSchema.RULE_ID
import dev.cspinspector.adapter.report.json.JsonReportSchema.SCAN_CONDITIONS
import dev.cspinspector.adapter.report.json.JsonReportSchema.SCAN_EXCLUSIONS
import dev.cspinspector.adapter.report.json.JsonReportSchema.SCHEMA_VERSION
import dev.cspinspector.adapter.report.json.JsonReportSchema.SCOPE
import dev.cspinspector.adapter.report.json.JsonReportSchema.STARTED
import dev.cspinspector.adapter.report.json.JsonReportSchema.TOOL
import dev.cspinspector.adapter.report.json.JsonReportSchema.VERDICT
import dev.cspinspector.adapter.report.json.JsonReportSchema.VERSION
import dev.cspinspector.adapter.report.ideBuildRangeFields
import dev.cspinspector.adapter.report.languageTag
import dev.cspinspector.adapter.report.summary
import dev.cspinspector.adapter.report.verdict
import dev.cspinspector.adapter.report.writeStructuredReport
import dev.cspinspector.application.scan.ReportWriter
import dev.cspinspector.application.scan.ScanResult
import java.io.Writer

internal object JsonReportWriter : ReportWriter {
    override fun write(writer: Writer, result: ScanResult) {
        writeStructuredReport(writer, mapOf(
            SCHEMA_VERSION to JSON_SCHEMA_VERSION,
            TOOL to mapOf(NAME to REPORT_TOOL_NAME, VERSION to result.version,
                IDE_BUILD_RANGE to result.ideBuildRangeFields()),
            LANGUAGE to languageTag(result.language),
            STARTED to result.started.toString(),
            SCOPE to result.scope,
            EXTENSIONS to result.extensions.sorted(),
            SCAN_EXCLUSIONS to result.exclusions?.let { mapOf(COUNT to it.count, FINGERPRINT to it.fingerprint) },
            "summary" to summary(result),
            FILES to result.files.map { file ->
                fileStatus(file, result.language) + mapOf(
                    PATH to file.path,
                    SCAN_CONDITIONS to file.conditions?.let {
                        mapOf(CONFIGURATION_MODIFIED_AT to it.modifiedAt, REPORT_UNKNOWN to it.reportUnknown)
                    },
                    FINDINGS to file.findings.map {
                        mapOf(
                            RULE_ID to it.rule,
                            LINE to it.line,
                            COLUMN to it.column,
                            VERDICT to verdict(it),
                            ACCEPTED to it.accepted.takeIf { accepted -> accepted },
                            DIRECTIVE to it.directive,
                            MESSAGE to it.message
                        )
                    }
                )
            }
        ))
    }
}
