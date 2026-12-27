package dev.cspinspector.ide

import com.intellij.lang.Language
import com.intellij.lang.LanguageExtension
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.PsiFile
import dev.cspinspector.core.CONFIG_FILENAME
import dev.cspinspector.core.ConfigProblem
import dev.cspinspector.core.ConfigScope
import dev.cspinspector.core.ConfigValidationException
import dev.cspinspector.core.CspRule
import dev.cspinspector.core.Decision
import dev.cspinspector.core.DiagnosticLanguage
import dev.cspinspector.core.InspectorConfig
import dev.cspinspector.core.MAX_CONFIG_BYTES
import java.nio.file.InvalidPathException
import java.nio.file.Path

internal data class CspFinding(
    val element: PsiElement,
    val range: TextRange?,
    val rule: CspRule,
    val decision: Decision
)

internal sealed interface CspFileCheck {
    data class Excluded(val path: String? = null) : CspFileCheck
    data class Invalid(val path: String, val problem: ConfigProblem, val field: String? = null) : CspFileCheck {
        fun message(language: DiagnosticLanguage): String =
            language.text("CSP Inspector: invalid $CONFIG_FILENAME; ", "CSP Inspector: $CONFIG_FILENAME が無効です。") +
                problem.message(language, field)
    }
    data class Ready(val config: InspectorConfig, val path: String?, val modifiedAt: Long? = null) : CspFileCheck
}

internal interface CspSourceAnalyzer {
    fun sourceFile(file: PsiFile): PsiFile? = file

    fun visitor(file: PsiFile, config: InspectorConfig, reportFinding: (CspFinding) -> Unit): PsiElementVisitor
}

internal object CspSourceAnalysis {
    private val analyzers = LanguageExtension<CspSourceAnalyzer>("dev.cspinspector.sourceAnalyzer")
    private val scanLanguages = mapOf(
        "html" to "HTML", "htm" to "HTML", "js" to "JavaScript", "ts" to "JavaScript", "blade.php" to "Blade"
    )

    fun target(file: PsiFile): Pair<PsiFile, CspSourceAnalyzer>? {
        val baseFile = if (scanExtension(file.name) == "blade.php") {
            val provider = file.viewProvider
            if (provider.baseLanguage.id != "Blade") return null
            provider.getPsi(provider.baseLanguage) ?: return null
        } else file
        val analyzer = analyzers.forLanguage(baseFile.language) ?: return null
        return analyzer.sourceFile(baseFile)?.let { it to analyzer }
    }

    fun scanExtensions(): Set<String> = scanLanguages.filterValues { id ->
        Language.findLanguageByID(id)?.let { analyzers.forLanguage(it) } != null
    }.keys

    fun prepare(file: PsiFile): CspFileCheck {
        val scope = configScope(file)
        if (scope != null && InspectorConfig.isDefaultExcluded(scope.projectRelativePath))
            return CspFileCheck.Excluded()
        return resolveConfig(scope)
    }

    private fun configScope(file: PsiFile): ConfigScope? {
        val root = file.project.basePath ?: return null
        val virtualFile = file.virtualFile ?: return null
        if (!virtualFile.isInLocalFileSystem) return null
        return try {
            ConfigScope.create(Path.of(root), Path.of(virtualFile.path))
        } catch (_: InvalidPathException) {
            null
        }
    }

    private fun resolveConfig(scope: ConfigScope?): CspFileCheck {
        val located = scope?.findNearest { path ->
            LocalFileSystem.getInstance().findFileByNioFile(path)
        } ?: return CspFileCheck.Ready(InspectorConfig.baseline(), null)
        val config = located.config
        val path = scope.projectRoot.relativize(located.directory.resolve(CONFIG_FILENAME)).joinToString("/")
        return try {
            if (config.isDirectory || config.length > MAX_CONFIG_BYTES)
                return CspFileCheck.Invalid(path, ConfigProblem.TOO_LARGE)
            // The config's PSI may still contain the old text just after a VFS write.
            val text = VfsUtilCore.loadText(config)
            val parsed = InspectorConfig.parse(text)
            if (parsed.isExcluded(scope.relativeToConfiguration(located.directory).toString())) CspFileCheck.Excluded(path)
            else CspFileCheck.Ready(parsed, path, config.timeStamp)
        } catch (ex: ProcessCanceledException) {
            throw ex
        } catch (ex: ConfigValidationException) {
            CspFileCheck.Invalid(path, ex.problem, ex.field)
        } catch (_: Exception) {
            CspFileCheck.Invalid(path, ConfigProblem.UNREADABLE)
        }
    }
}
