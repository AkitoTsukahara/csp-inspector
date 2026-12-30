package dev.cspinspector.ide.ui

import dev.cspinspector.adapter.i18n.hiddenUnknownSummary
import dev.cspinspector.adapter.i18n.label
import dev.cspinspector.adapter.i18n.message
import dev.cspinspector.application.i18n.DiagnosticLanguage
import dev.cspinspector.application.scan.ScanFile
import dev.cspinspector.application.scan.ScanFileStatus
import dev.cspinspector.application.scan.ScanFinding
import dev.cspinspector.application.finding.FindingKind
import dev.cspinspector.application.scan.ScanResult
import javax.swing.RowFilter
import javax.swing.table.AbstractTableModel

internal class ScanResultsModel(result: ScanResult) : AbstractTableModel() {
    companion object {
        const val DIAGNOSTIC_COLUMN = 5
    }

    data class Row(val file: ScanFile, val finding: ScanFinding?) {
        val priority: Int get() = when {
            file.status == ScanFileStatus.INVALID_CONFIG || file.status == ScanFileStatus.FAILED -> 0
            finding?.accepted == true -> 4
            finding?.kind == FindingKind.BLOCKED -> 1
            finding?.kind == FindingKind.ADOPTION -> 2
            finding?.kind == FindingKind.UNKNOWN || file.hiddenUnknown > 0 -> 3
            file.status == ScanFileStatus.EXCLUDED -> 5
            else -> 4
        }

        fun verdict(language: DiagnosticLanguage): String = finding?.label(language)
            ?: if (file.hiddenUnknown > 0) FindingKind.UNKNOWN.label(language) else file.status.label(language)
    }

    private val language = result.language
    val rows = buildList {
        for (file in result.files) {
            for (finding in file.findings) add(Row(file, finding))
            if (file.findings.isEmpty() || file.hiddenUnknown > 0) add(Row(file, null))
        }
    }.sortedBy { it.priority }
    val verdicts = rows.map { it.verdict(language) }.distinct()
    private val columns = listOf("column.file", "column.line", "column.verdict", "column.config", "column.directive", "column.diagnostic")

    override fun getColumnCount() = columns.size
    override fun getRowCount() = rows.size
    override fun getColumnName(column: Int) = language.message(columns[column])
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
