package dev.cspinspector.application.scan

import dev.cspinspector.core.DiagnosticLanguage
import dev.cspinspector.domain.evaluation.UnknownReason
import java.time.Instant

internal enum class ScanFileStatus(val reportName: String, val english: String, val japanese: String) {
    POLICY("policy", "Configured policy", "設定済みポリシー"), ADOPTION("baseline", "No policy", "設定なし"),
    EXCLUDED("excluded", "Excluded", "除外"), INVALID_CONFIG("invalid_config", "Invalid configuration", "設定不正"),
    FAILED("failed", "Inspection failed", "検査失敗");

    fun label(language: DiagnosticLanguage) = language.text(english, japanese)
}

internal enum class ScanFindingKind(val english: String, val japanese: String) {
    BLOCKED("Blocked", "拒否"), ADOPTION("Adoption candidate", "導入候補"), UNKNOWN("Unknown", "判定不能");

    fun label(language: DiagnosticLanguage) = language.text(english, japanese)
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
) {
    fun hiddenUnknownSummary(language: DiagnosticLanguage): String? {
        if (hiddenUnknown == 0) return null
        val headline = language.text("$hiddenUnknown hidden unknown findings", "非表示の判定不能 $hiddenUnknown 件")
        val breakdown = hiddenUnknownReasons.entries.sortedBy { it.key }.joinToString(" · ") { (reason, occurrences) ->
            "${reason.label(language)} $occurrences"
        }
        return if (breakdown.isEmpty()) headline else "$headline · $breakdown"
    }
}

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

    fun summary(): String = language.text(
        "Examined $inspected of ${files.size} files · $findings findings · $unknown unknown · $excluded excluded · $failed failed",
        "対象 ${files.size}ファイル · 検査済み $inspected · 指摘 $findings · 判定不能 $unknown · 除外 $excluded · 失敗 $failed"
    )
}
