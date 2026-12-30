package dev.cspinspector.core

import dev.cspinspector.domain.evaluation.EvaluationReason
import dev.cspinspector.domain.evaluation.ExternalResource
import dev.cspinspector.domain.evaluation.PolicyEvaluator
import dev.cspinspector.domain.evaluation.ResourceKind
import dev.cspinspector.domain.evaluation.UnknownReason
import dev.cspinspector.domain.evaluation.Verdict
import dev.cspinspector.domain.policy.Policy
import org.junit.Assert.assertEquals
import org.junit.Test

class StrictDynamicPolicyTest {
    private val strict = "'strict-dynamic' 'self' https: 'nonce-SampleNonce'"
    private val script = ExternalResource(ResourceKind.SCRIPT_ELEMENT, "/local.js", parserInsertedClassic = true)

    private fun evaluate(policy: String, resource: ExternalResource = script) =
        PolicyEvaluator(Policy.parse(policy)).evaluateExternal(resource)

    @Test fun parserInsertedClassicIgnoresUrlSourcesWithAnyEffectiveScriptDirective() {
        for (name in script.kind.fallback) {
            val decision = evaluate("$name $strict")
            assertEquals(Verdict.BLOCKED, decision.verdict)
            assertEquals(name, decision.directive)
            assertEquals(EvaluationReason.PARSER_INSERTED_SCRIPT_BLOCKED, decision.reason)
        }
        assertEquals(Verdict.ALLOWED, evaluate("script-src $strict; script-src-elem https:",
            script.copy(url = "https://cdn.example.test/app.js")).verdict)
    }

    @Test fun distinguishesLiteralNoncesFromRuntimeNonces() {
        val policy = "script-src $strict"
        assertEquals(Verdict.ALLOWED, evaluate(policy, script.copy(nonce = "SampleNonce", hasNonce = true)).verdict)
        assertEquals(Verdict.BLOCKED, evaluate(policy, script.copy(nonce = "samplenonce", hasNonce = true)).verdict)
        assertEquals(UnknownReason.NONCE, evaluate(policy, script.copy(hasNonce = true)).unknownReason)
    }

    @Test fun integrityOnlyMattersWhenTheEffectiveDirectiveContainsHashes() {
        val policy = "script-src $strict"
        val withHash = "$policy 'sha256-RGF0YQ=='"
        assertEquals(Verdict.BLOCKED, evaluate(withHash).verdict)
        assertEquals(Verdict.BLOCKED, evaluate(policy, script.copy(hasIntegrity = true)).verdict)
        assertEquals(UnknownReason.INTEGRITY, evaluate(withHash, script.copy(hasIntegrity = true)).unknownReason)
        assertEquals(Verdict.ALLOWED, evaluate(withHash, script.copy(hasIntegrity = true,
            nonce = "SampleNonce", hasNonce = true)).verdict)
    }

    @Test fun defersWhenMarkupOrUrlRequiresRuntimeInformation() {
        val policy = "script-src $strict"
        assertEquals(UnknownReason.STRICT_DYNAMIC, evaluate(policy, script.copy(parserInsertedClassic = false)).unknownReason)
        assertEquals(UnknownReason.DYNAMIC_URL, evaluate(policy, script.copy(dynamic = true)).unknownReason)
        assertEquals(UnknownReason.DOCUMENT_BASE, evaluate(policy, script.copy(baseMayDiffer = true)).unknownReason)
        for (url in listOf("https://%65xample.test/script.js", "https://host:70000/x.js", "blob:https://origin.test/x")) {
            assertEquals(url, UnknownReason.BROWSER_URL, evaluate(policy, script.copy(url = url)).unknownReason)
        }
    }
}
