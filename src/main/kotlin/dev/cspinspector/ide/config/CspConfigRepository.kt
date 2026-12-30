package dev.cspinspector.ide.config

import com.intellij.openapi.components.Service
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import dev.cspinspector.adapter.config.ConfigValidationException
import dev.cspinspector.adapter.i18n.message
import dev.cspinspector.application.config.CONFIG_FILENAME
import dev.cspinspector.application.config.ConfigProblem
import dev.cspinspector.application.config.ConfigScope
import dev.cspinspector.application.config.FindingAcceptance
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
    data class Ready(
        val config: InspectorConfig,
        val path: String?,
        val modifiedAt: Long? = null,
        val acceptances: List<FindingAcceptance> = emptyList()
    ) : CspFileCheck
}

@Service(Service.Level.PROJECT)
internal class CspConfigRepository(private val project: Project) {
    private val cache = CspConfigCache()

    fun prepare(file: VirtualFile?): CspFileCheck {
        val scope = configScope(file)
        if (scope == null) return CspFileCheck.Ready(InspectorConfig.adoption(), null)
        val relative = scope.projectRelativePath
        if (InspectorConfig.isDefaultExcluded(relative) && !includesDefaultExcluded(scope, relative))
            return CspFileCheck.Excluded()
        return resolveConfig(scope)
    }

    private fun configScope(file: VirtualFile?): ConfigScope? {
        val root = project.basePath ?: return null
        if (file == null || !file.isInLocalFileSystem) return null
        return try {
            ConfigScope.create(Path.of(root), Path.of(file.path))
        } catch (_: InvalidPathException) {
            null
        }
    }

    private fun includesDefaultExcluded(scope: ConfigScope, relative: Path): Boolean {
        val rootConfig = LocalFileSystem.getInstance().findFileByNioFile(scope.projectRoot.resolve(CONFIG_FILENAME))
            ?: return false
        // An invalid project config cannot add exceptions to the defaults.
        return try {
            loadConfig(rootConfig, isProjectRoot = true).includesDefaultExcluded(relative)
        } catch (ex: ProcessCanceledException) {
            throw ex
        } catch (_: Exception) {
            false
        }
    }

    private fun loadConfig(file: VirtualFile, isProjectRoot: Boolean): InspectorConfig {
        if (file.isDirectory || file.length > MAX_CONFIG_BYTES)
            throw ConfigValidationException(ConfigProblem.TOO_LARGE)
        return cache.load(file, isProjectRoot)
    }

    private fun resolveConfig(scope: ConfigScope): CspFileCheck {
        val located = scope.findNearest { path ->
            LocalFileSystem.getInstance().findFileByNioFile(path)
        } ?: return CspFileCheck.Ready(InspectorConfig.adoption(), null)
        val config = located.config
        val path = scope.projectRoot.relativize(located.directory.resolve(CONFIG_FILENAME)).joinToString("/")
        return try {
            val parsed = loadConfig(config, isProjectRoot = located.directory == scope.projectRoot)
            val relative = scope.relativeToConfiguration(located.directory)
            if (parsed.isExcluded(relative)) CspFileCheck.Excluded(path)
            else CspFileCheck.Ready(parsed, path, config.timeStamp, parsed.acceptedFindings[relative].orEmpty())
        } catch (ex: ProcessCanceledException) {
            throw ex
        } catch (ex: ConfigValidationException) {
            CspFileCheck.Invalid(path, ex.problem, ex.field)
        } catch (_: Exception) {
            CspFileCheck.Invalid(path, ConfigProblem.UNREADABLE)
        }
    }
}
