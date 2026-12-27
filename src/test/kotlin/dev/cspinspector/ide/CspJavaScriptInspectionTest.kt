package dev.cspinspector.ide

import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.cspinspector.core.DiagnosticLanguage
import dev.cspinspector.core.DiagnosticLanguagePreference

class CspJavaScriptInspectionTest : BasePlatformTestCase() {
    override fun setUp() {
        super.setUp()
        myFixture.enableInspections(CspJavaScriptInspection())
    }

    fun testJavaScriptEditorAndScanAgreeOnStringCompilation() = checkFindings("script.js", """
        eval("void 0");
        new Function("return 1");
        Function();
        setTimeout(("void 0"), 1);
        setInterval("void 0", 2);
        setTimeout(() => {}, 1);
        eval(123);
        handler.eval("void 0");
    """.trimIndent(), listOf("CSP004", "CSP005", "CSP005", "CSP006", "CSP006"))

    fun testTypeScriptEditorAndScanIgnoreShadowedFunctionsAndHideUnknowns() = checkFindings("script.ts", """
        eval("void 0");
        new Function("return 1");
        setTimeout("void 0", 1);
        function simulate(eval: (input: string) => void): void {
            eval("local declaration");
        }
        function dynamic(source: string): void {
            eval(source);
            new Function(source);
            setInterval(source, 1);
        }
    """.trimIndent(), listOf("CSP004", "CSP005", "CSP006"), unknown = 3)

    private fun checkFindings(name: String, text: String, rules: List<String>, unknown: Int = 0) {
        val previous = CspPreferences.read()
        try {
            CspPreferences.write(CspPreferences(DiagnosticLanguagePreference.ENGLISH))
            val file = myFixture.configureByText(name, text)
            val scan = CspScan.scanFile(project, file.virtualFile, name, DiagnosticLanguage.ENGLISH)
            assertEquals(ScanFileStatus.BASELINE, scan.status)
            assertEquals(rules, scan.findings.map { it.rule })
            assertEquals(unknown, scan.hiddenUnknown)
            assertTrue(scan.findings.all { it.kind == ScanFindingKind.ADOPTION && it.directive == "script-src" })
            val editor = myFixture.doHighlighting().filter { it.description?.startsWith("CSP00") == true }
            assertEquals(scan.findings.map { it.message }, editor.map { it.description })
            assertTrue(editor.all { it.severity == HighlightSeverity.WEAK_WARNING })
        } finally {
            CspPreferences.write(previous)
        }
    }
}
