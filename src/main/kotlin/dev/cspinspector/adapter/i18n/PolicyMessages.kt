package dev.cspinspector.adapter.i18n

import dev.cspinspector.application.i18n.DiagnosticLanguage
import dev.cspinspector.domain.review.PolicyFinding
import dev.cspinspector.domain.review.PolicyFindingKind
import java.util.Locale

internal fun PolicyFinding.message(language: DiagnosticLanguage): String {
        val explanation = if (kind == PolicyFindingKind.UNKNOWN) language.message("policy.review.whether.unsafe.inline.takes.effect.is") else language.message("policy.rule."+rule.id.lowercase(Locale.ROOT))
        val category = when (kind) {
            PolicyFindingKind.CONFIGURATION -> language.message("policy.review.configuration.issue")
            PolicyFindingKind.REVIEW -> language.message("policy.review.review")
            PolicyFindingKind.UNKNOWN -> language.message("policy.review.unknown")
        }
        return "${rule.id} [$category] $directive — $explanation"
    }
