package dev.cspinspector.ide

import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.psi.PsiDocumentManager
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.cspinspector.core.CONFIG_FILENAME
import dev.cspinspector.core.DiagnosticLanguagePreference

class CspPolicyInspectionTest : BasePlatformTestCase() {
    fun testWarningsAnchorToDecodedDirectiveNames() = withLanguage(DiagnosticLanguagePreference.ENGLISH) {
        val slash = '\\'
        val text = """{"policy":"default-src 'none';${slash}n script-src 'unsafe-eval'; ${slash}u0073cript-src 'self'; object-src 'none' https://hidden.example; base-uri 'none'"}"""
        myFixture.configureByText(CONFIG_FILENAME, text)
        val warnings = findings().associateBy { it.description!!.substringBefore(' ') }
        assertEquals(setOf("CSPP001", "CSPP002", "CSPP003", "CSPP006"), warnings.keys)
        val duplicate = warnings.getValue("CSPP001")
        assertEquals(HighlightSeverity.WARNING, duplicate.severity)
        assertEquals("${slash}u0073cript-src", text.substring(duplicate.startOffset, duplicate.endOffset))
        val review = warnings.getValue("CSPP003")
        assertEquals(HighlightSeverity.WEAK_WARNING, review.severity)
        assertEquals("script-src", text.substring(review.startOffset, review.endOffset))
        assertFalse(warnings.getValue("CSPP002").description!!.contains("hidden.example"))
        val missing = warnings.getValue("CSPP006")
        assertEquals("\"policy\"", text.substring(missing.startOffset, missing.endOffset))
    }

    fun testUnknownIsHiddenByDefaultAndLocalizedWhenEnabled() = withLanguage(DiagnosticLanguagePreference.JAPANESE) {
        val policy = "script-src 'unsafe-inline' 'nonce-{{PRIVATE}}'; base-uri 'none'; frame-ancestors 'none'"
        myFixture.configureByText(CONFIG_FILENAME, """{"policy":"$policy"}""")
        assertTrue(findings().isEmpty())
        val document = myFixture.editor.document
        WriteCommandAction.runWriteCommandAction(project) {
            document.setText("""{"policy":"$policy","reportUnknown":true}""")
        }
        PsiDocumentManager.getInstance(project).commitDocument(document)
        val finding = findings().single()
        assertEquals(HighlightSeverity.WEAK_WARNING, finding.severity)
        assertTrue(finding.description!!.contains("判定不能"))
        assertFalse(finding.description!!.contains("PRIVATE"))
    }

    fun testSpellingSuggestionsHighlightEscapedTokensWithoutEchoingValues() =
        withLanguage(DiagnosticLanguagePreference.ENGLISH) {
            val text = """{"policy":"scr\u0070t-src 'self'; script-src\tse\u006cf nonce-PrivateNonce; base-uri 'none'; frame-ancestors 'self'"}"""
            myFixture.configureByText(CONFIG_FILENAME, text)
            val warnings = findings().sortedBy { it.startOffset }
            assertEquals(listOf("CSPP007", "CSPP008", "CSPP008"), warnings.map { it.description!!.substringBefore(' ') })
            assertEquals(listOf("scr\\u0070t-src", "se\\u006cf", "nonce-PrivateNonce"),
                warnings.map { text.substring(it.startOffset, it.endOffset) })
            assertTrue(warnings.all { it.severity == HighlightSeverity.WEAK_WARNING })
            assertTrue(warnings.none { it.description!!.contains("PrivateNonce") })
        }

    fun testOtherJsonAndInvalidConfigurationsAreLeftToTheirExistingInspections() =
        withLanguage(DiagnosticLanguagePreference.ENGLISH) {
            myFixture.configureByText("example.json", """{"policy":"default-src 'unsafe-eval'"}""")
            assertTrue(findings().isEmpty())
            myFixture.configureByText(CONFIG_FILENAME, """{"policy":"default-src 'unsafe-eval'","reportUnknown":"yes"}""")
            assertTrue(findings().isEmpty())
        }

    private fun withLanguage(preference: DiagnosticLanguagePreference, assertions: () -> Unit) {
        val previous = CspPreferences.read()
        try {
            CspPreferences.write(CspPreferences(preference))
            myFixture.enableInspections(CspPolicyInspection())
            assertions()
        } finally {
            CspPreferences.write(previous)
        }
    }

    private fun findings() = myFixture.doHighlighting().filter { it.description?.startsWith("CSPP") == true }
}
