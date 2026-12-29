package dev.cspinspector.ide

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.util.Computable
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.testFramework.HeavyPlatformTestCase
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.fixtures.IdeaTestFixtureFactory
import dev.cspinspector.adapter.report.CspScanReport
import dev.cspinspector.adapter.report.ScanReportFormat
import dev.cspinspector.adapter.report.json.CspPreviousReportReader
import dev.cspinspector.application.config.CONFIG_FILENAME
import dev.cspinspector.application.i18n.DiagnosticLanguage
import dev.cspinspector.application.scan.ScanFileStatus
import dev.cspinspector.application.scan.ScanFindingKind
import dev.cspinspector.ide.extract.CspSourceAnalysis
import dev.cspinspector.ide.inspection.CspHtmlInspection
import dev.cspinspector.ide.inspection.CspJavaScriptInspection
import dev.cspinspector.ide.scan.CspScanRunner
import dev.cspinspector.ide.scan.ScanOptions
import dev.cspinspector.ide.settings.CspPreferences
import dev.cspinspector.ide.settings.DiagnosticLanguagePreference
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Callable

class CspBladeInspectionTest : HeavyPlatformTestCase() {
    fun testBladeEditorScanAndReportsUseSameFindingsWhenLanguageSupportIsInstalled() {
        val base = Path.of(requireNotNull(project.basePath))
        val views = Files.createDirectories(base.resolve("views"))
        val fixtures = Path.of("src/test/testData/blade")
        val code = Files.readString(fixtures.resolve("sample.blade.php"))
        Files.copy(fixtures.resolve(CONFIG_FILENAME), views.resolve(CONFIG_FILENAME))
        Files.writeString(views.resolve("sample.blade.php"), code)
        Files.copy(fixtures.resolve("inline-body.blade.php"), views.resolve("inline-body.blade.php"))
        Files.writeString(views.resolve("excluded.blade.php"), code)
        Files.writeString(views.resolve("ordinary.php"), code)
        Files.writeString(base.resolve("control.html"), """<button onclick="run()">Control</button>""")
        val root = requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base))
        root.refresh(false, true)
        PsiTestUtil.addContentRoot(module, root)

        val extensions = CspSourceAnalysis.scanExtensions()
        val indicator = EmptyProgressIndicator()
        val scan = CspScanRunner(project, root, DiagnosticLanguage.ENGLISH)
        val result = PlatformTestUtil.waitForFuture(ApplicationManager.getApplication().executeOnPooledThread(Callable {
            ProgressManager.getInstance().runProcess(
                Computable { scan.run(ScanOptions(root, extensions, emptyList()), "fixture", indicator) }, indicator)
        }))
        if (!java.lang.Boolean.getBoolean("csp.fixture.blade")) {
            assertFalse("blade.php" in extensions)
            assertEquals(listOf("control.html"), result.files.map { it.path })
            assertEquals(ScanFindingKind.ADOPTION, result.files.single().findings.single().kind)
            return
        }

        assertTrue("Blade plugin fixture must load", "blade.php" in extensions)
        assertEquals(listOf("control.html", "views/excluded.blade.php", "views/inline-body.blade.php", "views/sample.blade.php"),
            result.files.map { it.path })
        assertEquals(ScanFileStatus.EXCLUDED, result.files[1].status)
        val inline = result.files[2]
        assertEquals(ScanFileStatus.POLICY, inline.status)
        assertEquals(listOf(
            Triple(1, "CSP001", ScanFindingKind.BLOCKED),
            Triple(2, "CSP007", ScanFindingKind.BLOCKED),
            Triple(3, "CSP001", ScanFindingKind.UNKNOWN),
            Triple(4, "CSP007", ScanFindingKind.UNKNOWN),
        ), inline.findings.map { Triple(it.line, it.rule, it.kind) })
        val file = result.files[3]
        assertEquals(ScanFileStatus.POLICY, file.status)
        assertEquals("views/$CONFIG_FILENAME", file.configuration)
        assertEquals(
            listOf(1 to "CSP001", 2 to "CSP002", 2 to "CSP008", 3 to "CSP007", 5 to "CSP009", 17 to "CSP009"),
            file.findings.filter { it.kind == ScanFindingKind.BLOCKED }.map { it.line to it.rule }
        )
        assertEquals(
            listOf(6 to "CSP009", 7 to "CSP002", 8 to "CSP008", 9 to "CSP001", 10 to "CSP001",
                11 to "CSP010", 12 to "CSP003", 19 to "CSP001", 20 to "CSP001"),
            file.findings.filter { it.kind == ScanFindingKind.UNKNOWN }.map { it.line to it.rule }
        )
        assertEquals(0, file.hiddenUnknown)

        val fixture = IdeaTestFixtureFactory.getFixtureFactory().createCodeInsightFixtureForExistingProject(project)
        val previous = CspPreferences.read()
        fixture.setUp()
        try {
            CspPreferences.write(CspPreferences(DiagnosticLanguagePreference.ENGLISH))
            fixture.enableInspections(CspHtmlInspection(), CspJavaScriptInspection())
            fixture.configureFromExistingVirtualFile(requireNotNull(root.findFileByRelativePath(file.path)))
            val diagnostics = fixture.doHighlighting().filter { it.description?.startsWith("CSP0") == true }.map {
                val line = fixture.editor.document.getLineNumber(it.startOffset)
                Triple(line + 1, it.startOffset - fixture.editor.document.getLineStartOffset(line) + 1, it.description)
            }
            assertEquals(file.findings.map { Triple(it.line, it.column, it.message) }.toSet(), diagnostics.toSet())
            assertEquals(file.findings.size, diagnostics.size)
        } finally {
            CspPreferences.write(previous)
            fixture.tearDown()
        }

        for (format in ScanReportFormat.entries) {
            val output = base.resolve("report.${format.extension}")
            CspScanReport.save(output, result, format)
            val exported = Files.readString(output)
            if (format == ScanReportFormat.JSON) {
                val baseline = CspPreviousReportReader.read(exported.reader())
                assertEquals(result.extensions, baseline.extensions)
                assertEquals(result.files.map { it.path }, baseline.files.map { it.path })
            }
            for (metadata in listOf("views/sample.blade.php", "blade.php", "CSP001", "default-src")) {
                assertTrue("${format.name} missing $metadata", exported.contains(metadata))
            }
            for (privateValue in listOf("fixture-code-sentinel", "fixture-url-sentinel", "fixture-dynamic-sentinel",
                "fixture-nonce", "blocked.example", base.toString())) {
                assertFalse("${format.name} exposed $privateValue", exported.contains(privateValue))
            }
        }
    }
}
