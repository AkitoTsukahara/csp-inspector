package dev.cspinspector.ide

import dev.cspinspector.core.DiagnosticLanguage

class CspHtmlInspection : CspSourceInspection() {
    override fun getStaticDescription(): String? = if (CspPreferences.read().diagnosticLanguage() == DiagnosticLanguage.JAPANESE)
        """<html><body>設定したCSPに抵触するHTML要素を検査します。設定がない場合は厳格なCSP導入の障害候補を検出します。
            プロジェクトルートまたは対象ディレクトリに <code>csp-inspector.json</code> を配置してください。動的な値など判定できないケースは違反と断定しません。
            <p>この検査はCSPの静的解析の一部であり、ブラウザ上の安全性を保証するものではありません。</p></body></html>""".trimIndent()
        else super.getStaticDescription()
}
