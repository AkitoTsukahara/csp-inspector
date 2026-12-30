package dev.cspinspector.core

import dev.cspinspector.adapter.config.ConfigValidationException
import dev.cspinspector.adapter.config.GsonConfigParser
import dev.cspinspector.adapter.i18n.message
import dev.cspinspector.application.config.ConfigProblem
import dev.cspinspector.application.i18n.DiagnosticLanguage
import dev.cspinspector.domain.evaluation.Decision
import dev.cspinspector.domain.evaluation.EvaluationReason
import dev.cspinspector.domain.evaluation.ExternalResource
import dev.cspinspector.domain.evaluation.PolicyEvaluator
import dev.cspinspector.domain.evaluation.ResourceKind
import dev.cspinspector.domain.evaluation.UnknownReason
import dev.cspinspector.domain.evaluation.Verdict
import dev.cspinspector.domain.policy.Policy
import dev.cspinspector.domain.rule.CspRule
import dev.cspinspector.ide.inspection.DiagnosticEmphasis
import dev.cspinspector.ide.inspection.presentDiagnostic
import dev.cspinspector.ide.settings.DiagnosticLanguagePreference
import java.net.URI
import java.util.Locale
import org.junit.Assert.*
import org.junit.Test

class DiagnosticsTest {
    private val blocked = Decision(Verdict.BLOCKED, "script-src", EvaluationReason.INLINE_BLOCKED)
    private val unknown = Decision(Verdict.UNKNOWN, "script-src", UnknownReason.RENDERED_MARKUP)

    @Test fun blockedDiagnosticsKeepRuleAndDirectiveInBothLanguages() {
        val en = presentDiagnostic(CspRule.INLINE_EVENT_HANDLER, blocked, false, false,
            DiagnosticLanguage.ENGLISH, false)!!
        val ja = presentDiagnostic(CspRule.INLINE_EVENT_HANDLER, blocked, false, false,
            DiagnosticLanguage.JAPANESE, false)!!
        assertEquals("CSP002: Inline event handler not allowed by script-src", en.message)
        assertEquals("CSP002: インラインイベントハンドラ は script-src で許可されていません", ja.message)
        assertEquals(DiagnosticEmphasis.WARNING, en.emphasis)
        assertEquals(en.emphasis, ja.emphasis)
    }

    @Test fun adoptionCandidateIsExplicitAndEmphasisCanBeRaised() {
        val rule = CspRule.INLINE_SCRIPT
        val weak = presentDiagnostic(rule, blocked, true, false, DiagnosticLanguage.ENGLISH, false)!!
        val emphasized = presentDiagnostic(rule, blocked, true, false, DiagnosticLanguage.ENGLISH, true)!!
        assertTrue(weak.message.contains("no project policy configured"))
        assertEquals(weak.message, emphasized.message)
        assertEquals(DiagnosticEmphasis.WEAK_WARNING, weak.emphasis)
        assertEquals(DiagnosticEmphasis.WARNING, emphasized.emphasis)
    }

    @Test fun unknownNeverBecomesAWarningAndAllowedIsNotReported() {
        val rule = CspRule.INLINE_SCRIPT
        for (language in DiagnosticLanguage.entries) {
            assertNull(presentDiagnostic(rule, unknown, false, false, language, true))
            assertEquals(DiagnosticEmphasis.WEAK_WARNING,
                presentDiagnostic(rule, unknown, true, true, language, true)!!.emphasis)
            assertNull(presentDiagnostic(rule, Decision(Verdict.ALLOWED, "script-src", EvaluationReason.UNSAFE_INLINE),
                false, true, language, true))
        }
    }

    @Test fun urlGuidanceUsesTheActualMissingContextAndOmitsTheSource() {
        val policy = Policy.parse("script-src 'self'")
        val relative = ExternalResource(ResourceKind.SCRIPT_ELEMENT, "private.js?token=hidden")
        val withoutOrigin = PolicyEvaluator(policy)
        val decision = withoutOrigin.evaluateExternal(relative)
        assertEquals(UnknownReason.MISSING_ORIGIN, decision.unknownReason)
        assertEquals(UnknownReason.MISSING_ORIGIN,
            withoutOrigin.evaluateExternal(relative.copy(url = "https://example.test/private.js")).unknownReason)
        assertEquals(UnknownReason.DOCUMENT_BASE, PolicyEvaluator(policy, URI("https://example.test"))
            .evaluateExternal(relative.copy(baseMayDiffer = true)).unknownReason)
        assertEquals(Verdict.ALLOWED, PolicyEvaluator(policy, URI("https://example.test")).evaluateExternal(relative).verdict)
        for (language in DiagnosticLanguage.entries) {
            val message = presentDiagnostic(CspRule.EXTERNAL_SCRIPT, decision, false, true, language, false)!!.message
            assertTrue(message.contains((if (language == DiagnosticLanguage.JAPANESE) "文書のオリジンが未設定" else "Document origin is missing")))
            assertTrue(message.contains((if (language == DiagnosticLanguage.JAPANESE) "origin に指定" else "set origin in csp-inspector.json")))
            assertFalse(message.contains("private.js"))
            assertFalse(message.contains("token=hidden"))
        }
    }

    @Test fun missingAndUnknownPreferencesFollowIdeLanguage() {
        assertEquals(DiagnosticLanguagePreference.IDE, DiagnosticLanguagePreference.fromStored(null))
        assertEquals(DiagnosticLanguagePreference.IDE, DiagnosticLanguagePreference.fromStored("unsupported"))
    }

    @Test fun followsJapaneseIdeLanguageIncludingRegionalVariants() {
        val preference = DiagnosticLanguagePreference.IDE
        assertEquals(DiagnosticLanguage.JAPANESE, preference.resolve(Locale.JAPANESE))
        assertEquals(DiagnosticLanguage.JAPANESE, preference.resolve(Locale.JAPAN))
    }

    @Test fun fallsBackToEnglishForOtherIdeLanguages() {
        for (locale in listOf(Locale.US, Locale.KOREAN, Locale.ROOT)) {
            assertEquals(DiagnosticLanguage.ENGLISH, DiagnosticLanguagePreference.IDE.resolve(locale))
        }
    }

    @Test fun explicitOverridesFromOlderVersionsTakePrecedence() {
        assertEquals(DiagnosticLanguage.ENGLISH, DiagnosticLanguagePreference.fromStored("ENGLISH").resolve(Locale.JAPAN))
        assertEquals(DiagnosticLanguage.JAPANESE, DiagnosticLanguagePreference.fromStored("JAPANESE").resolve(Locale.US))
    }

    @Test fun localizedConfigErrorUsesSafeFieldOnly() {
        val e = assertThrows(ConfigValidationException::class.java) {
            GsonConfigParser.parse("""{"policy":"script-src 'none'","policy":"script-src 'nonce-secret'"}""")
        }
        assertEquals("Duplicate configuration field: policy", e.message)
        assertEquals("設定項目が重複しています: policy", e.problem.message(DiagnosticLanguage.JAPANESE, e.field))
        assertFalse(ConfigProblem.DUPLICATE_FIELD.message(DiagnosticLanguage.JAPANESE, "secret").contains("secret"))
    }
}
