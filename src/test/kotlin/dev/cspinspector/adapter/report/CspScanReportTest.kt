package dev.cspinspector.adapter.report

import dev.cspinspector.application.i18n.DiagnosticLanguage
import dev.cspinspector.application.scan.ScanFile
import dev.cspinspector.application.scan.ScanFileStatus
import dev.cspinspector.application.scan.ScanFinding
import dev.cspinspector.application.finding.FindingKind
import dev.cspinspector.application.scan.ScanResult
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.time.Instant
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CspScanReportTest {
    @get:Rule val folder = TemporaryFolder()

    private val result = ScanResult("examples/<script>", setOf("html"), "test", DiagnosticLanguage.JAPANESE,
        Instant.EPOCH, listOf(
            ScanFile("examples/a<&.html", ScanFileStatus.POLICY, "examples/csp-inspector.json", listOf(
                ScanFinding("CSP002", 2, 9, FindingKind.BLOCKED, "script-src-attr", "指摘 <script> & \"quoted\"")),
                hiddenUnknown = 2),
            ScanFile("examples/excluded.html", ScanFileStatus.EXCLUDED),
            ScanFile("examples/unreadable.html", ScanFileStatus.FAILED, error = "読み込み失敗")
        ))

    @Test fun exportsEscapedLocalizedDetailsAndAccurateCounts() {
        val path = folder.root.toPath().resolve("report.html")
        CspScanReport.save(path, result)
        val html = Files.readString(path)
        assertTrue(html.contains("<html lang=\"ja\">"))
        assertTrue(html.contains("examples/a&lt;&amp;.html"))
        assertTrue(html.contains("指摘 &lt;script&gt; &amp; &quot;quoted&quot;"))
        assertTrue(html.contains("examples/csp-inspector.json"))
        assertTrue(html.contains("検査済み 1 · 指摘 1 · 判定不能 2 · 除外 1 · 失敗 1"))
        assertTrue(html.contains("検査エラーあり"))
        assertTrue(html.contains("script-src-attr"))
        assertFalse(html.contains("<script>"))
        assertFalse(html.contains("file://"))
        assertFalse(html.contains("https://"))
    }

    @Test fun suggestsAvailableTimestampedNamesForEachFormat() {
        val directory = folder.root.toPath()
        val started = Instant.parse("2026-12-30T02:35:49.123Z")
        val stem = "csp-inspector-report-20261230-023549Z"
        for (format in ScanReportFormat.entries) {
            fun suggest() = CspScanReport.suggestedFileName(directory, started, format)
            val first = "$stem.${format.extension}"
            val second = "$stem-2.${format.extension}"
            assertEquals(first, suggest())
            CspScanReport.save(directory.resolve(first), result, format)
            assertEquals(second, suggest())
            CspScanReport.save(directory.resolve(second), result, format)
            assertEquals("$stem-3.${format.extension}", suggest())
        }
    }

    @Test fun skipsPendingWritesAndOtherExistingDirectoryEntries() {
        val directory = folder.root.toPath()
        val nested = folder.newFolder("other").toPath()
        val stem = "csp-inspector-report-19700101-000000Z"
        Files.createDirectory(directory.resolve("$stem.html"))
        val pending = setOf(directory.resolve("$stem-2.html"))
        assertEquals("$stem-3.html", CspScanReport.suggestedFileName(directory, result.started, ScanReportFormat.HTML, pending))
        assertEquals("$stem.html", CspScanReport.suggestedFileName(nested, result.started, ScanReportFormat.HTML, pending))
    }

    @Test fun preservesAnExistingReport() {
        val path = folder.newFile("report.html").toPath()
        Files.writeString(path, "previous report")
        assertThrows(FileAlreadyExistsException::class.java) { CspScanReport.save(path, result) }
        assertEquals("previous report", Files.readString(path))
    }
}
