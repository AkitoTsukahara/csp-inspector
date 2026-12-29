package dev.cspinspector.core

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

enum class CspRule(val id: String, private val english: String, private val japanese: String) {
    INLINE_SCRIPT("CSP001", "Inline script", "インラインスクリプト"),
    INLINE_EVENT_HANDLER("CSP002", "Inline event handler", "インラインイベントハンドラ"),
    JAVASCRIPT_URL("CSP003", "javascript: URL", "javascript: URL"),
    EVAL_CALL("CSP004", "eval string compilation", "eval による文字列の評価"),
    FUNCTION_CONSTRUCTOR("CSP005", "Function constructor", "Function コンストラクター"),
    STRING_TIMER("CSP006", "String-based timer", "文字列を実行するタイマー"),
    INLINE_STYLE("CSP007", "Inline style block", "インラインスタイルブロック"),
    STYLE_ATTRIBUTE("CSP008", "Inline style attribute", "インラインスタイル属性"),
    EXTERNAL_SCRIPT("CSP009", "External script", "外部スクリプト"),
    EXTERNAL_STYLESHEET("CSP010", "External stylesheet", "外部スタイルシート"),
    IMAGE_URL("CSP011", "Image URL", "画像URL"),
    FRAME_URL("CSP013", "Frame URL", "フレームURL"),
    FETCH_URL("CSP014", "Browser fetch destination", "fetch の通信先");

    fun label(language: DiagnosticLanguage): String = language.text(english, japanese)
}

enum class DiagnosticEmphasis { WEAK_WARNING, WARNING }

data class DiagnosticPresentation(val message: String, val emphasis: DiagnosticEmphasis)

/** Language and visual emphasis do not change the policy verdict. */
fun presentDiagnostic(
    rule: CspRule,
    decision: Decision,
    baseline: Boolean,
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
        baseline -> language.text(
            "$label may prevent strict CSP adoption (no project policy configured)",
            "$label は厳格なCSP導入の妨げになる可能性があります（プロジェクトのCSP設定なし）"
        )
        else -> language.text(
            "$label not allowed by ${decision.directive}",
            "$label は ${decision.directive} で許可されていません"
        )
    }
    val emphasis = if (decision.verdict == Verdict.UNKNOWN || (baseline && !emphasizeAdoption))
        DiagnosticEmphasis.WEAK_WARNING else DiagnosticEmphasis.WARNING
    return DiagnosticPresentation("${rule.id}: $reason", emphasis)
}
