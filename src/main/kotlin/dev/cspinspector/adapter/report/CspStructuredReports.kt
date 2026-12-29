package dev.cspinspector.adapter.report

import com.google.gson.GsonBuilder
import dev.cspinspector.adapter.i18n.guidance
import dev.cspinspector.adapter.i18n.label
import dev.cspinspector.application.i18n.DiagnosticLanguage
import dev.cspinspector.application.scan.ScanFile
import dev.cspinspector.application.scan.ScanFinding
import dev.cspinspector.application.scan.ScanFindingKind
import dev.cspinspector.application.scan.ScanResult
import dev.cspinspector.domain.evaluation.UnknownReason
import dev.cspinspector.domain.rule.CspRule
import java.io.Writer
import java.net.URI
import java.util.Locale

/** Export only fields from the scanner's report model. Never reopen sources or configuration files. */
internal object CspStructuredReports {
    const val TOOL_NAME = "CSP Inspector"
    const val JSON_SCHEMA_VERSION = 1
    private const val sarifSchema =
        "https://docs.oasis-open.org/sarif/sarif/v2.1.0/errata01/os/schemas/sarif-schema-2.1.0.json"
    private val gson = GsonBuilder().setPrettyPrinting().create()

    fun writeJson(writer: Writer, result: ScanResult) {
        write(writer, mapOf(
            "schemaVersion" to JSON_SCHEMA_VERSION,
            "tool" to mapOf("name" to TOOL_NAME, "version" to result.version),
            "language" to languageTag(result.language),
            "started" to result.started.toString(),
            "scope" to result.scope,
            "extensions" to result.extensions.sorted(),
            "scanExclusions" to result.exclusions?.let { mapOf("count" to it.count, "fingerprint" to it.fingerprint) },
            "summary" to summary(result),
            "files" to result.files.map { file ->
                fileStatus(file, result.language) + mapOf(
                    "path" to file.path,
                    "scanConditions" to file.conditions?.let {
                        mapOf("configurationModifiedAt" to it.modifiedAt, "reportUnknown" to it.reportUnknown)
                    },
                    "findings" to file.findings.map {
                        mapOf(
                            "ruleId" to it.rule,
                            "line" to it.line,
                            "column" to it.column,
                            "verdict" to verdict(it),
                            "directive" to it.directive,
                            "message" to it.message
                        )
                    }
                )
            }
        ))
    }

    fun writeSarif(writer: Writer, result: ScanResult) {
        val artifacts = result.files.map { artifactLocation(it.path) }
        val rules = CspRule.entries.associateBy { it.id }
        val driver = mapOf(
            "name" to TOOL_NAME,
            "version" to result.version,
            "language" to languageTag(result.language),
            "rules" to result.byRule.keys.map { id ->
                mapOf("id" to id, "shortDescription" to message(rules[id]?.label(result.language) ?: id))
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
                file.findings.map { finding -> sarifResult(finding, artifacts[index] + ("index" to index)) }
            },
            "properties" to mapOf(
                "scanScope" to result.scope,
                "extensions" to result.extensions.sorted(),
                "scanSummary" to summary(result)
            )
        )
        write(writer, mapOf("\$schema" to sarifSchema, "version" to "2.1.0", "runs" to listOf(run)))
    }

    private fun sarifResult(finding: ScanFinding, artifact: Map<String, Any>): Map<String, Any> {
        val (kind, level) = when (finding.kind) {
            ScanFindingKind.BLOCKED -> "fail" to "warning"
            ScanFindingKind.ADOPTION -> "review" to "none"
            ScanFindingKind.UNKNOWN -> "open" to "none"
        }
        return mapOf(
            "ruleId" to finding.rule,
            "kind" to kind,
            "level" to level,
            "message" to message(finding.message),
            "locations" to listOf(mapOf("physicalLocation" to mapOf(
                "artifactLocation" to artifact,
                "region" to mapOf("startLine" to finding.line, "startColumn" to finding.column)
            ))),
            "properties" to mapOf("verdict" to verdict(finding), "directive" to finding.directive)
        )
    }

    private fun artifactLocation(path: String) = mapOf(
        "uri" to URI(null, null, "/$path", null).toASCIIString().removePrefix("/").replace(":", "%3A"),
        "uriBaseId" to "SRCROOT"
    )

    private fun fileStatus(file: ScanFile, language: DiagnosticLanguage) = mapOf(
        "status" to file.status.reportName,
        "configuration" to file.configuration,
        "hiddenUnknown" to file.hiddenUnknown,
        "hiddenUnknownByReason" to unknownBreakdown(file.hiddenUnknownReasons, language),
        "error" to file.error
    )

    private fun summary(result: ScanResult) = mapOf(
        "files" to result.files.size,
        "inspected" to result.inspected,
        "findings" to result.findings,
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

    private fun verdict(finding: ScanFinding) = finding.kind.name.lowercase(Locale.ROOT)
    private fun message(text: String) = mapOf("text" to text)
    private fun languageTag(language: DiagnosticLanguage) = if (language == DiagnosticLanguage.JAPANESE) "ja" else "en"

    private fun write(writer: Writer, value: Map<String, Any?>) {
        gson.toJson(value, writer)
        writer.write("\n")
    }
}
