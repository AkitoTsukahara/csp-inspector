package dev.cspinspector.core

import dev.cspinspector.adapter.i18n.message
import dev.cspinspector.application.i18n.DiagnosticLanguage
import dev.cspinspector.domain.evaluation.ResourceKind
import dev.cspinspector.domain.policy.Policy
import dev.cspinspector.domain.review.PolicyDiagnostics
import dev.cspinspector.domain.review.PolicyFindingKind
import dev.cspinspector.domain.review.PolicyRule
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

    @Test fun likelyDirectiveTyposSuggestOnlyAKnownName() {
        val text = "scirpt-src 'self'; stle-src 'none'; fenced-frame-src 'none'; webrtc 'block'; $embedding"
        val policy = Policy.parse(text)
        val findings = PolicyDiagnostics.inspect(policy)
        assertEquals(listOf("script-src", "style-src"), findings.map { it.directive })
        assertEquals(listOf("scirpt-src", "stle-src"), findings.map { text.substring(requireNotNull(it.range)) })
        assertTrue(findings.all { it.rule == PolicyRule.POSSIBLE_DIRECTIVE_TYPO && it.kind == PolicyFindingKind.REVIEW })
        assertFalse(findings.first().message(DiagnosticLanguage.ENGLISH).contains("scirpt-src"))
        assertEquals(null, policy.effective(ResourceKind.SCRIPT_ELEMENT))
    }

    @Test fun bareKeywordAndAuthorizationSourcesAreReviewSuggestionsWithoutValues() {
        val text = "  script-src self\tunsafe-eval nonce-PrivateNonce sha256-PrivateDigest; $embedding"
        val findings = inspect(text)
        assertEquals(listOf("self", "unsafe-eval", "nonce-PrivateNonce", "sha256-PrivateDigest"),
            findings.map { text.substring(requireNotNull(it.range)) })
        assertTrue(findings.all { it.rule == PolicyRule.POSSIBLE_UNQUOTED_SOURCE && it.kind == PolicyFindingKind.REVIEW })
        assertTrue(findings.all { finding -> DiagnosticLanguage.entries.none { "Private" in finding.message(it) } })
        assertTrue(inspect("script-src 'self' https://self self.test 'nonce-PrivateNonce'; trusted-types none; $embedding").isEmpty())
        assertEquals(listOf(PolicyRule.DUPLICATE), inspect("script-src 'self'; script-src self; $embedding").map { it.rule })
    }

    private fun inspect(text: String) = PolicyDiagnostics.inspect(Policy.parse(text))
}
