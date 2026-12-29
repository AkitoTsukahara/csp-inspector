package dev.cspinspector.ide

import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.testFramework.HeavyPlatformTestCase
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.fixtures.IdeaTestFixtureFactory
import dev.cspinspector.application.config.CONFIG_FILENAME
import dev.cspinspector.application.i18n.DiagnosticLanguage
import dev.cspinspector.application.scan.ScanFileStatus
import dev.cspinspector.application.finding.FindingKind
import dev.cspinspector.ide.inspection.CspJavaScriptInspection
import dev.cspinspector.ide.scan.CspScanRunner
import dev.cspinspector.ide.settings.CspPreferences
import dev.cspinspector.ide.settings.DiagnosticLanguagePreference
import java.nio.file.Files
import java.nio.file.Path

class CspFetchInspectionTest : HeavyPlatformTestCase() {
    fun testJavaScriptReportsResolvedBrowserGlobalsAndHidesUnknown() = verify(
        "browser.js", """{"origin":"https://app.example","policy":"connect-src https://allowed.example; default-src 'none'"}""",
        """
            fetch(("https://blocked.example/private?token=sample"));
            fetch("https:${'\\'}x2f${'\\'}x2fallowed.example/data");
            const path = "/api";
            fetch(path);
            fetch("/api");
            window.fetch("https://blocked.example/qualifier");
            const alias = fetch; alias("https://blocked.example/alias");
            function example(fetch) {
                fetch("https://blocked.example/local");
            }
            function shadow(window) {
                window.fetch("https://blocked.example/local");
            }
        """.trimIndent(),
        listOf(1 to FindingKind.BLOCKED, 6 to FindingKind.BLOCKED), hiddenUnknown = 2, directive = "connect-src"
    )

    fun testTypeScriptReportsFallbackAndDynamicOrInvalidDestinationsSeparately() = verify(
        "client.ts", """{"policy":"default-src 'none'","reportUnknown":true}""",
        """
            fetch('https://blocked.example/data');
            fetch('https://user:password@blocked.example/data');
            function example(request: Request) { fetch(request); }
            function local(fetch: (url: string) => void) {
                fetch("https://blocked.example/local");
            }
            fetch();
        """.trimIndent(),
        listOf(1 to FindingKind.BLOCKED, 2 to FindingKind.UNKNOWN, 3 to FindingKind.UNKNOWN),
        directive = "default-src"
    )

    private fun verify(name: String, config: String, code: String, expected: List<Pair<Int, FindingKind>>,
                       directive: String, hiddenUnknown: Int = 0) {
        val base = Path.of(requireNotNull(project.basePath))
        Files.createDirectories(base)
        Files.writeString(base.resolve(CONFIG_FILENAME), config)
        Files.writeString(base.resolve(name), code)
        val root = requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base))
        root.refresh(false, true)
        PsiTestUtil.addContentRoot(module, root)
        val file = requireNotNull(root.findChild(name))
        val fixture = IdeaTestFixtureFactory.getFixtureFactory().createCodeInsightFixtureForExistingProject(project)
        val previous = CspPreferences.read()
        fixture.setUp()
        try {
            CspPreferences.write(CspPreferences(DiagnosticLanguagePreference.ENGLISH))
            fixture.enableInspections(CspJavaScriptInspection())
            fixture.configureFromExistingVirtualFile(file)
            val scan = CspScanRunner.scanFile(project, file, name, DiagnosticLanguage.ENGLISH)
            assertEquals(ScanFileStatus.POLICY, scan.status)
            assertEquals(expected, scan.findings.map { it.line to it.kind })
            assertEquals(hiddenUnknown, scan.hiddenUnknown)
            assertTrue(scan.findings.all { it.rule == "CSP014" && it.directive == directive })
            val editor = fixture.doHighlighting().filter { it.description?.startsWith("CSP014:") == true }
            assertEquals(scan.findings.map { it.message }.sorted(), editor.mapNotNull { it.description }.sorted())
            assertTrue(editor.all { code.substring(it.startOffset, it.endOffset) == "fetch" })
            assertEquals(expected.count { it.second == FindingKind.BLOCKED }, editor.count { it.severity == HighlightSeverity.WARNING })
            assertEquals(expected.count { it.second == FindingKind.UNKNOWN }, editor.count { it.severity == HighlightSeverity.WEAK_WARNING })
        } finally {
            CspPreferences.write(previous)
            fixture.tearDown()
        }
    }
}
