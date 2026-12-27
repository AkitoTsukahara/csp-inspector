package dev.cspinspector.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PolicyDiagnosticsTest {
    private val embedding = "base-uri 'none'; frame-ancestors 'self'"

    @Test fun duplicateIsLocatedAtTheIgnoredOccurrence() {
        val input = " ; SCRIPT-SRC 'self';\n\t script-src 'unsafe-eval'; $embedding"
        val policy = Policy.parse(input)
        val finding = PolicyDiagnostics.inspect(policy).single()
        assertEquals(PolicyRule.DUPLICATE, finding.rule)
        assertEquals(PolicyFindingKind.CONFIGURATION, finding.kind)
        assertEquals(input.indexOf("script-src"), finding.range!!.first)
        assertEquals("script-src", input.substring(finding.range))
        assertEquals(listOf("'self'"), policy.effective(ResourceKind.EVAL)?.sources)
    }

    @Test fun mixedNoneIsReportedForSourceListsAndNeverEchoesSources() {
        val finding = inspect("default-src 'none' https://secret.example; $embedding").single()
        assertEquals(PolicyRule.MIXED_NONE, finding.rule)
        assertTrue(finding.message(DiagnosticLanguage.ENGLISH).contains("default-src"))
        assertFalse(finding.message(DiagnosticLanguage.ENGLISH).contains("secret.example"))
        assertTrue(inspect("default-src 'none'; object-src; trusted-types 'none' custom; $embedding").isEmpty())
    }

    @Test fun unsafeEvalUsesScriptThenDefaultAndIgnoresElementOverrides() {
        assertEquals("default-src", inspect("default-src 'UNSAFE-EVAL'; script-src-elem 'none'; $embedding").single().directive)
        assertEquals("script-src", inspect("script-src 'unsafe-eval'; script-src-elem 'none'; $embedding").single().directive)
        assertTrue(inspect("default-src 'unsafe-eval'; script-src 'none'; script-src-elem 'unsafe-eval'; $embedding").isEmpty())
    }

    @Test fun unsafeInlineUsesTheEffectiveScriptElementAndAttributeLists() {
        val finding = inspect("default-src 'unsafe-inline'; script-src-elem 'none'; $embedding").single()
        assertEquals(PolicyRule.UNSAFE_INLINE, finding.rule)
        assertEquals("default-src", finding.directive)
        assertEquals(PolicyFindingKind.REVIEW, finding.kind)
        assertTrue(inspect("script-src 'unsafe-inline'; script-src-elem 'none'; script-src-attr 'none'; $embedding").isEmpty())
        assertTrue(inspect("style-src 'unsafe-inline'; $embedding").isEmpty())
    }

    @Test fun nonceHashAndStrictDynamicSuppressUnsafeInline() {
        for (suppressor in listOf("'nonce-privateToken'", "'sha256-RGF0YQ=='", "'strict-dynamic'")) {
            assertTrue(inspect("script-src 'unsafe-inline' $suppressor; $embedding").isEmpty())
        }
    }

    @Test fun unknownInlineDoesNotEchoTheNonceCandidate() {
        val finding = inspect("script-src 'unsafe-inline' 'nonce-{{PRIVATE}}'; $embedding").single()
        assertEquals(PolicyRule.UNSAFE_INLINE, finding.rule)
        assertEquals(PolicyFindingKind.UNKNOWN, finding.kind)
        assertTrue(finding.message(DiagnosticLanguage.JAPANESE).contains("判定不能"))
        assertFalse(finding.message(DiagnosticLanguage.JAPANESE).contains("PRIVATE"))
    }

    @Test fun baseAndFramingDoNotUseDefaultSrcAsFallback() {
        val findings = inspect("default-src 'none'; custom-name 'none'; CUSTOM-NAME example.test")
        assertEquals(listOf(PolicyRule.MISSING_BASE_URI, PolicyRule.MISSING_FRAME_ANCESTORS), findings.map { it.rule })
        assertTrue(findings.all { it.range == null && it.kind == PolicyFindingKind.REVIEW })
        assertTrue(inspect("default-src 'none'; $embedding").isEmpty())
    }

    private fun inspect(text: String) = PolicyDiagnostics.inspect(Policy.parse(text))
}
