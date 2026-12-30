package dev.cspinspector.ide.scan

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vfs.LocalFileSystem
import dev.cspinspector.adapter.i18n.message
import dev.cspinspector.application.scan.ScanResult
import dev.cspinspector.ide.settings.CspPreferences
import dev.cspinspector.ide.ui.ScanOptionsDialog
import dev.cspinspector.ide.ui.ScanResultsDialog

class CspScanAction : AnAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(event: AnActionEvent) {
        event.presentation.isEnabled = event.project?.basePath != null
        event.presentation.text = CspPreferences.read().diagnosticLanguage().message("scan.action.csp.inspector.scan.and.report")
    }

    override fun actionPerformed(event: AnActionEvent) {
        val project = event.project ?: return
        val root = project.basePath?.let { LocalFileSystem.getInstance().findFileByPath(it) } ?: return
        val language = CspPreferences.read().diagnosticLanguage()
        val dialog = ScanOptionsDialog(project, root, event.getData(CommonDataKeys.VIRTUAL_FILE), language)
        if (!dialog.showAndGet()) return
        val options = dialog.options ?: return
        val version = scanPluginVersion()
        val title = language.message("scan.action.scanning.for.csp.issues")
        object : Task.Backgroundable(project, title, true) {
            private lateinit var result: ScanResult

            override fun run(indicator: ProgressIndicator) {
                result = CspScanRunner(project, root, language).run(options, version, indicator)
            }

            override fun onSuccess() {
                if (!project.isDisposed) ScanResultsDialog(project, root, result).show()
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
    }
}

internal fun scanPluginVersion(): String = CspScanAction::class.java.getResourceAsStream("/dev/cspinspector/version.txt")
    ?.bufferedReader(Charsets.UTF_8)?.use { it.readText().trim() } ?: "—"
