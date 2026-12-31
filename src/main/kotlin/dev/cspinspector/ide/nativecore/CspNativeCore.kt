package dev.cspinspector.ide.nativecore

import com.intellij.openapi.application.PluginPathManager
import com.intellij.openapi.diagnostic.Logger
import dev.cspinspector.adapter.nativecore.RustBindings
import dev.cspinspector.domain.evaluation.CspResource
import dev.cspinspector.domain.evaluation.Decision
import dev.cspinspector.domain.evaluation.InlineResource
import dev.cspinspector.domain.evaluation.ResourceKind
import dev.cspinspector.domain.evaluation.EvaluationReason
import dev.cspinspector.domain.evaluation.ExternalResource
import dev.cspinspector.domain.evaluation.UnknownReason
import dev.cspinspector.domain.evaluation.Verdict
import dev.cspinspector.domain.policy.Policy
import dev.cspinspector.domain.review.PolicyFinding
import dev.cspinspector.domain.review.PolicyFindingKind
import dev.cspinspector.domain.review.PolicyRule
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/** Uses the bundled Rust core when available and keeps Kotlin as a local fallback. */
internal object CspNativeCore {
    private val log = Logger.getInstance(CspNativeCore::class.java)
    private val disabled = AtomicBoolean(System.getProperty("csp.inspector.native.enabled").equals("false", true))
    private val usedEval = AtomicBoolean()
    private val usedInline = AtomicBoolean()
    private val usedExternal = AtomicBoolean()
    private val usedReview = AtomicBoolean()
    private val nativeReady by lazy {
        val directory = PluginPathManager.getPluginResource(CspNativeCore::class.java, "native")?.toPath()
            ?: return@lazy false
        val binary = findLibrary(directory) ?: return@lazy false
        try {
            System.load(binary.toAbsolutePath().toString())
            log.info("CSP Inspector loaded the bundled Rust core.")
            true
        } catch (_: LinkageError) {
            disable("could not be loaded")
            false
        } catch (_: SecurityException) {
            disable("could not be loaded")
            false
        }
    }

    private fun disable(reason: String) {
        if (disabled.compareAndSet(false, true)) {
            log.warn("CSP Inspector Rust core $reason. Using Kotlin.")
        }
    }

    private fun isReady(): Boolean = !disabled.get() && nativeReady && !disabled.get()

    private fun findLibrary(directory: Path): Path? {
        val osName = System.getProperty("os.name").lowercase(Locale.ROOT)
        val platform = when {
            osName.startsWith("mac") -> "macos"
            osName.startsWith("linux") -> "linux"
            osName.startsWith("windows") -> "windows"
            else -> return null
        }
        val arch = when (System.getProperty("os.arch").lowercase(Locale.ROOT)) {
            "amd64", "x86_64" -> "x64"
            "aarch64", "arm64" -> "arm64"
            else -> return null
        }
        val name = System.mapLibraryName("csp_probe")
        return sequenceOf(directory.resolve(platform).resolve(arch).resolve(name), directory.resolve(name))
            .firstOrNull { Files.isRegularFile(it) }
    }

    fun evaluator(policy: Policy, origin: URI?): ((CspResource) -> Decision?)? {
        if (!isReady()) return null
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
            } else if (resource is ExternalResource) {
                external(policyText, origin, resource)
            } else null
        }
    }

    fun review(policy: String): List<PolicyFinding>? {
        if (!isReady()) return null
        val output = try {
            RustBindings.review(policy.toByteArray(Charsets.UTF_8)) ?: return null
        } catch (_: LinkageError) {
            disable("has an incompatible JNI entry point")
            return null
        }
        val findings = mutableListOf<PolicyFinding>()
        for (line in output.toString(Charsets.UTF_8).lineSequence().filter { it.isNotEmpty() }) {
            val fields = line.split('\t')
            if (fields.size != 5) return null
            val (ruleId, kindId, directive, startText, endText) = fields
            val rule = PolicyRule.entries.firstOrNull { it.id == ruleId } ?: return null
            val kind = PolicyFindingKind.entries.firstOrNull { it.name == kindId } ?: return null
            val start = startText.toIntOrNull() ?: return null
            val end = endText.toIntOrNull() ?: return null
            val range = when {
                start == -1 && end == -1 -> null
                start in 0 until end && end <= policy.length -> start until end
                else -> return null
            }
            findings.add(PolicyFinding(rule, directive, range, kind))
        }
        if (usedReview.compareAndSet(false, true)) {
            log.info("CSP Inspector reviewed a policy through the Rust core.")
        }
        return findings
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

    private fun external(policy: String, origin: URI?, resource: ExternalResource): Decision? {
        val kind = when (resource.kind) {
            ResourceKind.SCRIPT_ELEMENT -> 0
            ResourceKind.STYLE_ELEMENT -> 1
            ResourceKind.IMAGE -> 2
            ResourceKind.FRAME -> 3
            ResourceKind.CONNECT -> 4
            else -> return null
        }
        val literal = if (resource.kind == ResourceKind.CONNECT) resource.url.trim { it <= ' ' }
            else resource.url.trim()
        val raw = runCatching { URI(literal) }.getOrNull()
        val resolved = raw?.takeUnless(URI::isAbsolute)?.let { origin?.resolve(it) }
        val fields = listOf(policy, literal, resource.nonce.orEmpty()) + urlFacts(origin) +
            urlFacts(raw) + urlFacts(resolved)
        if (fields.any { '\u0000' in it }) return null
        val payload = fields.joinToString("\u0000").toByteArray(Charsets.UTF_8)
        val flags = kind or (if (resource.hasNonce) 8 else 0) or
            (if (resource.hasIntegrity) 16 else 0) or (if (resource.baseMayDiffer) 32 else 0) or
            (if (resource.dynamic) 64 else 0) or (if (resource.parserInsertedClassic) 128 else 0)
        return evaluate(usedExternal, "external") { RustBindings.external(payload, flags) }
    }

    private fun urlFacts(url: URI?): List<String> {
        if (url == null) return listOf("-")
        val flags = (if (url.rawAuthority != null) 1 else 0) or (if (url.rawUserInfo != null) 2 else 0)
        return listOf(
            "+", url.scheme.orEmpty(), url.host.orEmpty(),
            url.port.takeUnless { it == -1 }?.toString().orEmpty(), url.rawPath.orEmpty(), flags.toString()
        )
    }

    private fun evaluate(used: AtomicBoolean, operation: String, call: () -> Int): Decision? {
        if (disabled.get()) return null
        val packed = try {
            call()
        } catch (_: LinkageError) {
            disable("has an incompatible JNI entry point")
            return null
        }
        return decode(packed)?.also {
            if (used.compareAndSet(false, true)) {
                log.info("CSP Inspector evaluated an observation for " + operation + " through the Rust core.")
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
            8 -> "img-src"
            9 -> "frame-src"
            10 -> "child-src"
            11 -> "connect-src"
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
            14 -> EvaluationReason.SCRIPT_NONCE
            15 -> EvaluationReason.PARSER_INSERTED_SCRIPT_BLOCKED
            16 -> UnknownReason.MISSING_ORIGIN
            17 -> UnknownReason.DOCUMENT_BASE
            18 -> UnknownReason.DYNAMIC_URL
            19 -> UnknownReason.INTEGRITY
            20 -> UnknownReason.BROWSER_URL
            21 -> UnknownReason.FETCH_URL
            22 -> UnknownReason.JAVASCRIPT_URL
            23 -> UnknownReason.OBJECT_URL
            24 -> UnknownReason.SOURCE_EXPRESSION
            25 -> EvaluationReason.URL_BLOCKED
            26 -> EvaluationReason.URL_ALLOWED
            27 -> EvaluationReason.STYLE_NONCE
            else -> return null
        }
        return Decision(verdict, directive, reason)
    }
}
