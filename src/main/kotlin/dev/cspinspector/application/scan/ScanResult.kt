package dev.cspinspector.application.scan

import dev.cspinspector.application.i18n.DiagnosticLanguage
import dev.cspinspector.domain.evaluation.UnknownReason
import java.time.Instant

internal enum class ScanFileStatus(val reportName: String) {
    POLICY("policy"), ADOPTION("baseline"),
    EXCLUDED("excluded"), INVALID_CONFIG("invalid_config"),
    FAILED("failed")
}

internal enum class ScanFindingKind {
    BLOCKED, ADOPTION, UNKNOWN
}

internal data class ScanFinding(
    val rule: String,
    val line: Int,
    val column: Int,
    val kind: ScanFindingKind,
    val directive: String?,
    val message: String
)

internal data class ScanFile(
    val path: String,
    val status: ScanFileStatus,
    val configuration: String? = null,
    val findings: List<ScanFinding> = emptyList(),
    val hiddenUnknown: Int = 0,
    val error: String? = null,
    val conditions: ScanFileConditions? = null,
    val hiddenUnknownReasons: Map<UnknownReason, Int> = emptyMap()
)

internal data class ScanFileConditions(val modifiedAt: Long?, val reportUnknown: Boolean)
internal data class ScanExclusions(val count: Int, val fingerprint: String)

internal data class ScanResult(
    val scope: String,
    val extensions: Set<String>,
    val version: String,
    val language: DiagnosticLanguage,
    val started: Instant,
    val files: List<ScanFile>,
    val exclusions: ScanExclusions? = null
) {
    val inspected = files.count { it.status == ScanFileStatus.POLICY || it.status == ScanFileStatus.ADOPTION }
    val excluded = files.count { it.status == ScanFileStatus.EXCLUDED }
    val failed = files.count { it.status == ScanFileStatus.INVALID_CONFIG || it.status == ScanFileStatus.FAILED }
    val findings = files.sumOf { it.findings.size }
    val hiddenUnknown = files.sumOf { it.hiddenUnknown }
    val unknown = hiddenUnknown + files.sumOf { it.findings.count { finding -> finding.kind == ScanFindingKind.UNKNOWN } }
    val hiddenUnknownReasons: Map<UnknownReason, Int> = buildMap {
        for (file in files) {
            for ((reason, count) in file.hiddenUnknownReasons) put(reason, (get(reason) ?: 0) + count)
        }
    }
    val byRule = files.asSequence().flatMap { it.findings }.groupingBy { it.rule }.eachCount().toSortedMap()
}
