package dev.cspinspector.ide.scan

import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.components.service
import com.intellij.openapi.vfs.VirtualFile
import dev.cspinspector.adapter.i18n.message
import dev.cspinspector.application.scan.scanExtension
import dev.cspinspector.ide.extract.CspSourceAnalysis
import dev.cspinspector.ide.settings.CspPreferences
import dev.cspinspector.ide.ui.ScanOptionsDialog

class CspScanAction : AnAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(event: AnActionEvent) {
        val root = event.project?.scanRoot()
        if (event.place == ActionPlaces.PROJECT_VIEW_POPUP)
            event.presentation.isEnabledAndVisible = root != null && selectedTarget(event, root) != null
        else {
            event.presentation.isVisible = true
            event.presentation.isEnabled = root != null
        }
        event.presentation.text = CspPreferences.read().diagnosticLanguage().message("scan.action.csp.inspector.scan.and.report")
    }

    override fun actionPerformed(event: AnActionEvent) {
        val project = event.project ?: return
        val root = project.scanRoot() ?: return
        val selection = if (event.place == ActionPlaces.PROJECT_VIEW_POPUP) selectedTarget(event, root) ?: return
            else event.getData(CommonDataKeys.VIRTUAL_FILE)?.takeIf { project.isScanTarget(root, it) }
        val language = CspPreferences.read().diagnosticLanguage()
        val session = project.service<CspScanSession>()
        val dialog = ScanOptionsDialog(project, root, selection, language, session.selectedExtensions, session.excludeGlobs)
        if (!dialog.showAndGet()) return
        session.scan(root, dialog.options ?: return, language)
    }

    private fun selectedTarget(event: AnActionEvent, root: VirtualFile): VirtualFile? {
        val project = event.project ?: return null
        val file = event.getData(CommonDataKeys.VIRTUAL_FILE_ARRAY)?.singleOrNull() ?: return null
        return file.takeIf {
            project.isScanTarget(root, it) && (it.isDirectory || scanExtension(it.name) in CspSourceAnalysis.scanExtensions())
        }
    }
}

class CspLastScanAction : AnAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(event: AnActionEvent) {
        val project = event.project
        val root = project?.scanRoot()
        event.presentation.isEnabled = root != null && project.service<CspScanSession>().hasLastResult(root)
        event.presentation.text = CspPreferences.read().diagnosticLanguage().message("scan.action.last.result")
    }

    override fun actionPerformed(event: AnActionEvent) {
        val project = event.project ?: return
        val root = project.scanRoot() ?: return
        project.service<CspScanSession>().showLastResult(root)
    }
}
