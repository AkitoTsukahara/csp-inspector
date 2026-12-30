package dev.cspinspector.ide

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.testFramework.HeavyPlatformTestCase
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.fixtures.IdeaTestFixtureFactory
import dev.cspinspector.adapter.report.CspScanReport
import dev.cspinspector.adapter.report.ScanReportFormat
import dev.cspinspector.adapter.report.json.CspPreviousReportReader
import dev.cspinspector.application.config.CONFIG_FILENAME
import dev.cspinspector.application.finding.FindingKind
import dev.cspinspector.application.i18n.DiagnosticLanguage
import dev.cspinspector.application.scan.ScanResult
import dev.cspinspector.ide.inspection.CspHtmlInspection
import dev.cspinspector.ide.scan.CspScanRunner
import dev.cspinspector.ide.settings.CspPreferences
import dev.cspinspector.ide.settings.DiagnosticLanguagePreference
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant

class CspStrictDynamicTest : HeavyPlatformTestCase() {
    fun testStaticScriptVerdictsMatchEditorAndReports() {
        val base = Path.of(requireNotNull(project.basePath))
        val data = Path.of("src/test/testData/strict-dynamic")
        val source = Files.readAllLines(data.resolve("index.html"))
        Files.createDirectories(base)
        for (name in listOf("index.html", CONFIG_FILENAME)) Files.copy(data.resolve(name), base.resolve(name))
        val root = requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base))
        root.refresh(false, true)
        PsiTestUtil.addContentRoot(module, root)
        val html = requireNotNull(root.findChild("index.html"))
        val expectedBlocked = listOf(5, 6, 8)
        val expectedUnknown = listOf(9, 10, 11, 12, 13, 17)

        val fixture = IdeaTestFixtureFactory.getFixtureFactory().createCodeInsightFixtureForExistingProject(project)
        val previous = CspPreferences.read()
        fixture.setUp()
        try {
            fixture.enableInspections(CspHtmlInspection())
            fixture.configureFromExistingVirtualFile(html)
            for (language in DiagnosticLanguage.entries) {
                val preference = DiagnosticLanguagePreference.valueOf(language.name)
                CspPreferences.write(CspPreferences(preference))
                DaemonCodeAnalyzer.getInstance(project).restart("CSP Inspector test preference changed")
                val scanned = CspScanRunner.scanFile(project, html, html.name, language)
                val findings = scanned.findings
                val blocked = findings.filter { it.kind == FindingKind.BLOCKED }
                assertEquals(expectedBlocked, blocked.map { it.line })
                assertTrue(blocked.all { it.message.contains("strict-dynamic") })
                assertEquals(expectedUnknown, findings.filter { it.kind == FindingKind.UNKNOWN }.map { it.line })
                assertTrue(findings.all { it.rule == "CSP009" && it.directive == "script-src-elem" })
                assertTrue(findings.all { it.column == source[it.line - 1].indexOf("src=") + 1 })
                val document = fixture.editor.document
                val editor = fixture.doHighlighting().filter { it.description?.startsWith("CSP009:") == true }
                assertEquals(findings.map { it.message }, editor.map { it.description })
                assertEquals(findings.map {
                    if (it.kind == FindingKind.BLOCKED) HighlightSeverity.WARNING else HighlightSeverity.WEAK_WARNING
                }, editor.map { it.severity })
                assertEquals(findings.map { document.getLineStartOffset(it.line - 1) + it.column - 1 },
                    editor.map { it.startOffset })

                val result = ScanResult(".", setOf("html"), "test", language, Instant.EPOCH, listOf(scanned))
                for (format in ScanReportFormat.entries) {
                    val output = base.resolve("strict-${language.name}.${format.extension}")
                    CspScanReport.save(output, result, format)
                    val text = Files.readString(output)
                    assertFalse(text.contains("SampleNonce"))
                    assertFalse(text.contains("cdn.example.test"))
                    if (format == ScanReportFormat.JSON) {
                        assertEquals(findings, CspPreviousReportReader.read(text.reader()).files.single().findings)
                    } else if (format == ScanReportFormat.HTML) {
                        assertEquals(findings.size, Regex("<td>CSP009</td>").findAll(text).count())
                    }
                }
            }
        } finally {
            CspPreferences.write(previous)
            fixture.tearDown()
        }
    }
}
