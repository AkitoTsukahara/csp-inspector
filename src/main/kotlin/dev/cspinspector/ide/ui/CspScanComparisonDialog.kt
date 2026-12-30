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
import dev.cspinspector.adapter.i18n.label
import dev.cspinspector.adapter.i18n.message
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
        .withTitle(language.message("compare.select.previous.csp.inspector.json.report"))
    FileChooser.chooseFiles(descriptor, project, root) { files ->
        val file = files.singleOrNull() ?: return@chooseFiles
        if (project.isDisposed || !file.isInLocalFileSystem) return@chooseFiles
        object : Task.Backgroundable(project, language.message("compare.comparing.csp.scans"), true) {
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
                    language.message("compare.the.selected.report.uses.an.unsupported")
                else language.message("compare.could.not.read.a.csp.inspector")
                Messages.showErrorDialog(project, message, "CSP Inspector")
            }
        }.queue()
    }
}

private class ScanComparisonDialog(project: Project, private val current: ScanResult, private val result: ScanComparison) :
    DialogWrapper(project, true, IdeModalityType.MODELESS) {
    private val language = current.language

    init {
        title = language.message("compare.csp.inspector.scan.comparison")
        setCancelButtonText(language.message("compare.close"))
        init()
    }

    override fun createActions(): Array<Action> = arrayOf(cancelAction)

    override fun createCenterPanel(): JComponent {
        val counts = result.entries.groupingBy { it.change }.eachCount()
        val summary = ScanChange.entries.joinToString(" · ") { "${changeLabel(it)} ${counts[it] ?: 0}" }
        val dates = language.message("compare.previous.0.current.1", result.previousStarted, current.started)
        val header = FormBuilder.createFormBuilder().addComponent(JBLabel(summary)).addComponent(JBLabel(dates))
        if (result.conditions.isNotEmpty()) {
            header.addComponent(JBLabel(language.message("compare.scan.conditions.differ.see.scan.conditions")))
        }
        if (result.limitedConditions) {
            header.addComponent(JBLabel(language.message("compare.the.previous.report.does.not.record")))
        }

        val tabs = JTabbedPane().apply {
            addTab(language.message("compare.findings"), findingsTable())
            addTab(language.message("compare.by.file"), groupedTable(language.message("compare.file"), result.entries.groupBy { it.path }))
            addTab(language.message("compare.by.rule"), groupedTable(language.message("compare.rule"), result.entries.groupBy { it.rule }))
            addTab(language.message("compare.scan.conditions"), conditionsTable())
        }
        return JPanel(BorderLayout(0, 8)).apply {
            preferredSize = Dimension(960, 440)
            add(header.panel, BorderLayout.NORTH)
            add(tabs, BorderLayout.CENTER)
        }
    }

    private fun findingsTable(): JComponent = table(
        listOf(language.message("compare.change"), language.message("compare.file"), language.message("compare.rule"),
            language.message("compare.previous.position"), language.message("compare.current.position"), language.message("compare.details")),
        result.entries.map { entry ->
            listOf(changeLabel(entry.change), entry.path, entry.rule, position(entry.previous), position(entry.current),
                entry.reason?.let {
                    val reason = reasonLabel(it)
                    val side = when {
                        it == IncompleteScan.AMBIGUOUS_MATCH -> null
                        entry.previous == null -> language.message("compare.previous.scan")
                        else -> language.message("compare.current.scan")
                    }
                    if (side == null) reason else "$side — $reason"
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
        if (result.conditions.isEmpty()) return JBLabel(language.message("compare.no.recorded.differences"))
        return table(
            listOf(language.message("compare.condition"), language.message("compare.file"), language.message("compare.previous"), language.message("compare.current")),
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
    private fun changeLabel(change: ScanChange): String = when (change) {
        ScanChange.NEW -> language.message("compare.new")
        ScanChange.RESOLVED -> language.message("compare.resolved")
        ScanChange.CONTINUED -> language.message("compare.continued")
        ScanChange.UNCONFIRMED -> language.message("compare.unconfirmed")
    }

    private fun reasonLabel(reason: IncompleteScan): String = when (reason) {
        IncompleteScan.OUTSIDE_SCOPE -> language.message("compare.outside.the.scan.scope")
        IncompleteScan.NOT_LISTED -> language.message("compare.file.absent.from.the.scan")
        IncompleteScan.EXCLUDED -> language.message("compare.file.excluded")
        IncompleteScan.INVALID_CONFIG -> language.message("compare.invalid.configuration")
        IncompleteScan.FAILED -> language.message("compare.inspection.failed")
        IncompleteScan.UNKNOWN -> language.message("compare.indeterminate.findings")
        IncompleteScan.AMBIGUOUS_MATCH -> language.message("compare.finding.positions.changed")
    }

    private fun conditionLabel(change: ConditionChange): String = when (change) {
        ConditionChange.SCOPE -> language.message("compare.scope")
        ConditionChange.EXTENSIONS -> language.message("compare.extensions")
        ConditionChange.EXCLUSIONS -> language.message("compare.exclusion.patterns.changed.count")
        ConditionChange.PLUGIN_VERSION -> language.message("compare.plugin.version")
        ConditionChange.FILE_STATUS -> language.message("compare.file.status")
        ConditionChange.CONFIGURATION -> language.message("compare.applied.configuration")
        ConditionChange.MODIFIED_AT -> language.message("compare.configuration.modification.time")
        ConditionChange.REPORT_UNKNOWN -> language.message("compare.show.indeterminate.findings")
    }

    private fun conditionValue(change: ConditionChange, value: String?): String = when {
        value == null -> "—"
        change == ConditionChange.FILE_STATUS -> ScanFileStatus.valueOf(value).label(language)
        change == ConditionChange.REPORT_UNKNOWN -> if (value == "true") language.message("compare.on") else language.message("compare.off")
        else -> value
    }
}
