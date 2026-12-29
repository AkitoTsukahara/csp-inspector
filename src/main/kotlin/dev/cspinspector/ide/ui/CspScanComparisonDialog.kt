package dev.cspinspector.ide.ui

import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.FormBuilder
import dev.cspinspector.adapter.report.json.CspPreviousReportReader
import dev.cspinspector.adapter.report.json.InvalidPreviousReport
import dev.cspinspector.application.compare.ConditionChange
import dev.cspinspector.application.compare.CspScanComparison
import dev.cspinspector.application.compare.IncompleteScan
import dev.cspinspector.application.compare.ScanChange
import dev.cspinspector.application.compare.ScanChangeEntry
import dev.cspinspector.application.compare.ScanComparison
import dev.cspinspector.application.scan.ScanFileStatus
import dev.cspinspector.application.scan.ScanFinding
import dev.cspinspector.application.scan.ScanResult
import java.awt.BorderLayout
import java.awt.Dimension
import javax.swing.Action
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JTabbedPane
import javax.swing.table.DefaultTableCellRenderer
import javax.swing.table.DefaultTableModel

internal fun choosePreviousReport(project: Project, root: VirtualFile, result: ScanResult) {
    val language = result.language
    val descriptor = FileChooserDescriptorFactory.singleFile().withExtensionFilter("json")
        .withTitle(language.text("Select Previous CSP Inspector JSON Report", "前回のCSP Inspector JSONレポートを選択"))
    FileChooser.chooseFiles(descriptor, project, root) { files ->
        val file = files.singleOrNull() ?: return@chooseFiles
        if (project.isDisposed || !file.isInLocalFileSystem) return@chooseFiles
        object : Task.Backgroundable(project, language.text("Comparing CSP scans", "CSPスキャン結果を比較中"), true) {
            private lateinit var comparison: ScanComparison

            override fun run(indicator: ProgressIndicator) {
                val previous = file.inputStream.bufferedReader(Charsets.UTF_8).use {
                    CspPreviousReportReader.read(it, indicator::checkCanceled)
                }
                comparison = CspScanComparison.compare(previous, result, indicator::checkCanceled)
            }

            override fun onSuccess() {
                if (!project.isDisposed) ScanComparisonDialog(project, result, comparison).show()
            }

            override fun onThrowable(error: Throwable) {
                if (project.isDisposed) return
                val message = if ((error as? InvalidPreviousReport)?.unsupportedSchema == true)
                    language.text("The selected report uses an unsupported JSON schema version.",
                        "選択したレポートのJSONスキーマ版には対応していません。")
                else language.text("Could not read a CSP Inspector JSON report from the selected file.",
                    "選択したファイルからCSP InspectorのJSONレポートを読み込めません。")
                Messages.showErrorDialog(project, message, "CSP Inspector")
            }
        }.queue()
    }
}

private class ScanComparisonDialog(project: Project, private val current: ScanResult, private val result: ScanComparison) :
    DialogWrapper(project, true, IdeModalityType.MODELESS) {
    private val language = current.language

    init {
        title = label("CSP Inspector Scan Comparison", "CSP Inspector スキャン結果の比較")
        setCancelButtonText(label("Close", "閉じる"))
        init()
    }

    override fun createActions(): Array<Action> = arrayOf(cancelAction)

    override fun createCenterPanel(): JComponent {
        val counts = result.entries.groupingBy { it.change }.eachCount()
        val summary = ScanChange.entries.joinToString(" · ") { "${changeLabel(it)} ${counts[it] ?: 0}" }
        val dates = label(
            "Previous ${result.previousStarted} → Current ${current.started}",
            "前回 ${result.previousStarted} → 今回 ${current.started}"
        )
        val header = FormBuilder.createFormBuilder().addComponent(JBLabel(summary)).addComponent(JBLabel(dates))
        if (result.conditions.isNotEmpty()) {
            header.addComponent(JBLabel(label("Scan conditions differ. See Scan conditions.",
                "スキャン条件に違いがあります。「スキャン条件」を確認してください。")))
        }
        if (result.limitedConditions) {
            header.addComponent(JBLabel(label("The previous report does not record exclusion filters or configuration metadata.",
                "前回のレポートには除外パターンや設定ファイルの変更情報がありません。")))
        }

        val tabs = JTabbedPane().apply {
            addTab(label("Findings", "指摘"), findingsTable())
            addTab(label("By file", "ファイル別"), groupedTable(label("File", "ファイル"), result.entries.groupBy { it.path }))
            addTab(label("By rule", "ルール別"), groupedTable(label("Rule", "ルール"), result.entries.groupBy { it.rule }))
            addTab(label("Scan conditions", "スキャン条件"), conditionsTable())
        }
        return JPanel(BorderLayout(0, 8)).apply {
            preferredSize = Dimension(960, 440)
            add(header.panel, BorderLayout.NORTH)
            add(tabs, BorderLayout.CENTER)
        }
    }

    private fun findingsTable(): JComponent = table(
        listOf(label("Change", "分類"), label("File", "ファイル"), label("Rule", "ルール"),
            label("Previous position", "前回の位置"), label("Current position", "今回の位置"), label("Details", "詳細")),
        result.entries.map { entry ->
            listOf(changeLabel(entry.change), entry.path, entry.rule, position(entry.previous), position(entry.current),
                entry.reason?.let {
                    val side = if (entry.previous == null) label("Previous scan", "前回の検査") else label("Current scan", "今回の検査")
                    "$side — ${reasonLabel(it)}"
                } ?: (entry.current ?: entry.previous)?.kind?.label(language).orEmpty())
        },
        listOf(105, 190, 70, 112, 112, 330)
    )

    private fun groupedTable(firstColumn: String, groups: Map<String, List<ScanChangeEntry>>): JComponent = table(
        listOf(firstColumn) + ScanChange.entries.map(::changeLabel),
        groups.toSortedMap().map { (key, group) ->
            val counts = group.groupingBy { it.change }.eachCount()
            listOf(key) + ScanChange.entries.map { counts[it] ?: 0 }
        }
    )

    private fun conditionsTable(): JComponent {
        if (result.conditions.isEmpty()) return JBLabel(label("No recorded differences.", "記録された条件に差はありません。"))
        return table(
            listOf(label("Condition", "項目"), label("File", "ファイル"), label("Previous", "前回"), label("Current", "今回")),
            result.conditions.map {
                listOf(conditionLabel(it.change), it.path.orEmpty(),
                    conditionValue(it.change, it.previous), conditionValue(it.change, it.current))
            },
            listOf(245, 220, 205, 205)
        )
    }

    private fun table(columns: List<String>, rows: List<List<Any>>, widths: List<Int> = emptyList()): JComponent {
        val model = object : DefaultTableModel(columns.toTypedArray(), 0) {
            override fun isCellEditable(row: Int, column: Int) = false
            override fun getColumnClass(columnIndex: Int): Class<*> =
                rows.firstOrNull()?.get(columnIndex)?.javaClass ?: String::class.java
        }
        rows.forEach { model.addRow(it.toTypedArray()) }
        val component = JBTable(model).apply {
            autoCreateRowSorter = true
            setDefaultRenderer(Any::class.java, DefaultTableCellRenderer().also { it.putClientProperty("html.disable", true) })
            widths.forEachIndexed { index, width -> columnModel.getColumn(index).preferredWidth = width }
        }
        return JBScrollPane(component)
    }

    private fun position(finding: ScanFinding?): String = finding?.let { "${it.line}:${it.column}" } ?: "—"
    private fun label(english: String, japanese: String) = language.text(english, japanese)

    private fun changeLabel(change: ScanChange): String = when (change) {
        ScanChange.NEW -> label("New", "新規")
        ScanChange.RESOLVED -> label("Resolved", "解消")
        ScanChange.CONTINUED -> label("Continued", "継続")
        ScanChange.UNCONFIRMED -> label("Unconfirmed", "比較不能")
    }

    private fun reasonLabel(reason: IncompleteScan): String = when (reason) {
        IncompleteScan.OUTSIDE_SCOPE -> label("Outside the scan scope", "スキャン範囲外")
        IncompleteScan.NOT_LISTED -> label("File absent from the scan", "スキャン結果にファイルなし")
        IncompleteScan.EXCLUDED -> label("File excluded", "除外")
        IncompleteScan.INVALID_CONFIG -> label("Invalid configuration", "設定不正")
        IncompleteScan.FAILED -> label("Inspection failed", "検査失敗")
        IncompleteScan.UNKNOWN -> label("Indeterminate findings", "判定不能の指摘あり")
    }

    private fun conditionLabel(change: ConditionChange): String = when (change) {
        ConditionChange.SCOPE -> label("Scope", "スキャン範囲")
        ConditionChange.EXTENSIONS -> label("Extensions", "拡張子")
        ConditionChange.EXCLUSIONS -> label("Exclusion patterns changed (count)", "除外パターン変更（件数）")
        ConditionChange.PLUGIN_VERSION -> label("Plugin version", "プラグイン版")
        ConditionChange.FILE_STATUS -> label("File status", "ファイルの検査状況")
        ConditionChange.CONFIGURATION -> label("Applied configuration", "適用した設定")
        ConditionChange.MODIFIED_AT -> label("Configuration modification time", "設定ファイルの更新日時")
        ConditionChange.REPORT_UNKNOWN -> label("Show indeterminate findings", "判定不能の表示")
    }

    private fun conditionValue(change: ConditionChange, value: String?): String = when {
        value == null -> "—"
        change == ConditionChange.FILE_STATUS -> ScanFileStatus.valueOf(value).label(language)
        change == ConditionChange.REPORT_UNKNOWN -> if (value == "true") label("On", "オン") else label("Off", "オフ")
        else -> value
    }
}
