package dev.cspinspector.ide.extract

import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.PsiFile
import dev.cspinspector.application.config.InspectorConfig
import dev.cspinspector.domain.evaluation.Decision
import dev.cspinspector.domain.rule.CspRule

internal data class CspFinding(
    val element: PsiElement,
    val range: TextRange?,
    val rule: CspRule,
    val decision: Decision
)

internal interface CspSourceAnalyzer {
    fun sourceFile(file: PsiFile): PsiFile? = file

    fun visitor(file: PsiFile, config: InspectorConfig, reportFinding: (CspFinding) -> Unit): PsiElementVisitor
}
