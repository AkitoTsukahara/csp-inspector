package dev.cspinspector.ide

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.lang.annotation.HighlightSeverity
import dev.cspinspector.core.DiagnosticLanguagePreference

class CspHtmlInspectionTest : BasePlatformTestCase() {
    fun testBaselineWarnsAboutHandlerButNotDataScript() {
        myFixture.enableInspections(CspHtmlInspection())
        myFixture.configureByText("index.html", """
            <html><body>
            <button <weak_warning descr="CSP002: Inline event handler may prevent strict CSP adoption (no project policy configured)">onclick="save()"</weak_warning>>Save</button>
            <script type="application/json">{"a": 1}</script>
            </body></html>
        """.trimIndent())
        myFixture.checkHighlighting(false, false, true)
    }

    fun testStyleAttribute() {
        myFixture.enableInspections(CspHtmlInspection())
        myFixture.configureByText("index.html", """
            <html><body><div <weak_warning descr="CSP008: Inline style attribute may prevent strict CSP adoption (no project policy configured)">style="color:red"</weak_warning>>Text</div></body></html>
        """.trimIndent())
        myFixture.checkHighlighting(false, false, true)
    }
    fun testJapaneseAndOptInWarningEmphasis() {
        val previous = CspPreferences.read()
        try {
            CspPreferences.write(CspPreferences(DiagnosticLanguagePreference.JAPANESE, emphasizeAdoption = true))
            myFixture.enableInspections(CspHtmlInspection())
            myFixture.configureByText("index.html", "<html><body><button onclick=\"save()\">Save</button></body></html>")
            val info = myFixture.doHighlighting().single { it.description?.startsWith("CSP002:") == true }
            assertEquals(HighlightSeverity.WARNING, info.severity)
            assertTrue(info.description!!.contains("プロジェクトのCSP設定なし"))
        } finally {
            CspPreferences.write(previous)
        }
    }
}
