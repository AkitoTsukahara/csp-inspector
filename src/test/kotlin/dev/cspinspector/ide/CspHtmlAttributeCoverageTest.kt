package dev.cspinspector.ide

import com.google.gson.JsonParser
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
import dev.cspinspector.application.scan.ScanFileStatus
import dev.cspinspector.application.scan.ScanResult
import dev.cspinspector.ide.inspection.CspHtmlInspection
import dev.cspinspector.ide.scan.CspScanRunner
import dev.cspinspector.ide.settings.CspPreferences
import dev.cspinspector.ide.settings.DiagnosticLanguagePreference
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant

class CspHtmlAttributeCoverageTest : HeavyPlatformTestCase() {
    fun testHtmlAttributeCoverageMatchesEditorAndReports() {
        val base = Path.of(requireNotNull(project.basePath))
        val restricted = Files.createDirectories(base.resolve("restricted"))
        val data = Path.of("src/test/testData/html-attributes")
        val source = Files.readString(data.resolve("attributes.html"))
        Files.writeString(restricted.resolve("attributes.html"), source)
        Files.writeString(restricted.resolve("excluded.html"), source)
        Files.writeString(base.resolve("allowed.html"), source)
        Files.copy(data.resolve(CONFIG_FILENAME), restricted.resolve(CONFIG_FILENAME))
        Files.writeString(base.resolve(CONFIG_FILENAME),
            """{"policy":"script-src-attr 'unsafe-inline'; script-src-elem 'unsafe-inline'; frame-src 'none'"}""")
        val root = requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base))
        root.refresh(false, true)
        PsiTestUtil.addContentRoot(module, root)

        fun scan(path: String) = CspScanRunner.scanFile(project,
            requireNotNull(root.findFileByRelativePath(path)), path, DiagnosticLanguage.ENGLISH)

        assertEquals(ScanFileStatus.EXCLUDED, scan("restricted/excluded.html").status)
        assertTrue(scan("allowed.html").findings.isEmpty())
        val path = "restricted/attributes.html"
        val scanned = scan(path)
        assertEquals(ScanFileStatus.POLICY, scanned.status)
        assertEquals("restricted/$CONFIG_FILENAME", scanned.configuration)
        val findings = scanned.findings
        val positions = listOf(
            Triple("CSP002", 4, "onpageshow"),
            Triple("CSP002", 5, "onbeforetoggle"),
            Triple("CSP002", 6, "onscrollend"),
            Triple("CSP002", 7, "onloadedmetadata"),
            Triple("CSP002", 7, "onwaiting"),
            Triple("CSP002", 8, "onclick"),
            Triple("CSP002", 9, "onload"),
            Triple("CSP003", 13, "href"),
            Triple("CSP003", 14, "href"),
            Triple("CSP003", 15, "src"),
            Triple("CSP003", 17, "action"),
            Triple("CSP003", 18, "formaction"),
            Triple("CSP003", 21, "formaction"),
            Triple("CSP003", 29, "href"),
            Triple("CSP003", 31, "href"),
            Triple("CSP003", 32, "href"),
            Triple("CSP003", 36, "href"),
            Triple("CSP003", 37, "href")
        ).map { (rule, line, name) ->
            Triple(rule, line, source.lineSequence().elementAt(line - 1).indexOf("$name=") + 1)
        }
        assertEquals(positions, findings.map { Triple(it.rule, it.line, it.column) })
        assertEquals(positions.map { (_, line, _) -> if (line == 29) FindingKind.UNKNOWN else FindingKind.BLOCKED },
            findings.map { it.kind })
        assertTrue(findings.all { it.directive == if (it.rule == "CSP002") "script-src-attr" else "script-src-elem" })

        val fixture = IdeaTestFixtureFactory.getFixtureFactory().createCodeInsightFixtureForExistingProject(project)
        val previous = CspPreferences.read()
        fixture.setUp()
        try {
            CspPreferences.write(CspPreferences(DiagnosticLanguagePreference.ENGLISH))
            fixture.enableInspections(CspHtmlInspection())
            fixture.configureFromExistingVirtualFile(requireNotNull(root.findFileByRelativePath(path)))
            val document = fixture.editor.document
            val editor = fixture.doHighlighting().filter { it.description?.startsWith("CSP0") == true }.map {
                val line = document.getLineNumber(it.startOffset)
                val column = it.startOffset - document.getLineStartOffset(line) + 1
                Diagnostic(line + 1, column, it.description.orEmpty(), it.severity)
            }
            assertEquals(findings.map {
                Diagnostic(it.line, it.column, it.message,
                    if (it.kind == FindingKind.UNKNOWN) HighlightSeverity.WEAK_WARNING else HighlightSeverity.WARNING)
            }, editor)
        } finally {
            CspPreferences.write(previous)
            fixture.tearDown()
        }

        val result = ScanResult(".", setOf("html"), "test", DiagnosticLanguage.ENGLISH, Instant.EPOCH, listOf(scanned))
        for (format in ScanReportFormat.entries) {
            val output = base.resolve("report.${format.extension}")
            CspScanReport.save(output, result, format)
            val text = Files.readString(output)
            assertTrue(text.contains(path))
            assertFalse(text.contains("void(0)"))
            assertFalse(text.contains("{{ destination }}"))
            when (format) {
                ScanReportFormat.HTML -> findings.forEach {
                    assertTrue(text.contains("<td>${it.rule}</td><td>${it.line}:${it.column}</td>"))
                }
                ScanReportFormat.JSON -> assertEquals(findings,
                    CspPreviousReportReader.read(text.reader()).files.single().findings)
                ScanReportFormat.SARIF -> {
                    val run = JsonParser.parseString(text).asJsonObject.getAsJsonArray("runs")[0].asJsonObject
                    val actual = run.getAsJsonArray("results").map {
                        val result = it.asJsonObject
                        val region = result.getAsJsonArray("locations")[0].asJsonObject
                            .getAsJsonObject("physicalLocation").getAsJsonObject("region")
                        Triple(result["ruleId"].asString, region["startLine"].asInt, region["startColumn"].asInt)
                    }
                    assertEquals(positions, actual)
                }
            }
        }
    }

    private data class Diagnostic(val line: Int, val column: Int, val message: String, val severity: HighlightSeverity)
}
