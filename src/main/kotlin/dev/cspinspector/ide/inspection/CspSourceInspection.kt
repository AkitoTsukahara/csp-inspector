package dev.cspinspector.ide.inspection

import com.intellij.openapi.components.service
import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemHighlightType
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElementVisitor
import dev.cspinspector.ide.config.CspConfigRepository
import dev.cspinspector.ide.config.CspFileCheck
import dev.cspinspector.ide.extract.CspSourceAnalysis
import dev.cspinspector.ide.extract.CspSourceFindings
import dev.cspinspector.ide.settings.CspPreferences

abstract class CspSourceInspection : LocalInspectionTool() {
    protected abstract val languageId: String

    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor {
        val (file, analyzer) = CspSourceAnalysis.target(holder.file) ?: return PsiElementVisitor.EMPTY_VISITOR
        if (!file.language.isKindOf(languageId)) return PsiElementVisitor.EMPTY_VISITOR
        val preferences = CspPreferences.read()
        val language = preferences.diagnosticLanguage()
        val check = file.project.service<CspConfigRepository>().prepare(file.virtualFile)
        if (isOnTheFly) markFindingAcceptanceScope(file, check is CspFileCheck.Ready && check.acceptances.isNotEmpty())
        return when (check) {
            is CspFileCheck.Excluded -> PsiElementVisitor.EMPTY_VISITOR
            is CspFileCheck.Invalid -> {
                holder.registerProblem(file, check.message(language), ProblemHighlightType.WEAK_WARNING)
                PsiElementVisitor.EMPTY_VISITOR
            }
            is CspFileCheck.Ready -> {
                val document = if (check.acceptances.isEmpty()) null
                    else PsiDocumentManager.getInstance(file.project).getLastCommittedDocument(file)
                val pipeline = CspSourceFindings(check, document)
                analyzer.visitor(file) { observation ->
                    val finding = pipeline.inspect(observation) ?: return@visitor
                    val presentation = presentDiagnostic(finding, language, preferences.emphasizeAdoption) ?: return@visitor
                    val level = if (presentation.emphasis == DiagnosticEmphasis.WEAK_WARNING)
                        ProblemHighlightType.WEAK_WARNING else ProblemHighlightType.GENERIC_ERROR_OR_WARNING
                    val (element, range) = finding.location
                    if (range == null) holder.registerProblem(element, presentation.message, level)
                    else holder.registerProblem(element, presentation.message, level, range)
                }
            }
        }
    }
}
