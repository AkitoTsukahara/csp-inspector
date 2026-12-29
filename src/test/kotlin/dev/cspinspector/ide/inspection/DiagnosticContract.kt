package dev.cspinspector.ide.inspection

import dev.cspinspector.application.finding.classifyFinding
import dev.cspinspector.application.i18n.DiagnosticLanguage
import dev.cspinspector.domain.evaluation.Decision
import dev.cspinspector.domain.rule.CspRule

internal fun presentDiagnostic(
    rule: CspRule,
    decision: Decision,
    adoption: Boolean,
    reportUnknown: Boolean,
    language: DiagnosticLanguage,
    emphasizeAdoption: Boolean
): DiagnosticPresentation? =
    classifyFinding(rule, Unit, decision, adoption, reportUnknown)?.let { presentDiagnostic(it, language, emphasizeAdoption) }
