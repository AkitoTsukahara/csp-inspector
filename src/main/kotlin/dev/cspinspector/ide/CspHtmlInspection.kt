package dev.cspinspector.ide

import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemHighlightType
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.psi.PsiElementVisitor
import dev.cspinspector.core.DiagnosticEmphasis
import dev.cspinspector.core.DiagnosticLanguage
import dev.cspinspector.core.presentDiagnostic

class CspHtmlInspection : LocalInspectionTool() {
    override fun getStaticDescription(): String? = if (CspPreferences.read().diagnosticLanguage() == DiagnosticLanguage.JAPANESE)
        """<html><body>設定したCSPに抵触するHTML要素を検査します。設定がない場合は厳格なCSP導入の障害候補を検出します。
            プロジェクトルートまたは対象ディレクトリに <code>csp-inspector.json</code> を配置してください。動的な値など判定できないケースは違反と断定しません。
            <p>この検査はCSPの静的解析の一部であり、ブラウザ上の安全性を保証するものではありません。</p></body></html>""".trimIndent()
        else super.getStaticDescription()

    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor {
        val file = holder.file
        val preferences = CspPreferences.read()
        val language = preferences.diagnosticLanguage()
        return when (val check = CspHtmlAnalysis.prepare(file)) {
            is HtmlCheck.Excluded -> PsiElementVisitor.EMPTY_VISITOR
            is HtmlCheck.Invalid -> {
                holder.registerProblem(file, check.message(language), ProblemHighlightType.WEAK_WARNING)
                PsiElementVisitor.EMPTY_VISITOR
            }
            is HtmlCheck.Ready -> CspHtmlAnalysis.visitor(file, check.config) { finding ->
                val presentation = presentDiagnostic(finding.rule, finding.decision, check.config.baseline,
                    check.config.reportUnknown, language, preferences.emphasizeAdoption) ?: return@visitor
                val level = if (presentation.emphasis == DiagnosticEmphasis.WEAK_WARNING)
                    ProblemHighlightType.WEAK_WARNING else ProblemHighlightType.GENERIC_ERROR_OR_WARNING
                val range = finding.range
                if (range == null) holder.registerProblem(finding.element, presentation.message, level)
                else holder.registerProblem(finding.element, presentation.message, level, range)
            }
        }
    }
}
