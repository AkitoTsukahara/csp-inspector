package dev.cspinspector.adapter.i18n

import dev.cspinspector.application.i18n.DiagnosticLanguage
import dev.cspinspector.domain.evaluation.Decision
import dev.cspinspector.domain.evaluation.Verdict
import dev.cspinspector.domain.rule.CspRule

/** Language and visual emphasis do not change the policy verdict. */
internal fun renderSourceDiagnostic(
    rule: CspRule,
    decision: Decision,
    adoption: Boolean,
    reportUnknown: Boolean,
    language: DiagnosticLanguage
): String? {
    if (decision.verdict == Verdict.ALLOWED) return null
    if (decision.verdict == Verdict.UNKNOWN && !reportUnknown) return null
    val label = rule.label(language)
    val reason = when {
        decision.verdict == Verdict.UNKNOWN -> language.message("inspection.source.0.cannot.be.verified.statically.1", label, decision.directive) + (decision.unknownReason?.let {
            language.message("inspection.source.0", it.label(language)) + it.guidance(language)
        }).orEmpty()
        adoption -> language.message("inspection.source.0.may.prevent.strict.csp.adoption", label)
        else -> language.message("inspection.source.0.not.allowed.by.1", label, decision.directive)
    }
    return "${rule.id}: $reason"
}
