package dev.cspinspector.application.finding

import dev.cspinspector.application.config.InspectorConfig
import dev.cspinspector.domain.evaluation.CspResource
import dev.cspinspector.domain.evaluation.Decision
import dev.cspinspector.domain.evaluation.ExternalResource
import dev.cspinspector.domain.evaluation.InlineResource
import dev.cspinspector.domain.evaluation.PolicyEvaluator
import dev.cspinspector.domain.evaluation.ResourceKind
import dev.cspinspector.domain.evaluation.Verdict
import dev.cspinspector.domain.rule.CspRule

internal data class Observation<Location>(val rule: CspRule, val resource: CspResource, val location: Location)

internal enum class FindingKind { BLOCKED, ADOPTION, UNKNOWN }

internal data class Finding<Location>(
    val rule: CspRule,
    val decision: Decision,
    val kind: FindingKind,
    val location: Location,
    val hidden: Boolean,
    val accepted: Boolean = false
)

internal class FindingPipeline(
    private val config: InspectorConfig,
    private val stringCompilation: ((Boolean) -> Decision?)? = null
) {
    private val evaluator = PolicyEvaluator(config.policy, config.origin)

    fun <Location> inspect(observation: Observation<Location>): Finding<Location>? {
        val decision = when (val resource = observation.resource) {
            is InlineResource -> {
                val native = stringCompilation?.takeIf { resource.kind == ResourceKind.EVAL }
                native?.invoke(resource.dynamic) ?: evaluator.evaluateInline(resource)
            }
            is ExternalResource -> {
                if (config.adoption) return null
                evaluator.evaluateExternal(resource)
            }
        }
        return classifyFinding(observation.rule, observation.location, decision, config.adoption, config.reportUnknown)
    }
}

internal fun <Location> classifyFinding(
    rule: CspRule,
    location: Location,
    decision: Decision,
    adoption: Boolean,
    reportUnknown: Boolean
): Finding<Location>? {
    val kind = when (decision.verdict) {
        Verdict.ALLOWED -> return null
        Verdict.UNKNOWN -> FindingKind.UNKNOWN
        Verdict.BLOCKED -> if (adoption) FindingKind.ADOPTION else FindingKind.BLOCKED
    }
    return Finding(rule, decision, kind, location, kind == FindingKind.UNKNOWN && !reportUnknown)
}
