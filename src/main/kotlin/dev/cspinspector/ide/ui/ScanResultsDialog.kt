package dev.cspinspector.ide.ui

import com.intellij.openapi.fileChooser.FileChooserFactory
import com.intellij.openapi.fileChooser.FileSaverDescriptor
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.FormBuilder
import dev.cspinspector.adapter.i18n.message
import dev.cspinspector.adapter.i18n.summary
import dev.cspinspector.adapter.report.CspScanReport
import dev.cspinspector.adapter.report.ScanReportFormat
import dev.cspinspector.application.scan.ScanResult
import dev.cspinspector.ide.scan.isScanTarget
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.event.ActionEvent
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.Path
import javax.swing.Action
import javax.swing.Icon
import javax.swing.JComponent
import javax.swing.JPanel

internal class ScanResultsDialog(
    private val project: Project,
    private val root: VirtualFile,
    private val result: ScanResult,
    private val historical: Boolean,
    private val rerun: () -> Boolean
) : DialogWrapper(project, true, IdeModalityType.MODELESS) {
    private var lastReportDirectory: Path? = null
    private val pendingReportWrites = mutableSetOf<Path>()
    private val language = result.language
    private val model = ScanResultsModel(result)
    private val verdictFilter = ComboBox((listOf(language.message("scan.results.all.verdicts.and.statuses")) +
        model.verdicts).toTypedArray())
    private val ruleFilter = ComboBox((listOf(language.message("scan.results.all.rules")) + result.byRule.keys).toTypedArray())
    private val table = ScanResultsTable(model, language, ::openSource)
    private val status = JBLabel().apply { isVisible = false }

    init {
        title = language.message("scan.results.csp.inspector.results")
        verdictFilter.addActionListener { updateFilters() }
        ruleFilter.addActionListener { updateFilters() }
        init()
    }

    override fun getPreferredFocusedComponent(): JComponent = table

    override fun createCenterPanel(): JComponent {
        val rules = result.byRule.entries.joinToString(" · ") { "${it.key} ${it.value}" }
        val filters = JPanel(FlowLayout(FlowLayout.LEADING, 8, 0)).apply {
            add(JBLabel(language.message("scan.results.verdict")).apply { labelFor = verdictFilter })
            add(verdictFilter)
            add(JBLabel(language.message("scan.results.rule")).apply { labelFor = ruleFilter })
            add(ruleFilter)
        }
        val summary = FormBuilder.createFormBuilder().addComponent(JBLabel(result.summary())).apply {
            if (historical) addComponent(JBLabel(language.message("scan.results.past.result.0", result.started)))
            if (rules.isNotEmpty()) addComponent(JBLabel(rules))
            if (result.hiddenUnknown > 0) {
                val count = result.hiddenUnknown
                addComponent(JBLabel(language.message("scan.results.0.hidden.unknown.findings.set.reportunknown", count)))
            }
            addComponent(filters)
        }.panel
        val selectedDiagnostic = JBTextArea(3, 0).apply {
            isEditable = false
            lineWrap = true
            wrapStyleWord = true
            accessibleContext.accessibleName = language.message("scan.results.selected.diagnostic")
        }
        table.selectionModel.addListSelectionListener {
            val row = table.selectedRow
            val column = table.convertColumnIndexToView(ScanResultsModel.DIAGNOSTIC_COLUMN)
            selectedDiagnostic.text = if (row < 0 || column < 0) "" else table.getValueAt(row, column) as? String ?: ""
            selectedDiagnostic.caretPosition = 0
        }
        return JPanel(BorderLayout(0, 8)).apply {
            add(summary, BorderLayout.NORTH)
            add(JBScrollPane(table).apply { preferredSize = Dimension(900, 360) }, BorderLayout.CENTER)
            add(JPanel(BorderLayout(0, 4)).apply {
                add(JBScrollPane(selectedDiagnostic), BorderLayout.CENTER)
                add(status, BorderLayout.SOUTH)
            }, BorderLayout.SOUTH)
        }
    }

    override fun createActions(): Array<Action> {
        val open = object : DialogWrapperAction(language.message("scan.results.open.source")) {
            override fun doAction(event: ActionEvent?) = table.openSelectedSource()
        }.apply { isEnabled = false }
        table.selectionModel.addListSelectionListener { open.isEnabled = table.selectedRow >= 0 }
        val saveActions = ScanReportFormat.entries.map { format ->
            object : DialogWrapperAction(language.message("scan.results.save.0", format.name)) {
                override fun doAction(event: java.awt.event.ActionEvent?) = saveReport(format)
            }
        }
        val compare = object : DialogWrapperAction(language.message("scan.results.compare.with.json")) {
            override fun doAction(event: java.awt.event.ActionEvent?) = choosePreviousReport(project, root, result)
        }
        val repeat = object : DialogWrapperAction(language.message("scan.results.rescan")) {
            override fun doAction(event: ActionEvent?) {
                if (rerun()) doCancelAction()
            }
        }
        setCancelButtonText(language.message("scan.results.close"))
        return (listOf(open, compare, repeat) + saveActions + cancelAction).toTypedArray()
    }

    private fun updateFilters() {
        val verdict = verdictFilter.selectedItem as? String
        val rule = ruleFilter.selectedItem as? String
        table.applyFilters(verdict.takeIf { verdictFilter.selectedIndex > 0 },
            rule.takeIf { ruleFilter.selectedIndex > 0 })
    }

    private fun openSource(row: ScanResultsModel.Row) {
        if (project.isDisposed) return
        val file = root.findFileByRelativePath(row.file.path)
        if (file == null || !project.isScanTarget(root, file)) {
            showStatus(language.message("scan.results.source.unavailable"), Messages.getErrorIcon())
            return
        }
        OpenFileDescriptor(project, file, (row.finding?.line ?: 1) - 1, (row.finding?.column ?: 1) - 1).navigate(true)
    }

    private fun saveReport(format: ScanReportFormat) {
        val title = language.message("scan.results.save.csp.inspector.report")
        val descriptor = FileSaverDescriptor(title,
            language.message("scan.results.choose.a.0.file", format.name), format.extension)
        val directory = lastReportDirectory?.takeIf { Files.isDirectory(it) } ?: root.toNioPath()
        val suggestedName = CspScanReport.suggestedFileName(directory, result.started, format, pendingReportWrites)
        val output = FileChooserFactory.getInstance().createSaveFileDialog(descriptor, contentPane)
            .save(directory, suggestedName)?.file?.toPath()?.toAbsolutePath()?.normalize() ?: return
        if (!pendingReportWrites.add(output)) {
            showNameConflict()
            return
        }
        lastReportDirectory = output.parent
        status.isVisible = false
        object : Task.Backgroundable(project, title, false) {
            override fun run(indicator: ProgressIndicator) = CspScanReport.save(output, result, format)

            override fun onSuccess() {
                showStatus(language.message("scan.results.0.report.saved", format.name), Messages.getInformationIcon())
            }

            override fun onThrowable(error: Throwable) {
                if (error is FileAlreadyExistsException) showNameConflict()
                else showStatus(language.message("scan.results.the.0.report.could.not.be", format.name), Messages.getErrorIcon())
            }

            override fun onFinished() {
                pendingReportWrites.remove(output)
            }
        }.queue()
    }

    private fun showNameConflict() {
        showStatus(language.message("scan.results.that.file.already.exists.choose.a"), Messages.getErrorIcon())
    }

    private fun showStatus(message: String, icon: Icon) {
        if (project.isDisposed) return
        if (window?.isShowing == true) {
            status.text = message
            status.icon = icon
            status.isVisible = true
        } else {
            Messages.showMessageDialog(project, message, "CSP Inspector", icon)
        }
    }
}
