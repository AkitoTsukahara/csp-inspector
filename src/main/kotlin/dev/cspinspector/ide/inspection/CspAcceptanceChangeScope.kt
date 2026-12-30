package dev.cspinspector.ide.inspection

import com.intellij.codeInsight.daemon.ChangeLocalityDetector
import com.intellij.openapi.util.Key
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile

private val HAS_FINDING_ACCEPTANCES = Key.create<Boolean>("CspInspector.hasFindingAcceptances")

internal fun markFindingAcceptanceScope(file: PsiFile, hasAcceptances: Boolean) {
    file.viewProvider.putUserData(HAS_FINDING_ACCEPTANCES, true.takeIf { hasAcceptances })
}

/** A change anywhere in the file can invalidate an acceptance recorded for another region. */
internal class CspAcceptanceChangeScope : ChangeLocalityDetector {
    override fun getChangeHighlightingDirtyScopeFor(changedElement: PsiElement): PsiElement? =
        changedElement.containingFile?.takeIf { it.viewProvider.getUserData(HAS_FINDING_ACCEPTANCES) == true }
}
