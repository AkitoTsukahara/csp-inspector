package dev.cspinspector.ide

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.cspinspector.core.DiagnosticLanguage
import dev.cspinspector.core.DiagnosticLanguagePreference

class CspScanTest : BasePlatformTestCase() {
    fun testScanFindingsMatchEditorDiagnostics() {
        val oldPreferences = CspPreferences.read()
        try {
            CspPreferences.write(CspPreferences(DiagnosticLanguagePreference.ENGLISH, emphasizeAdoption = true))
            myFixture.enableInspections(CspHtmlInspection())
            val psi = myFixture.configureByText("index.html", """
                <html><body>
                <button onclick="test()">Action</button>
                <script type="application/json">{"data":true}</script>
                </body></html>
            """.trimIndent())
            val scan = CspScan.scanFile(project, psi.virtualFile, "index.html", DiagnosticLanguage.ENGLISH)
            assertEquals(ScanFileStatus.BASELINE, scan.status)
            val finding = scan.findings.single()
            assertEquals(ScanFindingKind.ADOPTION, finding.kind)
            assertEquals(2, finding.line)
            assertEquals(9, finding.column)
            assertEquals(myFixture.doHighlighting().mapNotNull { it.description }.filter { it.startsWith("CSP002:") },
                scan.findings.map { it.message })
        } finally {
            CspPreferences.write(oldPreferences)
        }
    }

    fun testFailedFileIsNotAnUnknownVerdict() {
        val file = myFixture.addFileToProject("sample.txt", "Plain text").virtualFile
        val scan = CspScan.scanFile(project, file, "sample.txt", DiagnosticLanguage.JAPANESE)
        assertEquals(ScanFileStatus.FAILED, scan.status)
        assertTrue(scan.findings.isEmpty())
        assertEquals(0, scan.hiddenUnknown)
        assertEquals("このHTMLファイルを検査できませんでした。", scan.error)
    }
}
