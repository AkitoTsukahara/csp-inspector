package dev.cspinspector.ide

import com.google.gson.JsonParser
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.psi.PsiDocumentManager
import com.intellij.testFramework.HeavyPlatformTestCase
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.fixtures.IdeaTestFixtureFactory
import dev.cspinspector.adapter.report.CspScanReport
import dev.cspinspector.adapter.report.ScanReportFormat
import dev.cspinspector.adapter.report.json.CspPreviousReportReader
import dev.cspinspector.application.compare.CspScanComparison
import dev.cspinspector.application.config.CONFIG_FILENAME
import dev.cspinspector.application.config.acceptanceSourceDigest
import dev.cspinspector.application.i18n.DiagnosticLanguage
import dev.cspinspector.application.scan.ScanResult
import dev.cspinspector.ide.inspection.CspHtmlInspection
import dev.cspinspector.ide.scan.CspScanRunner
import dev.cspinspector.ide.settings.CspPreferences
import dev.cspinspector.ide.settings.DiagnosticLanguagePreference
import dev.cspinspector.ide.ui.ScanResultsModel
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant

class CspAcceptedFindingsTest : HeavyPlatformTestCase() {
    fun testAcceptanceIsScopedToTheReviewedLocationAndSourceSnapshot() {
        val base = Path.of(requireNotNull(project.basePath))
        Files.createDirectories(base)
        val fixturePath = Path.of("src/test/testData/accepted-findings")
        for (name in listOf("index.html", CONFIG_FILENAME)) Files.copy(fixturePath.resolve(name), base.resolve(name))
        Files.copy(fixturePath.resolve("index.html"), base.resolve("copy.html"))
        val root = requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base))
        root.refresh(false, true)
        PsiTestUtil.addContentRoot(module, root)
        val file = requireNotNull(root.findChild("index.html"))
        val copy = requireNotNull(root.findChild("copy.html"))
        val fixture = IdeaTestFixtureFactory.getFixtureFactory().createCodeInsightFixtureForExistingProject(project)
        val previous = CspPreferences.read()
        val language = DiagnosticLanguage.ENGLISH
        fixture.setUp()
        try {
            CspPreferences.write(CspPreferences(DiagnosticLanguagePreference.ENGLISH))
            fixture.enableInspections(CspHtmlInspection())
            fixture.configureFromExistingVirtualFile(file)

            fun scan() = ScanResult(".", setOf("html"), "test", language, Instant.EPOCH,
                listOf(CspScanRunner.scanFile(project, file, file.name, language)))
            fun diagnostics() = fixture.doHighlighting().filter { it.description?.startsWith("CSP002:") == true }

            val reviewed = scan()
            val findings = reviewed.files.single().findings
            assertEquals(listOf(true, false, false), findings.map { it.accepted })
            assertEquals(listOf(2, 3, 4), findings.map { it.line })
            assertEquals(1, reviewed.accepted)
            assertEquals(1, reviewed.unacceptedBlocked)
            assertEquals(1, reviewed.unknown)
            assertEquals(findings.map { it.message }, diagnostics().map { it.description })
            assertEquals(listOf(HighlightSeverity.WEAK_WARNING, HighlightSeverity.WARNING, HighlightSeverity.WEAK_WARNING),
                diagnostics().map { it.severity })
            assertEquals(listOf("Blocked", "Unknown", "Accepted"), ScanResultsModel(reviewed).verdicts)
            assertEquals(0, CspScanRunner.scanFile(project, copy, copy.name, language).findings.count { it.accepted })

            val document = fixture.editor.document
            for (format in ScanReportFormat.entries) {
                val output = base.resolve("reviewed.${format.extension}")
                CspScanReport.save(output, reviewed, format)
                val text = Files.readString(output)
                assertFalse(text.contains("Private review note"))
                assertFalse(text.contains("sampleOne"))
                assertFalse(text.contains(acceptanceSourceDigest(document.immutableCharSequence)))
                when (format) {
                    ScanReportFormat.HTML -> {
                        assertTrue(text.contains("<td>Accepted</td>"))
                        assertTrue(text.contains("1 accepted"))
                    }
                    ScanReportFormat.JSON ->
                        assertEquals(reviewed, CspPreviousReportReader.read(text.reader()))
                    ScanReportFormat.SARIF -> {
                        val results = JsonParser.parseString(text).asJsonObject.getAsJsonArray("runs")[0].asJsonObject
                            .getAsJsonArray("results")
                        val suppression = results[0].asJsonObject.getAsJsonArray("suppressions").single().asJsonObject
                        assertEquals("accepted", suppression["status"].asString)
                        assertEquals("external", suppression["kind"].asString)
                        assertFalse(results[1].asJsonObject.has("suppressions"))
                    }
                }
            }

            WriteCommandAction.runWriteCommandAction(project) { document.insertString(document.textLength, "\n") }
            PsiDocumentManager.getInstance(project).commitDocument(document)
            val changed = scan()
            assertEquals(0, changed.accepted)
            assertEquals(2, changed.unacceptedBlocked)
            assertEquals(HighlightSeverity.WARNING, diagnostics().first().severity)
            assertEquals(2, CspScanComparison.compare(reviewed, changed).entries.count {
                it.previous != null && it.current != null
            })
        } finally {
            CspPreferences.write(previous)
            fixture.tearDown()
        }
    }
}
