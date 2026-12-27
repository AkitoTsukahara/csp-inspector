package dev.cspinspector.ide

import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.xml.XmlAttribute
import com.intellij.psi.xml.XmlTag
import dev.cspinspector.core.*
import java.util.Locale

internal class CspHtmlAnalysis : CspSourceAnalyzer {
    override fun visitor(file: PsiFile, config: InspectorConfig, reportFinding: (CspFinding) -> Unit): PsiElementVisitor {
        val evaluator = PolicyEvaluator(config.policy, config.origin)
        val baseMayDiffer by lazy {
            PsiTreeUtil.findChildrenOfType(file, XmlTag::class.java)
                .any { it.localName.equals("base", true) && it.getAttribute("href") != null }
        }

        fun report(element: PsiElement, decision: Decision, rule: CspRule, nameLength: Int? = null) {
            if (decision.verdict == Verdict.ALLOWED) return
            // Highlight the opening tag name, not its entire subtree.
            val range = if (nameLength != null && element.textLength >= nameLength + 1 && element.text.startsWith("<"))
                TextRange(1, nameLength + 1) else null
            reportFinding(CspFinding(element, range, rule, decision))
        }

        return object : PsiElementVisitor() {
            override fun visitElement(element: PsiElement) {
                ProgressManager.checkCanceled()
                if (element !is XmlTag) return
                val tag = element
                val tagName = tag.localName.lowercase(Locale.ROOT)
                val attrs = tag.attributes.associateBy { it.name.lowercase(Locale.ROOT) }
                val nonce = attrs["nonce"]?.value
                val literalNonce = nonce?.takeUnless(::isDynamic)
                val hasNonce = "nonce" in attrs

                fun inline(kind: ResourceKind, content: String?, rule: CspRule) {
                    if (content.isNullOrBlank()) return
                    // Raw HTML block contents are not guaranteed to be the rendered bytes.
                    // Do not claim a hash mismatch from PSI text in the first release.
                    report(tag, evaluator.evaluateInline(InlineResource(kind, text = null,
                        nonce = literalNonce, hasNonce = hasNonce, dynamic = isDynamic(content))),
                        rule, tag.name.length)
                }

                fun external(attr: XmlAttribute?, kind: ResourceKind, rule: CspRule) {
                    if (config.baseline) return // no assumed URL allowlist
                    val url = attr?.value?.takeIf { it.isNotBlank() } ?: return
                    report(attr, evaluator.evaluateExternal(ExternalResource(
                        kind, url, literalNonce, hasNonce, "integrity" in attrs, baseMayDiffer,
                        isDynamic(url) || url.contains('&') || url.contains('\\'))), rule)
                }

                for ((name, attribute) in attrs) {
                    val value = attribute.value ?: continue
                    if (value.isBlank()) continue
                    when {
                        name in EVENT_ATTRIBUTES -> report(attribute, evaluator.evaluateInline(
                            InlineResource(ResourceKind.SCRIPT_ATTRIBUTE, dynamic = isDynamic(value))),
                            CspRule.INLINE_EVENT_HANDLER)
                        name == "style" -> report(attribute, evaluator.evaluateInline(
                            InlineResource(ResourceKind.STYLE_ATTRIBUTE, dynamic = isDynamic(value))),
                            CspRule.STYLE_ATTRIBUTE)
                        tagName in setOf("a", "area") && name == "href" &&
                            value.trimStart().startsWith("javascript:", ignoreCase = true) ->
                            report(attribute, evaluator.evaluateInline(
                                InlineResource(ResourceKind.JAVASCRIPT_URL, dynamic = isDynamic(value))),
                                CspRule.JAVASCRIPT_URL)
                    }
                }

                when (tagName) {
                    "script" -> {
                        val type = attrs["type"]?.value?.trim()?.lowercase(Locale.ROOT).orEmpty()
                        // Data blocks, import maps and speculation rules are outside this subset.
                        if (type.isEmpty() || type == "module" || type.substringBefore(';') in SCRIPT_TYPES) {
                            if ("src" in attrs) external(attrs["src"], ResourceKind.SCRIPT_ELEMENT,
                                CspRule.EXTERNAL_SCRIPT)
                            else inline(ResourceKind.SCRIPT_ELEMENT, tag.value.text, CspRule.INLINE_SCRIPT)
                        }
                    }
                    "style" -> {
                        val type = attrs["type"]?.value?.trim()?.lowercase(Locale.ROOT)
                        if (type.isNullOrEmpty() || type == "text/css")
                            inline(ResourceKind.STYLE_ELEMENT, tag.value.text, CspRule.INLINE_STYLE)
                    }
                    "link" -> if (attrs["rel"]?.value?.split(Regex("\\s+"))
                            ?.any { it.equals("stylesheet", true) } == true)
                        external(attrs["href"], ResourceKind.STYLE_ELEMENT, CspRule.EXTERNAL_STYLESHEET)
                    "img" -> external(attrs["src"], ResourceKind.IMAGE, CspRule.IMAGE_URL)
                    "iframe" -> if ("srcdoc" !in attrs) external(attrs["src"], ResourceKind.FRAME, CspRule.FRAME_URL)
                }
            }
        }
    }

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
