package dev.cspinspector.adapter.i18n

import dev.cspinspector.application.finding.Finding
import dev.cspinspector.application.finding.FindingKind
import dev.cspinspector.application.i18n.DiagnosticLanguage
import dev.cspinspector.domain.evaluation.EvaluationReason

/** Language and visual emphasis do not change the policy verdict. */
internal fun renderSourceDiagnostic(finding: Finding<*>, language: DiagnosticLanguage): String {
    val decision = finding.decision
    val label = finding.rule.label(language)
    val reason = when (finding.kind) {
        FindingKind.UNKNOWN -> language.message("inspection.source.0.cannot.be.verified.statically.1", label, decision.directive) + (decision.unknownReason?.let {
            language.message("inspection.source.0", it.label(language)) + it.guidance(language)
        }).orEmpty()
        FindingKind.ADOPTION -> language.message("inspection.source.0.may.prevent.strict.csp.adoption", label)
        FindingKind.BLOCKED -> if (decision.reason == EvaluationReason.PARSER_INSERTED_SCRIPT_BLOCKED)
            language.message("inspection.source.strict.dynamic.parser.inserted", decision.directive)
        else language.message("inspection.source.0.not.allowed.by.1", label, decision.directive)
    }
    val shown = if (finding.accepted) language.message("inspection.source.accepted.0", reason) else reason
    return "${finding.rule.id}: $shown"
}
