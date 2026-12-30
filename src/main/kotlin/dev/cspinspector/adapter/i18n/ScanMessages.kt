package dev.cspinspector.adapter.i18n

import dev.cspinspector.application.i18n.DiagnosticLanguage
import dev.cspinspector.application.scan.ScanFile
import dev.cspinspector.application.scan.ScanFileStatus
import dev.cspinspector.application.finding.FindingKind
import dev.cspinspector.application.scan.ScanFinding
import dev.cspinspector.application.scan.ScanResult
import java.util.Locale

internal fun ScanFileStatus.label(language: DiagnosticLanguage) = language.message("scan.status." + name.lowercase(Locale.ROOT))
internal fun FindingKind.label(language: DiagnosticLanguage) = language.message("scan.kind." + name.lowercase(Locale.ROOT))

internal fun ScanFinding.label(language: DiagnosticLanguage) =
    if (accepted) language.message("scan.kind.accepted") else kind.label(language)

internal fun ScanFile.hiddenUnknownSummary(language: DiagnosticLanguage): String? {
        if (hiddenUnknown == 0) return null
        val headline = language.message("scan.summary.0.hidden.unknown.findings", hiddenUnknown)
        val breakdown = hiddenUnknownReasons.entries.sortedBy { it.key }.joinToString(" · ") { (reason, occurrences) ->
            "${reason.label(language)} $occurrences"
        }
        return if (breakdown.isEmpty()) headline else "$headline · $breakdown"
    }

internal fun ScanResult.summary(): String {
    val counts = language.message("scan.summary.examined.0.of.1.files.2", inspected, files.size, findings, unknown, excluded, failed)
    return if (accepted == 0) counts else "$counts · ${language.message("scan.summary.0.accepted", accepted)}"
}
