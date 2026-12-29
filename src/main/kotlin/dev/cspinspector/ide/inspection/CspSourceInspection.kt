package dev.cspinspector.ide.inspection

import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemHighlightType
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.psi.PsiElementVisitor
import dev.cspinspector.adapter.i18n.message
import dev.cspinspector.ide.config.CspConfigResolver
import dev.cspinspector.ide.config.CspFileCheck
import dev.cspinspector.ide.extract.CspSourceAnalysis
import dev.cspinspector.ide.inspection.DiagnosticEmphasis
import dev.cspinspector.ide.inspection.presentDiagnostic
import dev.cspinspector.ide.settings.CspPreferences

abstract class CspSourceInspection : LocalInspectionTool() {
    protected abstract val languageId: String

    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor {
        val (file, analyzer) = CspSourceAnalysis.target(holder.file) ?: return PsiElementVisitor.EMPTY_VISITOR
        if (!file.language.isKindOf(languageId)) return PsiElementVisitor.EMPTY_VISITOR
        val preferences = CspPreferences.read()
        val language = preferences.diagnosticLanguage()
        return when (val check = CspConfigResolver.prepare(file)) {
            is CspFileCheck.Excluded -> PsiElementVisitor.EMPTY_VISITOR
            is CspFileCheck.Invalid -> {
                holder.registerProblem(file, check.message(language), ProblemHighlightType.WEAK_WARNING)
                PsiElementVisitor.EMPTY_VISITOR
            }
            is CspFileCheck.Ready -> analyzer.visitor(file, check.config) { finding ->
                val presentation = presentDiagnostic(finding.rule, finding.decision, check.config.adoption,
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
