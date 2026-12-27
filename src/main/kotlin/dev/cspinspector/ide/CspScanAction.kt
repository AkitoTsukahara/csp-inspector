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
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextField
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.FormBuilder
import dev.cspinspector.core.DiagnosticLanguage
import java.awt.BorderLayout
import java.awt.Dimension
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Path
import java.util.Locale
import javax.swing.Action
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JTable
import javax.swing.ListSelectionModel
import javax.swing.table.AbstractTableModel
import javax.swing.table.DefaultTableCellRenderer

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
        val title = language.text("Scanning for CSP conflicts", "CSPの衝突候補を検査中")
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
        if (!file.isDirectory && file.extension?.lowercase(Locale.ROOT) !in selectedTypes)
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
    private val table = JBTable(model).apply {
        autoCreateRowSorter = true
        autoResizeMode = JTable.AUTO_RESIZE_OFF
        setSelectionMode(ListSelectionModel.SINGLE_SELECTION)
        setDefaultRenderer(Any::class.java, DefaultTableCellRenderer().also { it.putClientProperty("html.disable", true) })
        listOf(205, 65, 155, 160, 110, 400).forEachIndexed { index, width -> columnModel.getColumn(index).preferredWidth = width }
    }

    init {
        title = language.text("CSP Inspector Results", "CSP Inspector の検査結果")
        init()
    }

    override fun createCenterPanel(): JComponent {
        val rules = result.byRule.entries.joinToString(" · ") { "${it.key} ${it.value}" }
        val summary = FormBuilder.createFormBuilder().addComponent(JBLabel(result.summary())).apply {
            if (rules.isNotEmpty()) addComponent(JBLabel(rules))
        }.panel
        return JPanel(BorderLayout(0, 8)).apply {
            add(summary, BorderLayout.NORTH)
            add(JBScrollPane(table).apply { preferredSize = Dimension(900, 360) }, BorderLayout.CENTER)
        }
    }

    override fun createActions(): Array<Action> {
        val open = object : DialogWrapperAction(language.text("Open Source", "ソースを開く")) {
            override fun doAction(event: java.awt.event.ActionEvent?) {
                val row = table.selectedRow.takeIf { it >= 0 }?.let { model.rows[table.convertRowIndexToModel(it)] } ?: return
                val file = root.findFileByRelativePath(row.file.path) ?: return
                OpenFileDescriptor(project, file, (row.finding?.line ?: 1) - 1, (row.finding?.column ?: 1) - 1).navigate(true)
            }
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

private class ScanResultsModel(result: ScanResult) : AbstractTableModel() {
    data class Row(val file: ScanFile, val finding: ScanFinding?)

    val rows = result.files.flatMap { file ->
        if (file.findings.isEmpty()) listOf(Row(file, null)) else file.findings.map { Row(file, it) }
    }
    private val language = result.language
    private val columns = listOf("File" to "ファイル", "Line" to "行", "Verdict" to "判定",
        "Config" to "設定", "Directive" to "ディレクティブ", "Diagnostic" to "診断")

    override fun getColumnCount() = columns.size
    override fun getRowCount() = rows.size
    override fun getColumnName(column: Int) = columns[column].let { (english, japanese) -> language.text(english, japanese) }
    override fun getColumnClass(columnIndex: Int): Class<*> = if (columnIndex == 1) Int::class.javaObjectType else String::class.java

    override fun getValueAt(rowIndex: Int, columnIndex: Int): Any? {
        val (file, finding) = rows[rowIndex]
        return when (columnIndex) {
            0 -> file.path
            1 -> finding?.line
            2 -> finding?.kind?.label(language) ?: file.status.label(language)
            3 -> file.configuration
            4 -> finding?.directive
            5 -> finding?.message ?: file.error ?: file.hiddenUnknown.takeIf { it > 0 }?.let {
                language.text("$it hidden unknown findings", "非表示の判定不能 $it 件")
            }
            else -> null
        }
    }
}
