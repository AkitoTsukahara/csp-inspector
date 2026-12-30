package dev.cspinspector.ide.extract

import com.intellij.lang.Language
import com.intellij.lang.LanguageExtension
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.PsiFile
import dev.cspinspector.application.scan.javaScriptSourceExtensions
import dev.cspinspector.application.scan.scanExtension

internal object CspSourceAnalysis {
    private val analyzers = LanguageExtension<CspSourceAnalyzer>("dev.cspinspector.sourceAnalyzer")
    private val scanLanguages = mapOf(
        "html" to "HTML", "htm" to "HTML", "blade.php" to "Blade"
    ) + javaScriptSourceExtensions.associateWith { "JavaScript" }

    fun target(file: PsiFile): Pair<PsiFile, CspSourceAnalyzer>? {
        val baseFile = if (scanExtension(file.name) == "blade.php") {
            val provider = file.viewProvider
            if (provider.baseLanguage.id != "Blade") return null
            provider.getPsi(provider.baseLanguage) ?: return null
        } else file
        val analyzer = analyzers.forLanguage(baseFile.language) ?: return null
        return analyzer.sourceFile(baseFile)?.let { it to analyzer }
    }

    fun embeddedJavaScriptVisitor(file: PsiFile, observe: (PsiObservation) -> Unit): PsiElementVisitor? {
        val language = Language.findLanguageByID("JavaScript") ?: return null
        return analyzers.forLanguage(language)?.visitor(file, observe)
    }

    fun scanExtensions(): Set<String> = scanLanguages.filterValues { id ->
        Language.findLanguageByID(id)?.let { analyzers.forLanguage(it) } != null
    }.keys
}
