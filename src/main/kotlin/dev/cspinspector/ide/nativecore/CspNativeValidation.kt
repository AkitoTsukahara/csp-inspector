package dev.cspinspector.ide.nativecore

import com.intellij.ide.plugins.PluginManagerCore
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.extensions.PluginId
import dev.cspinspector.adapter.nativecore.RustBindings
import dev.cspinspector.domain.evaluation.CspResource
import dev.cspinspector.domain.evaluation.Decision
import dev.cspinspector.domain.evaluation.InlineResource
import dev.cspinspector.domain.evaluation.ResourceKind
import dev.cspinspector.domain.evaluation.EvaluationReason
import dev.cspinspector.domain.evaluation.UnknownReason
import dev.cspinspector.domain.evaluation.Verdict
import dev.cspinspector.domain.policy.Policy
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean

/** Connects a platform-specific validation archive to the normal inspection and batch paths. */
internal object CspNativeValidation {
    private val log = Logger.getInstance(CspNativeValidation::class.java)
    private val validationEnabled = java.lang.Boolean.getBoolean("csp.inspector.validateNative")
    private val usedEval = AtomicBoolean()
    private val usedInline = AtomicBoolean()
    private val nativeReady by lazy {
        if (!validationEnabled) return@lazy false
        val plugin = PluginManagerCore.getPlugin(PluginId.getId("dev.cspinspector")) ?: return@lazy false
        val binary = plugin.pluginPath.resolve("native").resolve(System.mapLibraryName("csp_probe"))
        if (!Files.isRegularFile(binary)) return@lazy false
        try {
            System.load(binary.toAbsolutePath().toString())
            true
        } catch (_: LinkageError) {
            log.warn("CSP Inspector native validation library could not be loaded.")
            false
        } catch (_: SecurityException) {
            log.warn("CSP Inspector native validation library could not be loaded.")
            false
        }
    }

    fun evaluator(policy: Policy): ((CspResource) -> Decision?)? {
        if (!nativeReady) return null
        val policyText = policy.directives.values.joinToString(";") {
            (listOf(it.name) + it.sources).joinToString(" ")
        }
        val request = policyText.toByteArray(Charsets.UTF_8)
        return { resource ->
            if (resource is InlineResource) {
                if (resource.kind == ResourceKind.EVAL) {
                    evaluate(usedEval, "string compilation") {
                        RustBindings.evaluate(request, if (resource.dynamic) 1 else 0)
                    }
                } else {
                    inline(policyText, resource)
                }
            } else null
        }
    }

    private fun inline(policy: String, resource: InlineResource): Decision? {
        if (resource.text != null) return null
        val kind = when (resource.kind) {
            ResourceKind.SCRIPT_ELEMENT -> 0
            ResourceKind.SCRIPT_ATTRIBUTE -> 1
            ResourceKind.STYLE_ELEMENT -> 2
            ResourceKind.STYLE_ATTRIBUTE -> 3
            ResourceKind.JAVASCRIPT_URL -> 4
            else -> return null
        }
        val packet = (policy + '\u0000' + resource.nonce.orEmpty()).toByteArray(Charsets.UTF_8)
        val flags = kind or (if (resource.hasNonce) 8 else 0) or (if (resource.dynamic) 16 else 0)
        return evaluate(usedInline, "inline") { RustBindings.inline(packet, flags) }
    }

    private fun evaluate(used: AtomicBoolean, operation: String, call: () -> Int): Decision? {
        val packed = try {
            call()
        } catch (_: LinkageError) {
            -3
        }
        return decode(packed)?.also {
            if (used.compareAndSet(false, true)) {
                log.info("CSP Inspector evaluated an observation for " + operation + " through the Rust validation bridge.")
            }
        }
    }

    private fun decode(packed: Int): Decision? {
        if (packed < 0) return null
        val directive = when (packed ushr 16) {
            0 -> null
            1 -> "script-src"
            2 -> "default-src"
            3 -> "script-src-elem"
            4 -> "script-src-attr"
            5 -> "style-src"
            6 -> "style-src-elem"
            7 -> "style-src-attr"
            else -> return null
        }
        val verdict = when ((packed ushr 8) and 0xff) {
            0 -> Verdict.ALLOWED
            1 -> Verdict.BLOCKED
            2 -> Verdict.UNKNOWN
            else -> return null
        }
        val reason = when (packed and 0xff) {
            0 -> EvaluationReason.NO_DIRECTIVE
            1 -> EvaluationReason.STRING_EVALUATION_ALLOWED
            2 -> EvaluationReason.STRING_EVALUATION_BLOCKED
            3 -> UnknownReason.STRING_EVALUATION
            4 -> UnknownReason.TRUSTED_TYPES
            5 -> EvaluationReason.INLINE_NONCE
            6 -> EvaluationReason.INLINE_HASH
            7 -> EvaluationReason.UNSAFE_INLINE
            8 -> UnknownReason.NONCE
            9 -> UnknownReason.HASH
            10 -> UnknownReason.RENDERED_MARKUP
            11 -> UnknownReason.STRICT_DYNAMIC
            12 -> EvaluationReason.NO_INLINE_SOURCE
            13 -> EvaluationReason.INLINE_BLOCKED
            else -> return null
        }
        return Decision(verdict, directive, reason)
    }
}
