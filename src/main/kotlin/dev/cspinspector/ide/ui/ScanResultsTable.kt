package dev.cspinspector.ide.ui

import com.intellij.ui.table.JBTable
import dev.cspinspector.adapter.i18n.message
import dev.cspinspector.application.i18n.DiagnosticLanguage
import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.AbstractAction
import javax.swing.JTable
import javax.swing.KeyStroke
import javax.swing.ListSelectionModel
import javax.swing.SwingUtilities
import javax.swing.table.DefaultTableCellRenderer
import javax.swing.table.TableRowSorter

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
        emptyText.text = language.message("scan.table.no.rows.match.the.filters")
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
