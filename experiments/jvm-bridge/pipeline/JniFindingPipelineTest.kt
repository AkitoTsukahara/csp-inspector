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
        System.load(System.getProperty("csp.fixture.jni.library"))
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

    private fun decode(packed: Int): Decision {
        require(packed >= 0) { "JNI fixture failed with status $packed" }
        val directives = listOf(null, "script-src", "default-src")
        val verdicts = listOf(Verdict.ALLOWED, Verdict.BLOCKED, Verdict.UNKNOWN)
        val reasons = listOf(
            EvaluationReason.NO_DIRECTIVE, EvaluationReason.STRING_EVALUATION_ALLOWED,
            EvaluationReason.STRING_EVALUATION_BLOCKED, UnknownReason.STRING_EVALUATION, UnknownReason.TRUSTED_TYPES
        )
        return Decision(verdicts[(packed ushr 8) and 0xff], directives[packed ushr 16], reasons[packed and 0xff])
    }
}
