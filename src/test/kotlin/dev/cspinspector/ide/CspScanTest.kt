package dev.cspinspector.ide

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.cspinspector.application.i18n.DiagnosticLanguage
import dev.cspinspector.application.scan.ScanFileStatus
import dev.cspinspector.application.finding.FindingKind
import dev.cspinspector.ide.inspection.CspHtmlInspection
import dev.cspinspector.ide.scan.CspScanRunner
import dev.cspinspector.ide.settings.CspPreferences
import dev.cspinspector.ide.settings.DiagnosticLanguagePreference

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
            val scan = CspScanRunner.scanFile(project, psi.virtualFile, "index.html", DiagnosticLanguage.ENGLISH)
            assertEquals(ScanFileStatus.ADOPTION, scan.status)
            val finding = scan.findings.single()
            assertEquals(FindingKind.ADOPTION, finding.kind)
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
        val scan = CspScanRunner.scanFile(project, file, "sample.txt", DiagnosticLanguage.JAPANESE)
        assertEquals(ScanFileStatus.FAILED, scan.status)
        assertTrue(scan.findings.isEmpty())
        assertEquals(0, scan.hiddenUnknown)
        assertEquals("IDEが認識したファイル形式にはCSP検査が対応していません。ファイル形式の関連付けと言語プラグインを確認してください。", scan.error)
    }
}
