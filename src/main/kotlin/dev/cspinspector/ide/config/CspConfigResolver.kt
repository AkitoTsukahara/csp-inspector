package dev.cspinspector.ide.config

import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.psi.PsiFile
import dev.cspinspector.adapter.config.ConfigValidationException
import dev.cspinspector.adapter.config.GsonConfigParser
import dev.cspinspector.adapter.i18n.message
import dev.cspinspector.application.config.CONFIG_FILENAME
import dev.cspinspector.application.config.ConfigProblem
import dev.cspinspector.application.config.ConfigScope
import dev.cspinspector.application.config.InspectorConfig
import dev.cspinspector.application.config.MAX_CONFIG_BYTES
import dev.cspinspector.application.i18n.DiagnosticLanguage
import java.nio.file.InvalidPathException
import java.nio.file.Path

internal sealed interface CspFileCheck {
    data class Excluded(val path: String? = null) : CspFileCheck
    data class Invalid(val path: String, val problem: ConfigProblem, val field: String? = null) : CspFileCheck {
        fun message(language: DiagnosticLanguage): String =
            language.message("config.file.csp.inspector.invalid.0", CONFIG_FILENAME) +
                problem.message(language, field)
    }
    data class Ready(val config: InspectorConfig, val path: String?, val modifiedAt: Long? = null) : CspFileCheck
}

internal object CspConfigResolver {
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
        } ?: return CspFileCheck.Ready(InspectorConfig.adoption(), null)
        val config = located.config
        val path = scope.projectRoot.relativize(located.directory.resolve(CONFIG_FILENAME)).joinToString("/")
        return try {
            if (config.isDirectory || config.length > MAX_CONFIG_BYTES)
                return CspFileCheck.Invalid(path, ConfigProblem.TOO_LARGE)
            // The config's PSI may still contain the old text just after a VFS write.
            val text = VfsUtilCore.loadText(config)
            val parsed = GsonConfigParser.parse(text)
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
