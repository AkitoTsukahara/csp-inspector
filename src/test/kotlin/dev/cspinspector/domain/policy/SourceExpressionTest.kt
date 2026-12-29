package dev.cspinspector.domain.policy

import dev.cspinspector.domain.evaluation.EvaluationReason
import dev.cspinspector.domain.evaluation.ExternalResource
import dev.cspinspector.domain.evaluation.PolicyEvaluator
import dev.cspinspector.domain.evaluation.ResourceKind
import dev.cspinspector.domain.evaluation.UnknownReason
import dev.cspinspector.domain.evaluation.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceExpressionTest {
    @Test fun parsesSourceTypesInOrderWithoutChangingTheirText() {
        val raw = "'SeLf' 'NONCE-AbCd' 'SHA256-Qw==' HTTPS: https://*.example.test:*/assets/ * 'future-value'"
        val directive = Policy.parse("script-src $raw").directives.getValue("script-src")
        assertEquals(raw.split(' '), directive.sources)
        assertEquals(
            listOf(
                SourceExpression.Keyword(SourceKeyword.SELF),
                SourceExpression.Nonce("AbCd"),
                SourceExpression.Hash("SHA-256", "Qw=="),
                SourceExpression.Scheme("https"),
                SourceExpression.Host("https", "*.example.test", SourcePort.Any, "/assets/"),
                SourceExpression.Wildcard,
                SourceExpression.Unsupported
            ),
            directive.entries.map(SourceEntry::expression)
        )
    }

    @Test fun preservesUncertainExpressionsAndLetsAMatchingSourceDecide() {
        val url = ExternalResource(ResourceKind.SCRIPT_ELEMENT, "https://assets.example.test/js/app.js")
        val uncertain = PolicyEvaluator(Policy.parse("script-src https://other.example.test/invalid%"))
            .evaluateExternal(url)
        assertEquals(Verdict.UNKNOWN, uncertain.verdict)
        assertEquals(UnknownReason.SOURCE_EXPRESSION, uncertain.reason)

        val allowed = PolicyEvaluator(Policy.parse("script-src https://other.example.test/invalid% https://assets.example.test/js/"))
            .evaluateExternal(url)
        assertEquals(Verdict.ALLOWED, allowed.verdict)
        assertEquals(EvaluationReason.URL_ALLOWED, allowed.reason)

        val blocked = PolicyEvaluator(Policy.parse("script-src https://assets.example.test:8443/js/"))
            .evaluateExternal(url)
        assertEquals(Verdict.BLOCKED, blocked.verdict)
        assertEquals(EvaluationReason.URL_BLOCKED, blocked.reason)
    }

    @Test fun retainsReviewHintsForIncompleteAuthorizationTokens() {
        assertTrue(SourceExpressionParser.parse("nonce-Qw==").possiblyUnquoted)
        assertTrue(SourceExpressionParser.parse("'nonce-?'").looksLikeAuthorization)
        assertEquals(SourceExpression.Unsupported, SourceExpressionParser.parse("'nonce-?'").expression)
    }
}
