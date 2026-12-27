package dev.cspinspector.core

import org.junit.Assert.*
import org.junit.Test
import java.net.URI
import java.security.MessageDigest
import java.util.Base64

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
        assertEquals(Verdict.UNKNOWN, url("connect-src https://*.example", "https://api.example/data", ResourceKind.CONNECT).verdict)
    }
    @Test fun unsupportedSourcesNeverReportedAsDefiniteViolation() {
        assertEquals(Verdict.UNKNOWN, url("script-src https://*.example", "https://cdn.example/a.js").verdict)
        assertEquals(Verdict.UNKNOWN, url("script-src https://cdn.example/path/", "https://cdn.example/path/a.js").verdict)
        assertEquals(Verdict.ALLOWED, url("script-src https://*.example https://cdn.example", "https://cdn.example/a.js").verdict)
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
