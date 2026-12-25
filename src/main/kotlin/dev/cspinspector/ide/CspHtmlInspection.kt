package dev.cspinspector.ide

import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemHighlightType
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.xml.XmlAttribute
import com.intellij.psi.xml.XmlTag
import dev.cspinspector.core.*
import java.util.Locale

class CspHtmlInspection : LocalInspectionTool() {
    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor {
        val file = holder.file
        val config = when (val resolution = resolveConfig(file)) {
            is ConfigResolution.Valid -> resolution.config
            is ConfigResolution.Invalid -> {
                holder.registerProblem(file, "CSP Inspector: invalid $CONFIG_FILENAME; ${resolution.reason}.",
                    ProblemHighlightType.WEAK_WARNING)
                return PsiElementVisitor.EMPTY_VISITOR
            }
        }
        val root = file.project.basePath
        val path = file.virtualFile?.path
        if (root != null && path != null && path.startsWith(root.trimEnd('/') + "/")) {
            val relative = path.removePrefix(root.trimEnd('/') + "/")
            if (config.isExcluded(relative)) return PsiElementVisitor.EMPTY_VISITOR
        }
        val evaluator = PolicyEvaluator(config.policy, config.origin)
        val baseMayDiffer by lazy {
            PsiTreeUtil.findChildrenOfType(file, XmlTag::class.java)
                .any { it.localName.equals("base", true) && it.getAttribute("href") != null }
        }

        fun report(element: PsiElement, decision: Decision, rule: String, label: String, nameLength: Int? = null) {
            if (decision.verdict == Verdict.ALLOWED) return
            if (decision.verdict == Verdict.UNKNOWN && !config.reportUnknown) return
            val level = if (config.baseline || decision.verdict == Verdict.UNKNOWN)
                ProblemHighlightType.WEAK_WARNING else ProblemHighlightType.GENERIC_ERROR_OR_WARNING
            val message = when {
                config.baseline -> "$rule: $label may prevent strict CSP adoption"
                decision.verdict == Verdict.UNKNOWN -> "$rule: $label cannot be verified statically (${decision.directive})"
                else -> "$rule: $label not allowed by ${decision.directive}"
            }
            // Highlight the opening tag name, not its entire subtree.
            if (nameLength != null && element.textLength >= nameLength + 1 && element.text.startsWith("<")) {
                holder.registerProblem(element, message, level, TextRange(1, nameLength + 1))
            } else holder.registerProblem(element, message, level)
        }

        return object : PsiElementVisitor() {
            override fun visitElement(element: PsiElement) {
                if (element !is XmlTag) return
                val tag = element
                val tagName = tag.localName.lowercase(Locale.ROOT)
                val attrs = tag.attributes.associateBy { it.name.lowercase(Locale.ROOT) }
                val nonce = attrs["nonce"]?.value
                val literalNonce = nonce?.takeUnless(::isDynamic)
                val hasNonce = "nonce" in attrs

                fun inline(kind: ResourceKind, content: String?, rule: String, label: String) {
                    if (content.isNullOrBlank()) return
                    // Raw HTML block contents are not guaranteed to be the rendered bytes.
                    // Do not claim a hash mismatch from PSI text in the first release.
                    report(tag, evaluator.evaluateInline(InlineResource(kind, text = null,
                        nonce = literalNonce, hasNonce = hasNonce, dynamic = isDynamic(content))),
                        rule, label, tag.name.length)
                }

                fun external(attr: XmlAttribute?, kind: ResourceKind, rule: String, label: String) {
                    if (config.baseline) return // no assumed URL allowlist
                    val url = attr?.value?.takeIf { it.isNotBlank() } ?: return
                    report(attr, evaluator.evaluateExternal(ExternalResource(
                        kind, url, literalNonce, hasNonce, "integrity" in attrs, baseMayDiffer,
                        isDynamic(url) || url.contains('&') || url.contains('\\'))), rule, label)
                }

                for ((name, attribute) in attrs) {
                    val value = attribute.value ?: continue
                    if (value.isBlank()) continue
                    when {
                        name in EVENT_ATTRIBUTES -> report(attribute, evaluator.evaluateInline(
                            InlineResource(ResourceKind.SCRIPT_ATTRIBUTE, dynamic = isDynamic(value))),
                            "CSP002", "Inline event handler")
                        name == "style" -> report(attribute, evaluator.evaluateInline(
                            InlineResource(ResourceKind.STYLE_ATTRIBUTE, dynamic = isDynamic(value))),
                            "CSP008", "Inline style attribute")
                        tagName in setOf("a", "area") && name == "href" &&
                            value.trimStart().startsWith("javascript:", ignoreCase = true) ->
                            report(attribute, evaluator.evaluateInline(
                                InlineResource(ResourceKind.JAVASCRIPT_URL, dynamic = isDynamic(value))),
                                "CSP003", "javascript: URL")
                    }
                }

                when (tagName) {
                    "script" -> {
                        val type = attrs["type"]?.value?.trim()?.lowercase(Locale.ROOT).orEmpty()
                        // Data blocks, import maps and speculation rules are outside this subset.
                        if (type.isEmpty() || type == "module" || type.substringBefore(';') in SCRIPT_TYPES) {
                            if ("src" in attrs) external(attrs["src"], ResourceKind.SCRIPT_ELEMENT,
                                "CSP009", "External script")
                            else inline(ResourceKind.SCRIPT_ELEMENT, tag.value.text, "CSP001", "Inline script")
                        }
                    }
                    "style" -> {
                        val type = attrs["type"]?.value?.trim()?.lowercase(Locale.ROOT)
                        if (type.isNullOrEmpty() || type == "text/css")
                            inline(ResourceKind.STYLE_ELEMENT, tag.value.text, "CSP007", "Inline style block")
                    }
                    "link" -> if (attrs["rel"]?.value?.split(Regex("\\s+"))
                            ?.any { it.equals("stylesheet", true) } == true)
                        external(attrs["href"], ResourceKind.STYLE_ELEMENT, "CSP010", "External stylesheet")
                    "img" -> external(attrs["src"], ResourceKind.IMAGE, "CSP011", "Image URL")
                    "iframe" -> if ("srcdoc" !in attrs) external(attrs["src"], ResourceKind.FRAME, "CSP013", "Frame URL")
                }
            }
        }
    }

    private sealed interface ConfigResolution {
        data class Valid(val config: InspectorConfig) : ConfigResolution
        data class Invalid(val reason: String) : ConfigResolution
    }

    private fun resolveConfig(file: PsiFile): ConfigResolution {
        val project = file.project
        val root = project.basePath ?: return ConfigResolution.Valid(InspectorConfig.baseline())
        val config = LocalFileSystem.getInstance().findFileByPath(root.trimEnd('/') + "/" + CONFIG_FILENAME)
            ?: return ConfigResolution.Valid(InspectorConfig.baseline())
        return try {
            if (config.isDirectory || config.length > 128 * 1024)
                return ConfigResolution.Invalid("Expected a file no larger than 128 KiB")
            val text = PsiManager.getInstance(project).findFile(config)?.text ?: VfsUtilCore.loadText(config)
            ConfigResolution.Valid(InspectorConfig.parse(text))
        } catch (ex: com.intellij.openapi.progress.ProcessCanceledException) {
            throw ex
        } catch (ex: ConfigValidationException) {
            ConfigResolution.Invalid(ex.message ?: "Review the configuration")
        } catch (_: Exception) {
            ConfigResolution.Invalid("Unable to read the configuration")
        }
    }

    companion object {
        private fun isDynamic(text: String): Boolean =
            listOf("{{", "{%", "<%", "<?", "${'$'}{", "@php").any { it in text }

        private val SCRIPT_TYPES = setOf(
            "text/javascript", "application/javascript", "application/ecmascript", "text/ecmascript",
            "application/x-javascript", "text/jscript", "text/livescript", "text/x-javascript"
        )
        // Deliberately enumerated; not every HTML attribute beginning in "on" is an event handler.
        private val EVENT_ATTRIBUTES = setOf(
            "onclick", "ondblclick", "onauxclick", "oncontextmenu", "oninput", "onchange", "onsubmit",
            "onreset", "onfocus", "onblur", "onfocusin", "onfocusout", "onload", "onerror", "onabort",
            "onkeydown", "onkeyup", "onkeypress", "onmousedown", "onmouseup", "onmousemove",
            "onmouseenter", "onmouseleave", "onmouseover", "onmouseout", "onwheel", "onscroll",
            "onpointerdown", "onpointerup", "onpointermove", "onpointerenter", "onpointerleave",
            "ontouchstart", "ontouchmove", "ontouchend", "ontouchcancel", "ondrag", "ondragstart",
            "ondragend", "ondragover", "ondrop", "oncopy", "oncut", "onpaste", "onbeforeinput",
            "onanimationstart", "onanimationend", "ontransitionend", "onplay", "onpause", "onended",
            "onresize", "ontoggle", "oninvalid", "onselect", "onbeforeunload", "onunload"
        )
    }
}
