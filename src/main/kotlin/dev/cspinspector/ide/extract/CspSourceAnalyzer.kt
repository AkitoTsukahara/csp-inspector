package dev.cspinspector.ide.extract

import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiRecursiveElementWalkingVisitor
import dev.cspinspector.application.finding.Observation

internal data class PsiSourceLocation(val element: PsiElement, val range: TextRange? = null)
internal typealias PsiObservation = Observation<PsiSourceLocation>

internal interface CspSourceAnalyzer {
    fun sourceFile(file: PsiFile): PsiFile? = file

    fun visitor(file: PsiFile, observe: (PsiObservation) -> Unit): PsiElementVisitor
}

internal fun PsiElement.visitSubtree(visitor: PsiElementVisitor) {
    accept(object : PsiRecursiveElementWalkingVisitor() {
        override fun visitElement(element: PsiElement) {
            element.accept(visitor)
            super.visitElement(element)
        }
    })
}
