package dev.cspinspector.ide.inspection

import dev.cspinspector.core.DiagnosticLanguage
import dev.cspinspector.ide.settings.CspPreferences

class CspHtmlInspection : CspSourceInspection() {
    override val languageId = "HTML"

    override fun getStaticDescription(): String? = if (CspPreferences.read().diagnosticLanguage() == DiagnosticLanguage.JAPANESE)
        """<html><body>設定したCSPに抵触するHTML要素を検査します。IDEのBlade言語機能が有効な場合は、Bladeテンプレート内の静的なHTMLも対象です。設定がない場合は厳格なCSP導入の障害候補を検出します。
            プロジェクトルートまたは対象ディレクトリに <code>csp-inspector.json</code> を配置してください。動的な値など判定できないケースは違反と断定しません。
            <p>この検査はCSPの静的解析の一部であり、ブラウザ上の安全性を保証するものではありません。</p></body></html>""".trimIndent()
        else super.getStaticDescription()
}
