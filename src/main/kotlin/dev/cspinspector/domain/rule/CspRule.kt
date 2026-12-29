package dev.cspinspector.domain.rule

import dev.cspinspector.core.DiagnosticLanguage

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
