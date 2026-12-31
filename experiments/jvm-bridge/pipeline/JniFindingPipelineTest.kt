package dev.cspinspector.application.finding

import BridgeProbe
import dev.cspinspector.application.config.InspectorConfig
import dev.cspinspector.domain.evaluation.Decision
import dev.cspinspector.domain.evaluation.EvaluationReason
import dev.cspinspector.domain.evaluation.ExternalResource
import dev.cspinspector.domain.evaluation.PolicyEvaluator
import dev.cspinspector.domain.evaluation.InlineResource
import dev.cspinspector.domain.evaluation.ResourceKind
import dev.cspinspector.domain.evaluation.UnknownReason
import dev.cspinspector.domain.evaluation.Verdict
import dev.cspinspector.domain.policy.Policy
import dev.cspinspector.domain.rule.CspRule
import java.net.URI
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
            val kotlin = PolicyEvaluator(Policy.parse(policy))
            val expected = kotlin.evaluateInline(InlineResource(
                kind = resource, nonce = literalNonce, hasNonce = hasNonce.toBooleanStrict(),
                dynamic = dynamic.toBooleanStrict()
            ))
            assertEquals(name, expected, nativeDecision)
        }
    }

    @Test fun nativeExternalDecisionsMatchTheSharedUrlContract() {
        loadNativeLibrary()
        val fixture = Path.of("fixtures/core/external.tsv")
        for (row in Files.readAllLines(fixture).drop(1)) {
            val fields = row.split('\t')
            val (name, policy, kind, origin, literal) = fields
            val (raw, resolved, attributes, nonce) = fields.drop(5)
            val format = listOf("SCRIPT", "STYLE", "IMAGE", "FRAME", "CONNECT")
            val names = attributes.split(',')
            val flags = format.indexOf(kind) or
                (if ("nonce" in names) 8 else 0) or
                (if ("integrity" in names) 16 else 0) or
                (if ("base" in names) 32 else 0) or
                (if ("dynamic" in names) 64 else 0) or
                (if ("parser" in names) 128 else 0)
            val literalNonce = nonce.takeUnless { it == "-" }
            val payload = (listOf(policy, literal, literalNonce.orEmpty()) +
                listOf(origin, raw, resolved).flatMap(::packetFields))
                .joinToString("\u0000").toByteArray(Charsets.UTF_8)
            val nativeDecision = decode(BridgeProbe.nativeExternal(payload, flags))
            val resource = ExternalResource(
                kind = when (kind) {
                    "SCRIPT" -> ResourceKind.SCRIPT_ELEMENT
                    "STYLE" -> ResourceKind.STYLE_ELEMENT
                    else -> ResourceKind.valueOf(kind)
                },
                url = literal,
                nonce = literalNonce,
                hasNonce = "nonce" in names,
                hasIntegrity = "integrity" in names,
                baseMayDiffer = "base" in names,
                dynamic = "dynamic" in names,
                parserInsertedClassic = "parser" in names
            )
            val expected = PolicyEvaluator(Policy.parse(policy), originUri(origin)).evaluateExternal(resource)
            assertEquals(name, expected, nativeDecision)
        }
    }

    @Test fun nativePolicyReviewsKeepRulesAndUtf16Ranges() {
        loadNativeLibrary()
        val fixture = Files.readAllLines(Path.of("fixtures/core/policy-review.tsv")).drop(1)
        val policies = fixture.map { it.split('\t')[1] } +
            "default-src 😀; script-src 'unsafe-eval'; script-src *"
        for (policy in policies) {
            val expected = dev.cspinspector.domain.review.PolicyDiagnostics.inspect(Policy.parse(policy))
                .map { finding ->
                    val range = finding.range
                    listOf(finding.rule.id, finding.kind.name, finding.directive,
                        range?.first ?: -1, range?.last?.plus(1) ?: -1).joinToString("\t")
                }
            val response = BridgeProbe.nativeReview(policy.toByteArray(Charsets.UTF_8))
            val actual = response.toString(Charsets.UTF_8).lineSequence().filter { it.isNotEmpty() }.toList()
            assertEquals(expected, actual)
        }
    }

    private fun packetFields(value: String): List<String> {
        if (value == "-") return listOf("-")
        val (scheme, host, port, path, flags) = value.split('|')
        val authority = (if ('a' in flags) 1 else 0) or (if ('u' in flags) 2 else 0)
        return listOf("+", scheme, host, port).map { if (it == "-") "" else it } + path + authority.toString()
    }

    private fun originUri(value: String): URI? {
        if (value == "-") return null
        val (scheme, host, port, path) = value.split('|')
        return URI(scheme, null, host, port.toIntOrNull() ?: -1, path, null, null)
    }

    private fun loadNativeLibrary() = System.load(System.getProperty("csp.fixture.jni.library"))

    private fun decode(packed: Int): Decision {
        require(packed >= 0) { "JNI fixture failed with status $packed" }
        val directives = listOf(
            null, "script-src", "default-src", "script-src-elem", "script-src-attr",
            "style-src", "style-src-elem", "style-src-attr", "img-src", "frame-src", "child-src", "connect-src"
        )
        val verdicts = listOf(Verdict.ALLOWED, Verdict.BLOCKED, Verdict.UNKNOWN)
        val reasons = listOf(
            EvaluationReason.NO_DIRECTIVE, EvaluationReason.STRING_EVALUATION_ALLOWED,
            EvaluationReason.STRING_EVALUATION_BLOCKED, UnknownReason.STRING_EVALUATION, UnknownReason.TRUSTED_TYPES,
            EvaluationReason.INLINE_NONCE, EvaluationReason.INLINE_HASH, EvaluationReason.UNSAFE_INLINE,
            UnknownReason.NONCE, UnknownReason.HASH, UnknownReason.RENDERED_MARKUP, UnknownReason.STRICT_DYNAMIC,
            EvaluationReason.NO_INLINE_SOURCE, EvaluationReason.INLINE_BLOCKED,
            EvaluationReason.SCRIPT_NONCE, EvaluationReason.PARSER_INSERTED_SCRIPT_BLOCKED,
            UnknownReason.MISSING_ORIGIN, UnknownReason.DOCUMENT_BASE, UnknownReason.DYNAMIC_URL,
            UnknownReason.INTEGRITY, UnknownReason.BROWSER_URL, UnknownReason.FETCH_URL,
            UnknownReason.JAVASCRIPT_URL, UnknownReason.OBJECT_URL, UnknownReason.SOURCE_EXPRESSION,
            EvaluationReason.URL_BLOCKED, EvaluationReason.URL_ALLOWED, EvaluationReason.STYLE_NONCE
        )
        return Decision(verdicts[(packed ushr 8) and 0xff], directives[packed ushr 16], reasons[packed and 0xff])
    }
}
