package dev.cspinspector.core

import dev.cspinspector.domain.evaluation.ExternalResource
import dev.cspinspector.domain.evaluation.InlineResource
import dev.cspinspector.domain.evaluation.PolicyEvaluator
import dev.cspinspector.domain.evaluation.ResourceKind
import dev.cspinspector.domain.evaluation.Verdict
import dev.cspinspector.domain.policy.Policy
import java.net.URI
import java.security.MessageDigest
import java.util.Base64
import org.junit.Assert.*
import org.junit.Test

class PolicyTest {
    private val origin = URI("https://app.example")
    private fun evaluator(policy: String, origin: URI? = this.origin) = PolicyEvaluator(Policy.parse(policy), origin)
    private fun inline(policy: String, kind: ResourceKind, text: String? = null, nonce: String? = null,
                       hasNonce: Boolean = nonce != null, dynamic: Boolean = false) =
        evaluator(policy).evaluateInline(InlineResource(kind, text, nonce, hasNonce, dynamic))
    private fun url(policy: String, url: String, kind: ResourceKind = ResourceKind.SCRIPT_ELEMENT,
                   origin: URI? = this.origin, baseMayDiffer: Boolean = false, dynamic: Boolean = false) =
        evaluator(policy, origin).evaluateExternal(ExternalResource(kind, url, baseMayDiffer = baseMayDiffer, dynamic = dynamic))
    @Test fun parsesCaseInsensitiveDirectivesAndFirstDuplicateWins() {
        val parsed = Policy.parse("  DEFAULT-SRC 'self'; script-src 'none'; SCRIPT-SRC *; ")
        assertEquals(listOf("'self'"), parsed.directives["default-src"]!!.sources)
        assertEquals(listOf("'none'"), parsed.directives["script-src"]!!.sources)
    }
    @Test fun rejectsEmptyOrMultiPolicy() {
        assertThrows(IllegalArgumentException::class.java) { Policy.parse(" ; ") }
        assertThrows(IllegalArgumentException::class.java) { Policy.parse("default-src 'self', script-src 'none'") }
    }
    @Test fun absentApplicableDirectiveIsUnrestricted() {
        assertEquals(Verdict.ALLOWED, inline("img-src 'none'", ResourceKind.SCRIPT_ELEMENT).verdict)
    }
    @Test fun scriptElementDirectiveOverridesScriptSource() {
        val decision = inline("default-src 'none'; script-src 'unsafe-inline'; script-src-elem 'none'",
            ResourceKind.SCRIPT_ELEMENT)
        assertEquals(Verdict.BLOCKED, decision.verdict)
        assertEquals("script-src-elem", decision.directive)
    }
    @Test fun scriptAttributesUseSeparateDirective() {
        assertEquals(Verdict.BLOCKED, inline("script-src 'unsafe-inline'; script-src-attr 'none'",
            ResourceKind.SCRIPT_ATTRIBUTE).verdict)
        assertEquals(Verdict.ALLOWED, inline("script-src 'none'; script-src-attr 'unsafe-inline'",
            ResourceKind.SCRIPT_ATTRIBUTE).verdict)
    }
    @Test fun styleAttributesUseSeparateDirective() {
        val policy = "style-src 'none'; style-src-attr 'unsafe-inline'"
        assertEquals(Verdict.ALLOWED, inline(policy, ResourceKind.STYLE_ATTRIBUTE).verdict)
        assertEquals(Verdict.BLOCKED, inline(policy, ResourceKind.STYLE_ELEMENT).verdict)
    }
    @Test fun defaultSourceFallback() {
        assertEquals("default-src", inline("default-src 'self'", ResourceKind.STYLE_ELEMENT).directive)
        assertEquals(Verdict.BLOCKED, inline("default-src 'self'", ResourceKind.SCRIPT_ATTRIBUTE).verdict)
    }
    @Test fun nonceOverridesUnsafeInline() {
        val policy = "script-src 'unsafe-inline' 'nonce-AbCd'"
        assertEquals(Verdict.BLOCKED, inline(policy, ResourceKind.SCRIPT_ELEMENT).verdict)
        assertEquals(Verdict.ALLOWED, inline(policy, ResourceKind.SCRIPT_ELEMENT, nonce = "AbCd").verdict)
        assertEquals(Verdict.BLOCKED, inline(policy, ResourceKind.SCRIPT_ELEMENT, nonce = "abcd").verdict)
    }
    @Test fun unknownRuntimeNonce() {
        assertEquals(Verdict.UNKNOWN, inline("script-src 'nonce-AbCd'", ResourceKind.SCRIPT_ELEMENT,
            hasNonce = true, dynamic = true).verdict)
        assertEquals(Verdict.BLOCKED, inline("script-src 'nonce-AbCd'", ResourceKind.SCRIPT_ELEMENT).verdict)
    }
    @Test fun nonceNeverAuthorizesAttributes() {
        assertEquals(Verdict.BLOCKED, inline("script-src 'nonce-AbCd'", ResourceKind.SCRIPT_ATTRIBUTE,
            nonce = "AbCd").verdict)
        assertEquals(Verdict.BLOCKED, inline("style-src 'nonce-AbCd'", ResourceKind.STYLE_ATTRIBUTE,
            nonce = "AbCd").verdict)
    }
    @Test fun knownLiteralHashCanAuthorizeBlock() {
        val literal = "console.log('test')"
        val hash = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(literal.toByteArray()))
        val policy = "script-src 'sha256-$hash'"
        assertEquals(Verdict.ALLOWED, inline(policy, ResourceKind.SCRIPT_ELEMENT, text = literal).verdict)
        assertEquals(Verdict.BLOCKED, inline(policy, ResourceKind.SCRIPT_ELEMENT, text = "other").verdict)
        assertEquals(Verdict.UNKNOWN, inline(policy, ResourceKind.SCRIPT_ELEMENT).verdict)
    }
    @Test fun hashAttributeRequiresUnsafeHashes() {
        val literal = "save()"
        val hash = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(literal.toByteArray()))
        assertEquals(Verdict.BLOCKED, inline("script-src 'sha256-$hash'", ResourceKind.SCRIPT_ATTRIBUTE, text=literal).verdict)
        assertEquals(Verdict.ALLOWED, inline("script-src 'unsafe-hashes' 'sha256-$hash'", ResourceKind.SCRIPT_ATTRIBUTE, text=literal).verdict)
    }
    @Test fun unsafeEvalSeparateFromElementPolicy() {
        assertEquals(Verdict.BLOCKED, inline("script-src 'self'; script-src-elem 'unsafe-inline'", ResourceKind.EVAL).verdict)
        assertEquals(Verdict.ALLOWED, inline("script-src 'unsafe-eval'", ResourceKind.EVAL).verdict)
    }

    @Test fun stringEvaluationWithUnknownArgumentsOrTrustedTypesIsConservative() {
        assertEquals(Verdict.UNKNOWN, inline("default-src 'none'", ResourceKind.EVAL, dynamic = true).verdict)
        assertEquals(Verdict.ALLOWED, inline("script-src 'unsafe-eval'", ResourceKind.EVAL, dynamic = true).verdict)
        assertEquals(Verdict.UNKNOWN, inline("script-src 'trusted-types-eval'; require-trusted-types-for 'script'",
            ResourceKind.EVAL).verdict)
    }
    @Test fun sameOriginRelativeAndAbsolute() {
        assertEquals(Verdict.ALLOWED, url("script-src 'self'", "/app.js").verdict)
        assertEquals(Verdict.ALLOWED, url("script-src 'self'", "https://app.example:443/app.js").verdict)
        assertEquals(Verdict.BLOCKED, url("script-src 'self'", "https://other.example/app.js").verdict)
    }
    @Test fun originMissingOrBaseUnknown() {
        assertEquals(Verdict.UNKNOWN, url("script-src 'self'", "/app.js", origin = null).verdict)
        assertEquals(Verdict.UNKNOWN, url("script-src 'self'", "/app.js", baseMayDiffer = true).verdict)
    }
    @Test fun explicitHostAndPort() {
        assertEquals(Verdict.ALLOWED, url("script-src https://cdn.example:8443", "https://cdn.example:8443/app.js").verdict)
        assertEquals(Verdict.BLOCKED, url("script-src https://cdn.example:8443", "https://cdn.example/app.js").verdict)
        assertEquals(Verdict.BLOCKED, url("script-src https://cdn.example", "https://cdn.example.evil.test/app.js").verdict)
    }
    @Test fun schemeSourceAndNoSources() {
        assertEquals(Verdict.ALLOWED, url("img-src data:", "data:image/png;base64,abc", ResourceKind.IMAGE).verdict)
        assertEquals(Verdict.BLOCKED, url("script-src 'none'", "https://app.example").verdict)
        assertEquals(Verdict.BLOCKED, url("script-src", "https://app.example").verdict)
    }
    @Test fun fallbackFrameSource() {
        val decision = url("default-src *; child-src 'none'", "https://other.example", ResourceKind.FRAME)
        assertEquals(Verdict.BLOCKED, decision.verdict)
        assertEquals("child-src", decision.directive)
    }
    @Test fun fetchUsesConnectSourceBeforeDefaultAndChecksTheConfiguredOrigin() {
        val destination = "https://api.example:8443/data?key=example"
        val policy = "connect-src https://api.example:8443; default-src 'none'"
        assertEquals(Verdict.ALLOWED, url(policy, destination, ResourceKind.CONNECT).verdict)
        val blocked = url(policy, "https://api.example/data", ResourceKind.CONNECT)
        assertEquals(Verdict.BLOCKED, blocked.verdict)
        assertEquals("connect-src", blocked.directive)
        val fallback = url("script-src https:; default-src 'none'", destination, ResourceKind.CONNECT)
        assertEquals(Verdict.BLOCKED, fallback.verdict)
        assertEquals("default-src", fallback.directive)
        assertEquals(Verdict.ALLOWED, url("connect-src 'self'", "https://app.example/data", ResourceKind.CONNECT).verdict)
        assertEquals(Verdict.UNKNOWN, url("connect-src 'self'", destination, ResourceKind.CONNECT, origin = null).verdict)
        assertEquals(Verdict.ALLOWED, url("script-src 'none'", destination, ResourceKind.CONNECT).verdict)
    }

    @Test fun fetchTreatsUnsupportedUrlsAndRuntimeHostChangesAsUnknown() {
        for (destination in listOf("/api", "//api.example/data", "https://user:password@api.example/data",
            "https://api.example:65536/data", "https://%61pi.example/data", "https://127.1/",
            "https://0x7f000001/", "https://0177.0.0.1/", "https://[::1]/", "data:text/plain,sample")) {
            assertEquals(destination, Verdict.UNKNOWN, url("connect-src 'none'", destination, ResourceKind.CONNECT).verdict)
        }
        assertEquals(Verdict.UNKNOWN, url("connect-src http://127.0.0.1", "http://127.0.0.1/api", ResourceKind.CONNECT).verdict)
        assertEquals(Verdict.ALLOWED, url("connect-src 'self'", "http://127.0.0.1/api", ResourceKind.CONNECT,
            origin = URI("http://127.0.0.1")).verdict)
        assertEquals(Verdict.UNKNOWN, url("connect-src https:; upgrade-insecure-requests",
            "http://api.example/data", ResourceKind.CONNECT).verdict)
        assertEquals(Verdict.ALLOWED, url("connect-src https://*.example", "https://api.example/data", ResourceKind.CONNECT).verdict)
    }

    @Test fun wildcardHostMatchesOnlySubdomainsAndChecksSchemeAndPort() {
        val policy = "script-src 'self' https://*.example.test:8443"
        assertEquals(Verdict.ALLOWED, url(policy, "https://CDN.a.example.test:8443/lib.js").verdict)
        for (destination in listOf("https://example.test:8443/lib.js", "https://otherexample.test:8443/lib.js",
            "https://cdn.example.test.other.test:8443/lib.js", "https://cdn.example.test/lib.js", "http://cdn.example.test:8443/lib.js")) {
            assertEquals(destination, Verdict.BLOCKED, url(policy, destination).verdict)
        }
        assertEquals(Verdict.ALLOWED, url("script-src https://*.example.test:*", "https://cdn.example.test:8443/lib.js").verdict)
        assertEquals(Verdict.ALLOWED, url("script-src https://*:8443", "https://cdn.example.test:8443/lib.js").verdict)
        assertEquals(Verdict.UNKNOWN, url("script-src *.example.test", "https://cdn.example.test/lib.js", origin = null).verdict)
        assertEquals(Verdict.BLOCKED, url("script-src *.example.test", "https://different.test/lib.js", origin = null).verdict)
    }

    @Test fun hostSourcePathUsesDecodedSegmentsAndPreservesPathBoundaries() {
        val prefix = "script-src https://cdn.example.test/lib/"
        val exact = "script-src https://cdn.example.test/lib/main+app.js"
        assertEquals(Verdict.ALLOWED, url(prefix, "https://cdn.example.test/lib/").verdict)
        assertEquals(Verdict.ALLOWED, url(prefix, "https://cdn.example.test/l%69b/app.js?version=1#section").verdict)
        for (path in listOf("", "/lib", "/library/a.js", "/Lib/a.js")) {
            assertEquals(path, Verdict.BLOCKED, url(prefix, "https://cdn.example.test$path").verdict)
        }
        assertEquals(Verdict.ALLOWED, url(exact, "https://cdn.example.test/lib/main%2Bapp.js").verdict)
        assertEquals(Verdict.BLOCKED, url(exact, "https://cdn.example.test/lib/main%20app.js").verdict)
        assertEquals(Verdict.BLOCKED, url(exact, "https://cdn.example.test/lib/main+app.js/other").verdict)
        assertEquals(Verdict.UNKNOWN, url(prefix, "https://cdn.example.test/lib%2Fa.js").verdict)
        assertEquals(Verdict.UNKNOWN, url(prefix, "https://cdn.example.test/lib/%C3%A9.js").verdict)
        assertEquals(Verdict.UNKNOWN, url(prefix, "https://cdn.example.test/lib/%2e%2e/app.js").verdict)
        assertEquals(Verdict.BLOCKED, url(prefix, "https://other.example.test/lib/%2e%2e/app.js").verdict)
        assertEquals(Verdict.ALLOWED, url("script-src https://app.example/lib/", "/lib/a.js").verdict)
    }

    @Test fun wildcardDoesNotAuthorizeDataUrlsFromAnHttpOrigin() {
        val image = "data:image/png;base64,abc"
        assertEquals(Verdict.BLOCKED, url("img-src *", image, ResourceKind.IMAGE).verdict)
        assertEquals(Verdict.ALLOWED, url("img-src * data:", image, ResourceKind.IMAGE).verdict)
    }

    @Test fun unsupportedSourcesNeverReportedAsDefiniteViolation() {
        assertEquals(Verdict.UNKNOWN, url("script-src https://**.example", "https://cdn.example/a.js").verdict)
        assertEquals(Verdict.UNKNOWN, url("script-src https://cdn.example/bad%escape", "https://cdn.example/a.js").verdict)
        assertEquals(Verdict.ALLOWED, url("script-src https://**.example https://cdn.example", "https://cdn.example/a.js").verdict)
    }
    @Test fun browserSpecificHostNormalizationIsUnknown() {
        assertEquals(Verdict.UNKNOWN, url("script-src 'self'", "https://%61pp.example/app.js").verdict)
    }
    @Test fun dynamicAndStrictDynamicRemainUnknown() {
        assertEquals(Verdict.UNKNOWN, url("script-src 'self'", "{{ resource }}", dynamic = true).verdict)
        assertEquals(Verdict.UNKNOWN, url("script-src 'strict-dynamic' 'nonce-AbCd' https:", "https://cdn.example").verdict)
        assertEquals(Verdict.UNKNOWN, url("script-src 'self'", "blob:https://app.example/123").verdict)
    }
}
