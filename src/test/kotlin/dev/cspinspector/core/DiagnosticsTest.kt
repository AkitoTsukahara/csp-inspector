package dev.cspinspector.core

import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

class DiagnosticsTest {
    private val blocked = Decision(Verdict.BLOCKED, "script-src", "blocked")
    private val unknown = Decision(Verdict.UNKNOWN, "script-src", "unknown")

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
            assertNull(presentDiagnostic(rule, Decision(Verdict.ALLOWED, "script-src", "allowed"),
                false, true, language, true))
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
            InspectorConfig.parse("""{"policy":"script-src 'none'","policy":"script-src 'nonce-secret'"}""")
        }
        assertEquals("Duplicate configuration field: policy", e.message)
        assertEquals("設定項目が重複しています: policy", e.problem.message(DiagnosticLanguage.JAPANESE, e.field))
        assertFalse(ConfigProblem.DUPLICATE_FIELD.message(DiagnosticLanguage.JAPANESE, "secret").contains("secret"))
    }
}
