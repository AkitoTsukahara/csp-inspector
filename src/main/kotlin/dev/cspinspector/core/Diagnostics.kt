package dev.cspinspector.core

import dev.cspinspector.domain.evaluation.Decision
import dev.cspinspector.domain.evaluation.Verdict
import dev.cspinspector.domain.rule.CspRule
import java.util.Locale

enum class DiagnosticLanguage(private val display: String) {
    ENGLISH("English"), JAPANESE("日本語");

    override fun toString(): String = display
    fun text(english: String, japanese: String): String = if (this == JAPANESE) japanese else english
}

enum class DiagnosticLanguagePreference(private val display: String) {
    IDE("Follow IDE language / IDEの言語に従う"), ENGLISH("English"), JAPANESE("日本語");

    override fun toString(): String = display

    fun resolve(ideLocale: Locale): DiagnosticLanguage = when (this) {
        IDE -> if (ideLocale.language == Locale.JAPANESE.language) DiagnosticLanguage.JAPANESE
               else DiagnosticLanguage.ENGLISH
        ENGLISH -> DiagnosticLanguage.ENGLISH
        JAPANESE -> DiagnosticLanguage.JAPANESE
    }

    companion object {
        fun fromStored(value: String?): DiagnosticLanguagePreference =
            entries.firstOrNull { it.name == value } ?: IDE
    }
}

enum class DiagnosticEmphasis { WEAK_WARNING, WARNING }

data class DiagnosticPresentation(val message: String, val emphasis: DiagnosticEmphasis)

/** Language and visual emphasis do not change the policy verdict. */
fun presentDiagnostic(
    rule: CspRule,
    decision: Decision,
    adoption: Boolean,
    reportUnknown: Boolean,
    language: DiagnosticLanguage,
    emphasizeAdoption: Boolean
): DiagnosticPresentation? {
    if (decision.verdict == Verdict.ALLOWED) return null
    if (decision.verdict == Verdict.UNKNOWN && !reportUnknown) return null
    val label = rule.label(language)
    val reason = when {
        decision.verdict == Verdict.UNKNOWN -> language.text(
            "$label cannot be verified statically (${decision.directive})",
            "$label は静的に判定できません（${decision.directive}）"
        ) + (decision.unknownReason?.let {
            language.text(". ${it.label(language)}. ", "。${it.label(language)}。") + it.guidance(language)
        }).orEmpty()
        adoption -> language.text(
            "$label may prevent strict CSP adoption (no project policy configured)",
            "$label は厳格なCSP導入の妨げになる可能性があります（プロジェクトのCSP設定なし）"
        )
        else -> language.text(
            "$label not allowed by ${decision.directive}",
            "$label は ${decision.directive} で許可されていません"
        )
    }
    val emphasis = if (decision.verdict == Verdict.UNKNOWN || (adoption && !emphasizeAdoption))
        DiagnosticEmphasis.WEAK_WARNING else DiagnosticEmphasis.WARNING
    return DiagnosticPresentation("${rule.id}: $reason", emphasis)
}
