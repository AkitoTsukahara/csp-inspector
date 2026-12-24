package dev.cspinspector.ide

import com.intellij.testFramework.fixtures.BasePlatformTestCase

class CspHtmlInspectionTest : BasePlatformTestCase() {
    fun testBaselineWarnsAboutHandlerButNotDataScript() {
        myFixture.enableInspections(CspHtmlInspection())
        myFixture.configureByText("index.html", """
            <html><body>
            <button <weak_warning descr="CSP002: Inline event handler may prevent strict CSP adoption">onclick="save()"</weak_warning>>Save</button>
            <script type="application/json">{"a": 1}</script>
            </body></html>
        """.trimIndent())
        myFixture.checkHighlighting(false, false, true)
    }

    fun testStyleAttribute() {
        myFixture.enableInspections(CspHtmlInspection())
        myFixture.configureByText("index.html", """
            <html><body><div <weak_warning descr="CSP008: Inline style attribute may prevent strict CSP adoption">style="color:red"</weak_warning>>Text</div></body></html>
        """.trimIndent())
        myFixture.checkHighlighting(false, false, true)
    }
}
