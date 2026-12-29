package dev.cspinspector.ide

import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.cspinspector.application.i18n.DiagnosticLanguage
import dev.cspinspector.application.scan.ScanFileStatus
import dev.cspinspector.application.finding.FindingKind
import dev.cspinspector.ide.inspection.CspJavaScriptInspection
import dev.cspinspector.ide.scan.CspScanRunner
import dev.cspinspector.ide.settings.CspPreferences
import dev.cspinspector.ide.settings.DiagnosticLanguagePreference

class CspJavaScriptInspectionTest : BasePlatformTestCase() {
    override fun setUp() {
        super.setUp()
        myFixture.enableInspections(CspJavaScriptInspection())
    }

    fun testJavaScriptEditorAndScanAgreeOnStringCompilation() = checkFindings("script.js", """
        eval("void 0");
        new Function("return 1");
        Function();
        Function(1);
        setTimeout(("void 0"), 1);
        setInterval("void 0", 2);
        eval(`void ${'$'}{1}`);
        setTimeout("void " + value, 1);
        function callback() {}
        setTimeout(callback, 1);
        setTimeout(() => {}, 1);
        eval(123);
        handler.eval("void 0");
        function tag() { return 0; }
        eval(tag`custom result`);
    """.trimIndent(), listOf("CSP004", "CSP005", "CSP005", "CSP005", "CSP006", "CSP006", "CSP004", "CSP006"), unknown = 1)

    fun testTypeScriptEditorAndScanIgnoreShadowedFunctionsAndHideUnknowns() = checkFindings("script.ts", """
        eval("void 0");
        new Function("return 1");
        setTimeout("void 0", 1);
        function simulate(eval: (input: string) => void, Function: (input: number) => void): void {
            eval("local declaration");
            Function(1);
        }
        function dynamic(source: string, mixed: string | number, optional?: string): void {
            eval(source);
            new Function(source);
            setInterval(source, 1);
            eval(mixed);
            eval(optional);
        }
        const body: string = "void 0";
        eval(body);
    """.trimIndent(), listOf("CSP004", "CSP005", "CSP006", "CSP004", "CSP005", "CSP006", "CSP004"), unknown = 2)

    fun testModuleAndCommonJsSourcesUseTheSameInspection() {
        checkFindings("module.mjs", """export const value = eval("void 0");""", listOf("CSP004"))
        checkFindings("module.cjs", """module.exports = Function("return 1");""", listOf("CSP005"))
    }

    fun testJsxAndTsxExpressionsKeepEditorAndScanFindingsAligned() {
        checkFindings("view.jsx", """const view = <span>{eval("void 0")}</span>;""", listOf("CSP004"))
        checkFindings("view.tsx", """const view = <span>{setTimeout("void 0", 1)}</span>;""", listOf("CSP006"))
    }

    fun testResolvedBrowserQualifierIsInspectedAndShadowedQualifierIsSkipped() = checkFindings("browser.ts", """
        self.setTimeout("void 0", 1);
        function simulate(self: { setTimeout: (source: string, delay: number) => void }) {
            self.setTimeout("local", 1);
        }
        ({self: {setTimeout: (source: string) => source}}).self.setTimeout("local");
    """.trimIndent(), listOf("CSP006"))

    fun testProjectDeclarationWithStandardLibraryFilenameIsNotABuiltin() {
        myFixture.addFileToProject("custom/lib.dom.d.ts", """
            export declare const self: { setTimeout: (source: string, delay: number) => void };
        """.trimIndent())
        checkFindings("client.ts", """
            import { self } from "./custom/lib.dom";
            self.setTimeout("project declaration", 1);
        """.trimIndent(), emptyList())
    }

    private fun checkFindings(name: String, text: String, rules: List<String>, unknown: Int = 0) {
        val previous = CspPreferences.read()
        try {
            CspPreferences.write(CspPreferences(DiagnosticLanguagePreference.ENGLISH))
            val file = myFixture.configureByText(name, text)
            val scan = CspScanRunner.scanFile(project, file.virtualFile, name, DiagnosticLanguage.ENGLISH)
            assertEquals(ScanFileStatus.ADOPTION, scan.status)
            assertEquals(rules, scan.findings.map { it.rule })
            assertEquals(unknown, scan.hiddenUnknown)
            assertTrue(scan.findings.all { it.kind == FindingKind.ADOPTION && it.directive == "script-src" })
            val editor = myFixture.doHighlighting().filter { it.description?.startsWith("CSP00") == true }
            assertEquals(scan.findings.map { it.message }, editor.map { it.description })
            assertTrue(editor.all { it.severity == HighlightSeverity.WEAK_WARNING })
        } finally {
            CspPreferences.write(previous)
        }
    }
}
