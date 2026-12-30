package dev.cspinspector.ide.nativecore

import com.intellij.ide.plugins.PluginManagerCore
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.extensions.PluginId
import dev.cspinspector.adapter.nativecore.RustBindings
import dev.cspinspector.domain.evaluation.Decision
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
    private val used = AtomicBoolean()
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

    fun stringCompilation(policy: Policy): ((Boolean) -> Decision?)? {
        if (!nativeReady) return null
        val selectedDirectives = setOf("script-src", "default-src", "require-trusted-types-for")
        val policyText = policy.directives.values.filter { it.name in selectedDirectives }.joinToString(";") {
            (listOf(it.name) + it.sources).joinToString(" ")
        }
        if (policyText.isEmpty()) return null
        val request = policyText.toByteArray(Charsets.UTF_8)
        return { dynamic ->
            val packed = try {
                RustBindings.evaluate(request, if (dynamic) 1 else 0)
            } catch (_: LinkageError) {
                -3
            }
            decode(packed)?.also {
                if (used.compareAndSet(false, true)) {
                    log.info("CSP Inspector evaluated a string compilation observation through the Rust validation bridge.")
                }
            }
        }
    }

    private fun decode(packed: Int): Decision? {
        if (packed < 0) return null
        val directive = when (packed ushr 16) {
            0 -> null
            1 -> "script-src"
            2 -> "default-src"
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
            else -> return null
        }
        return Decision(verdict, directive, reason)
    }
}
