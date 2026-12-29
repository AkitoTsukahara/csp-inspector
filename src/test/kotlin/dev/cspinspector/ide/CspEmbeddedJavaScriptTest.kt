package dev.cspinspector.ide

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
import dev.cspinspector.ide.inspection.CspJavaScriptInspection
import dev.cspinspector.ide.scan.CspScanRunner
import dev.cspinspector.ide.settings.CspPreferences
import dev.cspinspector.ide.settings.DiagnosticLanguagePreference
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant

class CspEmbeddedJavaScriptTest : HeavyPlatformTestCase() {
    fun testHtml() = checkTemplate("html")

    fun testBladeWhenInstalled() {
        if (java.lang.Boolean.getBoolean("csp.fixture.blade")) checkTemplate("blade.php")
    }

    private fun checkTemplate(extension: String) {
        val blade = extension == "blade.php"
        val base = Path.of(requireNotNull(project.basePath))
        val folder = Files.createDirectories(base.resolve("restricted"))
        val fixtures = Path.of("src/test/testData/template-javascript")
        val html = Files.readString(fixtures.resolve("embedded.html"))
        val source = if (blade) {
            "{{-- <script>eval('comment')</script> --}}\n@if (\$show)\n$html@endif\n" +
                "<script>{{ \$generated }}; eval('rendered');</script>\n"
        } else html
        val basename = "embedded.$extension"
        val path = "restricted/$basename"
        Files.writeString(folder.resolve(basename), source)
        Files.writeString(folder.resolve("excluded.$extension"), source)
        Files.writeString(base.resolve("allowed.$extension"), source)
        Files.copy(fixtures.resolve(CONFIG_FILENAME), folder.resolve(CONFIG_FILENAME))
        Files.writeString(base.resolve(CONFIG_FILENAME),
            """{"origin":"https://allowed.test","policy":"script-src 'unsafe-inline' 'unsafe-eval' https:; connect-src https:"}""")
        val root = requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base))
        root.refresh(false, true)
        PsiTestUtil.addContentRoot(module, root)

        fun scan(relative: String) = CspScanRunner.scanFile(project,
            requireNotNull(root.findFileByRelativePath(relative)), relative, DiagnosticLanguage.ENGLISH)

        val scanned = scan(path)
        assertEquals(ScanFileStatus.POLICY, scanned.status)
        assertEquals("restricted/$CONFIG_FILENAME", scanned.configuration)
        assertEquals(ScanFileStatus.EXCLUDED, scan("restricted/excluded.$extension").status)
        assertTrue(scan("allowed.$extension").findings.none { it.rule in rules })
        val findings = scanned.findings.filter { it.rule in rules }
        val lineShift = if (blade) 2 else 0
        val positions = listOf(
            Triple("CSP004", 5, 18), Triple("CSP004", 7, 29), Triple("CSP005", 8, 25),
            Triple("CSP006", 9, 5), Triple("CSP014", 10, 5), Triple("CSP014", 12, 5),
            Triple("CSP004", 15, 23)
        ).map { (rule, line, column) -> Triple(rule, line + lineShift, column) }
        assertEquals(positions, findings.map { Triple(it.rule, it.line, it.column) })
        assertEquals(List(5) { FindingKind.BLOCKED } + listOf(FindingKind.UNKNOWN, FindingKind.BLOCKED),
            findings.map { it.kind })

        val fixture = IdeaTestFixtureFactory.getFixtureFactory().createCodeInsightFixtureForExistingProject(project)
        val previous = CspPreferences.read()
        fixture.setUp()
        try {
            CspPreferences.write(CspPreferences(DiagnosticLanguagePreference.ENGLISH))
            fixture.enableInspections(CspHtmlInspection(), CspJavaScriptInspection())
            fixture.configureFromExistingVirtualFile(requireNotNull(root.findFileByRelativePath(path)))
            val document = fixture.editor.document
            val editorFindings = fixture.doHighlighting().filter { it.description?.substringBefore(':') in rules }
                .map { info ->
                    val line = document.getLineNumber(info.startOffset)
                    Diagnostic(line + 1, info.startOffset - document.getLineStartOffset(line) + 1,
                        info.description.orEmpty(), info.severity)
                }
            assertEquals(findings.map {
                Diagnostic(it.line, it.column, it.message,
                    if (it.kind == FindingKind.UNKNOWN) HighlightSeverity.WEAK_WARNING else HighlightSeverity.WARNING)
            }, editorFindings)
        } finally {
            CspPreferences.write(previous)
            fixture.tearDown()
        }

        val report = ScanResult(".", setOf(extension), "test", DiagnosticLanguage.ENGLISH, Instant.EPOCH, listOf(scanned))
        for (format in ScanReportFormat.entries) {
            val output = base.resolve("report.${format.extension}")
            CspScanReport.save(output, report, format)
            val text = Files.readString(output)
            assertFalse(text.contains("template-secret"))
            assertFalse(text.contains("private-fixture-url"))
            assertFalse(text.contains(base.toString()))
            assertTrue(text.contains(path))
            when (format) {
                ScanReportFormat.HTML -> findings.forEach {
                    assertTrue(text.contains("<td>${it.rule}</td><td>${it.line}:${it.column}</td>"))
                }
                ScanReportFormat.JSON -> assertEquals(findings, CspPreviousReportReader.read(text.reader())
                    .files.single().findings.filter { it.rule in rules })
                ScanReportFormat.SARIF -> findings.forEach {
                    assertTrue(Regex("\"startLine\": ${it.line},\\s+\"startColumn\": ${it.column}\\b").containsMatchIn(text))
                }
            }
        }
    }

    private data class Diagnostic(val line: Int, val column: Int, val message: String, val severity: HighlightSeverity)
    private val rules = setOf("CSP004", "CSP005", "CSP006", "CSP014")
}
