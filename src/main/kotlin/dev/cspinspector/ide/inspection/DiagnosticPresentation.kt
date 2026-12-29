package dev.cspinspector.ide.inspection

import dev.cspinspector.adapter.i18n.renderSourceDiagnostic
import dev.cspinspector.application.i18n.DiagnosticLanguage
import dev.cspinspector.domain.evaluation.Decision
import dev.cspinspector.domain.evaluation.Verdict
import dev.cspinspector.domain.rule.CspRule

enum class DiagnosticEmphasis { WEAK_WARNING, WARNING }

data class DiagnosticPresentation(val message: String, val emphasis: DiagnosticEmphasis)

fun presentDiagnostic(
    rule: CspRule,
    decision: Decision,
    adoption: Boolean,
    reportUnknown: Boolean,
    language: DiagnosticLanguage,
    emphasizeAdoption: Boolean
): DiagnosticPresentation? {
    val message = renderSourceDiagnostic(rule, decision, adoption, reportUnknown, language) ?: return null
    val emphasis = if (decision.verdict == Verdict.UNKNOWN || (adoption && !emphasizeAdoption))
        DiagnosticEmphasis.WEAK_WARNING else DiagnosticEmphasis.WARNING
    return DiagnosticPresentation(message, emphasis)
}
