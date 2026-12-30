package dev.cspinspector.ide.scan

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import dev.cspinspector.adapter.i18n.message
import dev.cspinspector.application.i18n.DiagnosticLanguage
import dev.cspinspector.application.scan.ScanResult
import dev.cspinspector.application.scan.scanExtension
import dev.cspinspector.ide.extract.CspSourceAnalysis
import dev.cspinspector.ide.settings.CspPreferences
import dev.cspinspector.ide.ui.ScanResultsDialog

internal fun Project.scanRoot(): VirtualFile? =
    basePath?.let { LocalFileSystem.getInstance().findFileByPath(it) }?.takeIf { it.isValid }

internal fun Project.isScanTarget(root: VirtualFile, file: VirtualFile): Boolean {
    if (!root.isValid || !file.isValid) return false
    val canonical = root.canonicalFile ?: return false
    val target = file.canonicalFile ?: return false
    return VfsUtilCore.isAncestor(root, file, false) &&
        VfsUtilCore.isAncestor(canonical, target, false) &&
        (file == root || ProjectFileIndex.getInstance(this).isInContent(file))
}

@Service(Service.Level.PROJECT)
internal class CspScanSession(private val project: Project) {
    private data class Completed(val root: VirtualFile, val options: ScanOptions, val result: ScanResult)

    @Volatile private var latest: Completed? = null
    // Assigned on the EDT. A late result from an older job must not replace a newer result.
    private var nextScan = 0L
    private var latestCompleted = 0L

    val selectedExtensions: Set<String>?
        get() = preferences().getList(EXTENSIONS)?.toSet()

    val excludeGlobs: List<String>
        get() = preferences().getList(EXCLUSIONS).orEmpty()

    fun hasLastResult(root: VirtualFile) = latest?.root == root

    fun showLastResult(root: VirtualFile) {
        val completed = latest?.takeIf { it.root == root } ?: return
        show(completed, historical = true)
    }

    fun scan(root: VirtualFile, options: ScanOptions, language: DiagnosticLanguage): Boolean {
        if (project.isDisposed) return false
        if (project.scanRoot() != root || !project.isScanTarget(root, options.target)) {
            Messages.showInfoMessage(project, language.message("scan.action.target.unavailable"), "CSP Inspector")
            return false
        }
        if (!CspSourceAnalysis.scanExtensions().containsAll(options.extensions) ||
            (!options.target.isDirectory && scanExtension(options.target.name) !in options.extensions)) {
            Messages.showInfoMessage(project, language.message("scan.action.extensions.unavailable"), "CSP Inspector")
            return false
        }
        preferences().setList(EXTENSIONS, options.extensions.sorted())
        preferences().setList(EXCLUSIONS, options.excludeGlobs)
        val sequence = ++nextScan
        val title = language.message("scan.action.scanning.for.csp.issues")
        object : Task.Backgroundable(project, title, true) {
            private lateinit var result: ScanResult

            override fun run(indicator: ProgressIndicator) {
                result = CspScanRunner(project, root, language).run(options, indicator)
            }

            override fun onSuccess() {
                if (project.isDisposed) return
                val completed = Completed(root, options, result)
                if (sequence > latestCompleted) {
                    latest = completed
                    latestCompleted = sequence
                }
                show(completed, historical = false)
            }

            override fun onCancel() {
                if (!project.isDisposed) Messages.showInfoMessage(project,
                    language.message("scan.action.the.scan.was.canceled"), "CSP Inspector")
            }

            override fun onThrowable(error: Throwable) {
                if (!project.isDisposed) Messages.showErrorDialog(project,
                    language.message("scan.action.the.scan.could.not.be.completed"), "CSP Inspector")
            }
        }.queue()
        return true
    }

    private fun show(completed: Completed, historical: Boolean) {
        ScanResultsDialog(project, completed.root, completed.result, historical) {
            scan(completed.root, completed.options, CspPreferences.read().diagnosticLanguage())
        }.show()
    }

    private fun preferences() = PropertiesComponent.getInstance(project)

    private companion object {
        const val EXTENSIONS = "dev.cspinspector.scan.extensions"
        const val EXCLUSIONS = "dev.cspinspector.scan.exclusions"
    }
}
