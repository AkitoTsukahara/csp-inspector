package dev.cspinspector.ide.extract.blade

import com.intellij.lang.html.HTMLLanguage
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.PsiFile
import com.intellij.psi.templateLanguages.TemplateLanguageFileViewProvider
import dev.cspinspector.application.config.InspectorConfig
import dev.cspinspector.application.scan.scanExtension
import dev.cspinspector.ide.extract.CspFinding
import dev.cspinspector.ide.extract.CspSourceAnalyzer
import dev.cspinspector.ide.extract.html.CspHtmlAnalysis

internal class CspBladeAnalysis : CspSourceAnalyzer {
    private val html = CspHtmlAnalysis()

    override fun sourceFile(file: PsiFile): PsiFile? {
        if (scanExtension(file.name) != "blade.php") return null
        val provider = file.viewProvider as? TemplateLanguageFileViewProvider ?: return null
        val language = provider.templateDataLanguage
        return if (language.isKindOf(HTMLLanguage.INSTANCE)) provider.getPsi(language) else null
    }

    override fun visitor(file: PsiFile, config: InspectorConfig, reportFinding: (CspFinding) -> Unit): PsiElementVisitor =
        html.visitor(file, config, blade = true, reportFinding)
}
