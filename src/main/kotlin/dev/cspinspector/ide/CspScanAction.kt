package dev.cspinspector.ide

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.fileChooser.FileChooserFactory
import com.intellij.openapi.fileChooser.FileSaverDescriptor
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.JBTextField
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.FormBuilder
import dev.cspinspector.core.DiagnosticLanguage
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Path
import java.util.Locale
import javax.swing.AbstractAction
import javax.swing.Action
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JTable
import javax.swing.KeyStroke
import javax.swing.ListSelectionModel
import javax.swing.RowFilter
import javax.swing.SwingUtilities
import javax.swing.table.AbstractTableModel
import javax.swing.table.DefaultTableCellRenderer
import javax.swing.table.TableRowSorter

class CspScanAction : AnAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(event: AnActionEvent) {
        event.presentation.isEnabled = event.project?.basePath != null
        event.presentation.text = CspPreferences.read().diagnosticLanguage().text(
            "CSP Inspector Scan and Report…", "CSP Inspector スキャンとレポート…")
    }

    override fun actionPerformed(event: AnActionEvent) {
        val project = event.project ?: return
        val root = project.basePath?.let { LocalFileSystem.getInstance().findFileByPath(it) } ?: return
        val language = CspPreferences.read().diagnosticLanguage()
        val dialog = ScanOptionsDialog(project, root, event.getData(CommonDataKeys.VIRTUAL_FILE), language)
        if (!dialog.showAndGet()) return
        val options = dialog.options ?: return
        val version = CspScanAction::class.java.getResourceAsStream("/dev/cspinspector/version.txt")
            ?.bufferedReader(Charsets.UTF_8)?.use { it.readText().trim() } ?: "—"
        val title = language.text("Scanning for CSP issues", "CSPを検査中")
        object : Task.Backgroundable(project, title, true) {
            private lateinit var result: ScanResult

            override fun run(indicator: ProgressIndicator) {
                result = CspScan(project, root, language).run(options, version, indicator)
            }

            override fun onSuccess() {
                if (!project.isDisposed) ScanResultsDialog(project, root, result).show()
            }

            override fun onCancel() {
                if (!project.isDisposed) Messages.showInfoMessage(project,
                    language.text("The scan was canceled.", "スキャンをキャンセルしました。"), "CSP Inspector")
            }

            override fun onThrowable(error: Throwable) {
                if (!project.isDisposed) Messages.showErrorDialog(project,
                    language.text("The scan could not be completed.", "スキャンを完了できませんでした。"), "CSP Inspector")
            }
        }.queue()
    }
}

private class ScanOptionsDialog(
    private val project: Project,
    private val root: VirtualFile,
    selection: VirtualFile?,
    private val language: DiagnosticLanguage
) : DialogWrapper(project) {
    private val target = TextFieldWithBrowseButton()
    private val supportedExtensions = CspSourceAnalysis.scanExtensions()
    private val extensions = JBTextField(supportedExtensions.joinToString(", "))
    private val excludes = JBTextField()
    var options: ScanOptions? = null
        private set

    init {
        title = language.text("CSP Inspector Scan", "CSP Inspector スキャン")
        setOKButtonText(language.text("Scan", "スキャン"))
        target.text = selection?.let { VfsUtilCore.getRelativePath(it, root) }.orEmpty()
        target.addActionListener {
            val descriptor = FileChooserDescriptorFactory.createSingleFileOrFolderDescriptor()
            FileChooser.chooseFile(descriptor, project, root)?.let {
                val relative = VfsUtilCore.getRelativePath(it, root)
                if (relative != null) target.text = relative
                else Messages.showErrorDialog(project,
                    language.text("Select a file or folder inside the project.", "プロジェクト内のファイルかフォルダを選択してください。"),
                    "CSP Inspector")
            }
        }
        init()
    }

    override fun createCenterPanel(): JComponent = FormBuilder.createFormBuilder()
        .addLabeledComponent(language.text("File or folder", "ファイルまたはフォルダ"), target)
        .addComponent(JBLabel(language.text("Leave empty to scan the project.", "空欄の場合はプロジェクト全体をスキャンします。")))
        .addLabeledComponent(language.text("Extensions", "拡張子"), extensions)
        .addLabeledComponent(language.text("Exclude globs", "除外パターン"), excludes)
        .addComponent(JBLabel(language.text("Project-relative glob patterns separated by semicolons.",
            "プロジェクト相対のglobパターンをセミコロンで区切ります。")))
        .panel.apply { preferredSize = Dimension(460, preferredSize.height) }

    override fun doValidate(): ValidationInfo? {
        val invalidScope = language.text("Enter a project-relative file or folder in project content.",
            "プロジェクトのコンテンツ内にあるファイルまたはフォルダを相対パスで指定してください。")
        val relative = try {
            Path.of(target.text.trim()).normalize()
        } catch (_: IllegalArgumentException) {
            return ValidationInfo(invalidScope, target)
        }
        if (relative.isAbsolute || relative.startsWith("..")) return ValidationInfo(invalidScope, target)
        val file = if (relative.toString().isEmpty()) root else root.findFileByRelativePath(relative.joinToString("/"))
        if (file == null || (file != root && !ProjectFileIndex.getInstance(project).isInContent(file)))
            return ValidationInfo(invalidScope, target)

        val selectedTypes = extensions.text.split(',').map { it.trim().trimStart('.').lowercase(Locale.ROOT) }.toSet()
        if (selectedTypes.any { it !in supportedExtensions }) {
            val supported = supportedExtensions.joinToString(", ")
            return ValidationInfo(language.text("Choose extensions from $supported.", "$supported から拡張子を指定してください。"), extensions)
        }
        if (!file.isDirectory && scanExtension(file.name) !in selectedTypes)
            return ValidationInfo(language.text("The file must match one of the selected extensions.",
                "指定した拡張子のファイルを選択してください。"), target)
        try {
            val globs = excludes.text.split(';').map(String::trim).filter(String::isNotEmpty)
            options = ScanOptions(file, selectedTypes, globs)
        } catch (_: IllegalArgumentException) {
            return ValidationInfo(language.text("Check the exclude glob syntax.", "除外パターンのglob構文を確認してください。"), excludes)
        }
        return null
    }
}

private class ScanResultsDialog(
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
            override fun doAction(event: java.awt.event.ActionEvent?) = chooseBaseline(project, root, result)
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

internal class ScanResultsTable(
    private val results: ScanResultsModel,
    language: DiagnosticLanguage,
    private val open: (ScanResultsModel.Row) -> Unit
) : JBTable(results) {
    private val sorter = TableRowSorter(results)

    init {
        rowSorter = sorter
        autoResizeMode = JTable.AUTO_RESIZE_OFF
        setSelectionMode(ListSelectionModel.SINGLE_SELECTION)
        emptyText.text = language.text("No rows match the filters.", "条件に一致する結果はありません。")
        setDefaultRenderer(Any::class.java, DefaultTableCellRenderer().also { it.putClientProperty("html.disable", true) })
        listOf(205, 65, 155, 160, 110, 400).forEachIndexed { index, width -> columnModel.getColumn(index).preferredWidth = width }
        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "openCspSource")
        actionMap.put("openCspSource", object : AbstractAction() {
            override fun actionPerformed(event: ActionEvent) = openSelectedSource()
        })
        addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(event: MouseEvent) {
                if (event.clickCount == 2 && SwingUtilities.isLeftMouseButton(event)) openRow(rowAtPoint(event.point))
            }
        })
    }

    fun applyFilters(verdict: String?, rule: String?) {
        sorter.rowFilter = results.filter(verdict, rule)
    }

    fun openSelectedSource() = openRow(selectedRow)

    private fun openRow(viewRow: Int) {
        if (viewRow >= 0) open(results.rows[convertRowIndexToModel(viewRow)])
    }
}

internal class ScanResultsModel(result: ScanResult) : AbstractTableModel() {
    companion object {
        const val DIAGNOSTIC_COLUMN = 5
    }

    data class Row(val file: ScanFile, val finding: ScanFinding?) {
        val priority: Int get() = when {
            file.status == ScanFileStatus.INVALID_CONFIG || file.status == ScanFileStatus.FAILED -> 0
            finding?.kind == ScanFindingKind.BLOCKED -> 1
            finding?.kind == ScanFindingKind.ADOPTION -> 2
            finding?.kind == ScanFindingKind.UNKNOWN || file.hiddenUnknown > 0 -> 3
            file.status == ScanFileStatus.EXCLUDED -> 5
            else -> 4
        }

        fun verdict(language: DiagnosticLanguage): String = finding?.kind?.label(language)
            ?: if (file.hiddenUnknown > 0) ScanFindingKind.UNKNOWN.label(language) else file.status.label(language)
    }

    private val language = result.language
    val rows = buildList {
        for (file in result.files) {
            for (finding in file.findings) add(Row(file, finding))
            if (file.findings.isEmpty() || file.hiddenUnknown > 0) add(Row(file, null))
        }
    }.sortedBy { it.priority }
    val verdicts = rows.map { it.verdict(language) }.distinct()
    private val columns = listOf("File" to "ファイル", "Line" to "行", "Verdict" to "判定",
        "Config" to "設定", "Directive" to "ディレクティブ", "Diagnostic" to "診断")

    override fun getColumnCount() = columns.size
    override fun getRowCount() = rows.size
    override fun getColumnName(column: Int) = columns[column].let { (english, japanese) -> language.text(english, japanese) }
    override fun getColumnClass(columnIndex: Int): Class<*> = if (columnIndex == 1) Int::class.javaObjectType else String::class.java

    override fun getValueAt(rowIndex: Int, columnIndex: Int): Any? {
        val row = rows[rowIndex]
        val (file, finding) = row
        return when (columnIndex) {
            0 -> file.path
            1 -> finding?.line
            2 -> row.verdict(language)
            3 -> file.configuration
            4 -> finding?.directive
            DIAGNOSTIC_COLUMN -> finding?.message ?: file.error ?: file.hiddenUnknownSummary(language)
            else -> null
        }
    }

    fun filter(verdict: String?, rule: String?): RowFilter<ScanResultsModel, Int>? {
        if (verdict == null && rule == null) return null
        return object : RowFilter<ScanResultsModel, Int>() {
            override fun include(entry: Entry<out ScanResultsModel, out Int>): Boolean {
                val row = rows[entry.identifier]
                return (verdict == null || row.verdict(language) == verdict) && (rule == null || row.finding?.rule == rule)
            }
        }
    }
}
