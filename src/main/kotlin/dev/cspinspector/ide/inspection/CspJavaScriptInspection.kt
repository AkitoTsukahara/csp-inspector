package dev.cspinspector.ide.inspection

import dev.cspinspector.core.DiagnosticLanguage
import dev.cspinspector.ide.settings.CspPreferences

class CspJavaScriptInspection : CspSourceInspection() {
    override val languageId = "JavaScript"

    override fun getStaticDescription(): String? =
        if (CspPreferences.read().diagnosticLanguage() == DiagnosticLanguage.JAPANESE)
            "<html><body>JavaScriptとTypeScriptで、設定したCSPに抵触する文字列評価と通信先を検査します。" +
                "<code>eval</code>、<code>Function</code>、文字列を受け取るタイマー、" +
                "ブラウザー標準の <code>fetch</code> の直接呼び出しが対象です。</body></html>"
        else super.getStaticDescription()
}
