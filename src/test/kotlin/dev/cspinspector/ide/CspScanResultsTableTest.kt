package dev.cspinspector.ide

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.cspinspector.adapter.i18n.label
import dev.cspinspector.application.i18n.DiagnosticLanguage
import dev.cspinspector.application.scan.ScanFile
import dev.cspinspector.application.scan.ScanFileStatus
import dev.cspinspector.application.scan.ScanFinding
import dev.cspinspector.application.scan.ScanFindingKind
import dev.cspinspector.application.scan.ScanResult
import dev.cspinspector.ide.ui.ScanResultsModel
import dev.cspinspector.ide.ui.ScanResultsTable
import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent
import java.time.Instant
import javax.swing.KeyStroke

class CspScanResultsTableTest : BasePlatformTestCase() {
    private val language = DiagnosticLanguage.JAPANESE

    fun testFailuresAndFindingsAreFirstAndFiltersCanBeCombined() {
        val model = ScanResultsModel(result())
        val table = ScanResultsTable(model, language) {}
        assertEquals(listOf("broken.html", "z.html", "a.html", "z.html", "clean.html", "excluded.html"),
            (0 until table.rowCount).map { table.getValueAt(it, 0) })

        table.applyFilters(ScanFindingKind.UNKNOWN.label(language), null)
        assertEquals(1, table.rowCount)
        assertEquals("非表示の判定不能 2 件", table.getValueAt(0, 5))

        table.applyFilters(ScanFindingKind.ADOPTION.label(language), "CSP001")
        assertEquals(1, table.rowCount)
        assertEquals("a.html", table.getValueAt(0, 0))
        table.applyFilters(ScanFindingKind.ADOPTION.label(language), "CSP007")
        assertEquals(0, table.rowCount)

        table.applyFilters(null, null)
        assertEquals(6, table.rowCount)
    }

    fun testEnterAndDoubleClickUseTheSourcePositionAfterSortingAndFiltering() {
        val opened = mutableListOf<Triple<String, Int?, Int?>>()
        val table = ScanResultsTable(ScanResultsModel(result()), language) { row ->
            opened.add(Triple(row.file.path, row.finding?.line, row.finding?.column))
        }
        table.setSize(900, 200)
        table.doLayout()
        table.applyFilters(null, "CSP001")
        table.rowSorter.toggleSortOrder(0)

        val enter = KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0)
        val action = table.actionMap.get(table.inputMap.get(enter))
        action.actionPerformed(ActionEvent(table, ActionEvent.ACTION_PERFORMED, null))
        assertTrue(opened.isEmpty())

        table.setRowSelectionInterval(0, 0)
        action.actionPerformed(ActionEvent(table, ActionEvent.ACTION_PERFORMED, null))
        val cell = table.getCellRect(1, 0, true)
        table.dispatchEvent(MouseEvent(table, MouseEvent.MOUSE_CLICKED, 0L, 0,
            cell.x + 2, cell.y + 2, 2, false, MouseEvent.BUTTON1))
        assertEquals(listOf(Triple("a.html", 6, 3), Triple("z.html", 9, 4)), opened)
    }

    private fun result() = ScanResult(".", setOf("html"), "test", language, Instant.EPOCH, listOf(
        ScanFile("excluded.html", ScanFileStatus.EXCLUDED),
        ScanFile("clean.html", ScanFileStatus.POLICY),
        ScanFile("a.html", ScanFileStatus.ADOPTION,
            findings = listOf(ScanFinding("CSP001", 6, 3, ScanFindingKind.ADOPTION, "script-src", "Adoption"))),
        ScanFile("z.html", ScanFileStatus.POLICY, hiddenUnknown = 2,
            findings = listOf(ScanFinding("CSP001", 9, 4, ScanFindingKind.BLOCKED, "script-src", "Blocked"))),
        ScanFile("broken.html", ScanFileStatus.FAILED, error = "Failed")
    ))
}
