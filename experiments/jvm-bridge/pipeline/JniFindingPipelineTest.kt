package dev.cspinspector.application.finding

import BridgeProbe
import dev.cspinspector.application.config.InspectorConfig
import dev.cspinspector.domain.evaluation.Decision
import dev.cspinspector.domain.evaluation.EvaluationReason
import dev.cspinspector.domain.evaluation.InlineResource
import dev.cspinspector.domain.evaluation.ResourceKind
import dev.cspinspector.domain.evaluation.UnknownReason
import dev.cspinspector.domain.evaluation.Verdict
import dev.cspinspector.domain.policy.Policy
import dev.cspinspector.domain.rule.CspRule
import java.nio.file.Files
import java.nio.file.Path
import org.junit.Assert.assertEquals
import org.junit.Test

class JniFindingPipelineTest {
    @Test fun nativeEvalDecisionsProduceTheSameFindings() {
        loadNativeLibrary()
        val fixture = Path.of("fixtures/core/string-compilation.tsv")
        for (row in Files.readAllLines(fixture).drop(1)) {
            val (name, serializedPolicy, dynamic) = row.split('\t')
            val config = InspectorConfig(Policy.parse(serializedPolicy), null, emptyList(), reportUnknown = false)
            val nativeDecision = decode(BridgeProbe.nativeEvaluate(
                serializedPolicy.toByteArray(Charsets.UTF_8), if (dynamic.toBooleanStrict()) 1 else 0
            ))
            val expression = InlineResource(ResourceKind.EVAL, dynamic = dynamic.toBooleanStrict())
            for (rule in listOf(CspRule.EVAL_CALL, CspRule.FUNCTION_CONSTRUCTOR, CspRule.STRING_TIMER)) {
                val observation = Observation(rule, expression, 42)
                for (adoption in listOf(false, true)) {
                    for (reportUnknown in listOf(false, true)) {
                        val mode = config.copy(adoption = adoption, reportUnknown = reportUnknown)
                        val expected = FindingPipeline(mode).inspect(observation)
                        val actual = classifyFinding(rule, observation.location, nativeDecision, adoption, reportUnknown)
                        assertEquals(name, expected, actual)
                    }
                }
            }
        }
    }

    @Test fun nativeInlineDecisionsMatchEditorObservations() {
        loadNativeLibrary()
        val fixture = Path.of("fixtures/core/inline.tsv")
        for (row in Files.readAllLines(fixture).drop(1)) {
            val fields = row.split('\t')
            val (name, policy, kind, _, nonce) = fields
            val (hasNonce, dynamic) = fields.drop(5)
            val format = listOf(
                ResourceKind.SCRIPT_ELEMENT, ResourceKind.SCRIPT_ATTRIBUTE, ResourceKind.STYLE_ELEMENT,
                ResourceKind.STYLE_ATTRIBUTE, ResourceKind.JAVASCRIPT_URL
            )
            val resource = ResourceKind.valueOf(kind)
            val flags = format.indexOf(resource) or
                (if (hasNonce.toBooleanStrict()) 8 else 0) or
                (if (dynamic.toBooleanStrict()) 16 else 0)
            val literalNonce = nonce.takeUnless { it == "-" }
            val payload = (policy + '\u0000' + literalNonce.orEmpty()).toByteArray(Charsets.UTF_8)
            val nativeDecision = decode(BridgeProbe.nativeInline(payload, flags))
            val kotlin = dev.cspinspector.domain.evaluation.PolicyEvaluator(Policy.parse(policy))
            val expected = kotlin.evaluateInline(InlineResource(
                kind = resource, nonce = literalNonce, hasNonce = hasNonce.toBooleanStrict(),
                dynamic = dynamic.toBooleanStrict()
            ))
            assertEquals(name, expected, nativeDecision)
        }
    }

    private fun loadNativeLibrary() = System.load(System.getProperty("csp.fixture.jni.library"))

    private fun decode(packed: Int): Decision {
        require(packed >= 0) { "JNI fixture failed with status $packed" }
        val directives = listOf(
            null, "script-src", "default-src", "script-src-elem", "script-src-attr",
            "style-src", "style-src-elem", "style-src-attr"
        )
        val verdicts = listOf(Verdict.ALLOWED, Verdict.BLOCKED, Verdict.UNKNOWN)
        val reasons = listOf(
            EvaluationReason.NO_DIRECTIVE, EvaluationReason.STRING_EVALUATION_ALLOWED,
            EvaluationReason.STRING_EVALUATION_BLOCKED, UnknownReason.STRING_EVALUATION, UnknownReason.TRUSTED_TYPES,
            EvaluationReason.INLINE_NONCE, EvaluationReason.INLINE_HASH, EvaluationReason.UNSAFE_INLINE,
            UnknownReason.NONCE, UnknownReason.HASH, UnknownReason.RENDERED_MARKUP, UnknownReason.STRICT_DYNAMIC,
            EvaluationReason.NO_INLINE_SOURCE, EvaluationReason.INLINE_BLOCKED
        )
        return Decision(verdicts[(packed ushr 8) and 0xff], directives[packed ushr 16], reasons[packed and 0xff])
    }
}
