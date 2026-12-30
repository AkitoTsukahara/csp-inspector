package dev.cspinspector.ide.inspection

import dev.cspinspector.adapter.i18n.renderSourceDiagnostic
import dev.cspinspector.application.finding.Finding
import dev.cspinspector.application.finding.FindingKind
import dev.cspinspector.application.i18n.DiagnosticLanguage

enum class DiagnosticEmphasis { WEAK_WARNING, WARNING }

data class DiagnosticPresentation(val message: String, val emphasis: DiagnosticEmphasis)

internal fun presentDiagnostic(
    finding: Finding<*>,
    language: DiagnosticLanguage,
    emphasizeAdoption: Boolean
): DiagnosticPresentation? {
    if (finding.hidden) return null
    val message = renderSourceDiagnostic(finding, language)
    val emphasis = if (finding.accepted || finding.kind == FindingKind.UNKNOWN || (finding.kind == FindingKind.ADOPTION && !emphasizeAdoption))
        DiagnosticEmphasis.WEAK_WARNING else DiagnosticEmphasis.WARNING
    return DiagnosticPresentation(message, emphasis)
}
