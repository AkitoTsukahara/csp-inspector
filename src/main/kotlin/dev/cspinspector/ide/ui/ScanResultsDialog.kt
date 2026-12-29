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
import dev.cspinspector.adapter.report.CspScanReport
import dev.cspinspector.adapter.report.ScanReportFormat
import dev.cspinspector.application.scan.ScanResult
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.event.ActionEvent
import java.nio.file.FileAlreadyExistsException
import javax.swing.Action
import javax.swing.JComponent
import javax.swing.JPanel

internal class ScanResultsDialog(
    private val project: Project,
    private val root: VirtualFile,
    private val result: ScanResult
) : DialogWrapper(project, true, IdeModalityType.MODELESS) {
    private val language = result.language
    private val model = ScanResultsModel(result)
    private val verdictFilter = ComboBox((listOf(language.text("All verdicts and statuses", "すべての判定・状態")) +
        model.verdicts).toTypedArray())
    private val ruleFilter = ComboBox((listOf(language.text("All rules", "すべてのルール")) + result.byRule.keys).toTypedArray())
    private val table = ScanResultsTable(model, language, ::openSource)

    init {
        title = language.text("CSP Inspector Results", "CSP Inspector の検査結果")
        verdictFilter.addActionListener { updateFilters() }
        ruleFilter.addActionListener { updateFilters() }
        init()
    }

    override fun getPreferredFocusedComponent(): JComponent = table

    override fun createCenterPanel(): JComponent {
        val rules = result.byRule.entries.joinToString(" · ") { "${it.key} ${it.value}" }
        val filters = JPanel(FlowLayout(FlowLayout.LEADING, 8, 0)).apply {
            add(JBLabel(language.text("Verdict", "判定")).apply { labelFor = verdictFilter })
            add(verdictFilter)
            add(JBLabel(language.text("Rule", "ルール")).apply { labelFor = ruleFilter })
            add(ruleFilter)
        }
        val summary = FormBuilder.createFormBuilder().addComponent(JBLabel(result.summary())).apply {
            if (rules.isNotEmpty()) addComponent(JBLabel(rules))
            if (result.hiddenUnknown > 0) {
                val count = result.hiddenUnknown
                addComponent(JBLabel(language.text(
                    "$count hidden unknown findings · Set reportUnknown to true in the applicable settings to show each location.",
                    "非表示の判定不能 $count 件 · 適用される設定で reportUnknown を true にすると個別の箇所を表示できます。"
                )))
            }
            addComponent(filters)
        }.panel
        val selectedDiagnostic = JBTextArea(3, 0).apply {
            isEditable = false
            lineWrap = true
            wrapStyleWord = true
            accessibleContext.accessibleName = language.text("Selected diagnostic", "選択した診断")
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
            add(JBScrollPane(selectedDiagnostic), BorderLayout.SOUTH)
        }
    }

    override fun createActions(): Array<Action> {
        val open = object : DialogWrapperAction(language.text("Open Source", "ソースを開く")) {
            override fun doAction(event: ActionEvent?) = table.openSelectedSource()
        }.apply { isEnabled = false }
        table.selectionModel.addListSelectionListener { open.isEnabled = table.selectedRow >= 0 }
        val saveActions = ScanReportFormat.entries.map { format ->
            object : DialogWrapperAction(language.text("Save ${format.name}…", "${format.name}を保存…")) {
                override fun doAction(event: java.awt.event.ActionEvent?) = saveReport(format)
            }
        }
        val compare = object : DialogWrapperAction(language.text("Compare with JSON…", "JSONと比較…")) {
            override fun doAction(event: java.awt.event.ActionEvent?) = choosePreviousReport(project, root, result)
        }
        setCancelButtonText(language.text("Close", "閉じる"))
        return (listOf(open, compare) + saveActions + cancelAction).toTypedArray()
    }

    private fun updateFilters() {
        val verdict = verdictFilter.selectedItem as? String
        val rule = ruleFilter.selectedItem as? String
        table.applyFilters(verdict.takeIf { verdictFilter.selectedIndex > 0 },
            rule.takeIf { ruleFilter.selectedIndex > 0 })
    }

    private fun openSource(row: ScanResultsModel.Row) {
        if (project.isDisposed) return
        val file = root.findFileByRelativePath(row.file.path) ?: return
        OpenFileDescriptor(project, file, (row.finding?.line ?: 1) - 1, (row.finding?.column ?: 1) - 1).navigate(true)
    }

    private fun saveReport(format: ScanReportFormat) {
        val title = language.text("Save CSP Inspector Report", "CSP Inspector レポートを保存")
        val descriptor = FileSaverDescriptor(title,
            language.text("Choose a ${format.name} file", "${format.name}ファイルを指定してください"), format.extension)
        val output = FileChooserFactory.getInstance().createSaveFileDialog(descriptor, project)
            .save(root, "csp-inspector-report.${format.extension}")?.file?.toPath() ?: return
        object : Task.Backgroundable(project, title, false) {
            override fun run(indicator: ProgressIndicator) = CspScanReport.save(output, result, format)

            override fun onSuccess() {
                if (!project.isDisposed) Messages.showInfoMessage(project,
                    language.text("${format.name} report saved.", "${format.name}レポートを保存しました。"), "CSP Inspector")
            }

            override fun onThrowable(error: Throwable) {
                if (project.isDisposed) return
                val message = if (error is FileAlreadyExistsException)
                    language.text("That file already exists. Choose a new name.", "既存ファイルがあります。別の名前を指定してください。")
                else language.text("The ${format.name} report could not be saved.", "${format.name}レポートを保存できませんでした。")
                Messages.showErrorDialog(project, message, "CSP Inspector")
            }
        }.queue()
    }
}
