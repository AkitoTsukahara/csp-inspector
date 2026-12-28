package dev.cspinspector.ide

import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.PsiFile
import com.intellij.psi.templateLanguages.OuterLanguageElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.xml.XmlAttribute
import com.intellij.psi.xml.XmlTag
import com.intellij.psi.xml.XmlToken
import com.intellij.psi.xml.XmlTokenType
import dev.cspinspector.core.*
import java.util.Locale

internal class CspHtmlAnalysis : CspSourceAnalyzer {
    override fun visitor(file: PsiFile, config: InspectorConfig, reportFinding: (CspFinding) -> Unit): PsiElementVisitor =
        visitor(file, config, blade = false, reportFinding)

    fun visitor(file: PsiFile, config: InspectorConfig, blade: Boolean, reportFinding: (CspFinding) -> Unit): PsiElementVisitor {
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
                if (element !is XmlTag || blade && !belongsToTemplateView(element, file)) return
                val tag = element
                val tagName = tag.localName.lowercase(Locale.ROOT)
                if (blade && (tag.name.startsWith("x-") || tag.name.startsWith("x:"))) return
                val attrs = tag.attributes.associateBy { it.name.lowercase(Locale.ROOT) }
                val dynamicOpeningTag = blade && hasTemplateAttributes(tag)

                fun dynamicValue(attr: XmlAttribute?): Boolean =
                    attr != null && (attr.value?.let(::isDynamic) == true || blade && hasTemplateCode(attr))

                val nonce = attrs["nonce"]
                val literalNonce = nonce?.value?.takeUnless { dynamicOpeningTag || dynamicValue(nonce) }
                val hasNonce = nonce != null
                val dynamicNonce = blade && dynamicValue(nonce)

                fun inline(kind: ResourceKind, rule: CspRule, dynamicType: Boolean) {
                    val dynamicBody = blade && tagParts(tag)
                        .dropWhile { !isOpeningTagEnd(it) }.drop(1)
                        .takeWhile { it !is XmlToken || it.tokenType != XmlTokenType.XML_END_TAG_START }
                        .any(::hasTemplateCode)
                    val content = tag.value.text
                    if (content.isBlank() && !dynamicBody) return
                    // Raw HTML block contents are not guaranteed to be the rendered bytes.
                    // Do not claim a hash mismatch from PSI text in the first release.
                    report(tag, evaluator.evaluateInline(InlineResource(kind, text = null,
                        nonce = literalNonce, hasNonce = hasNonce,
                        dynamic = dynamicOpeningTag || dynamicNonce || dynamicType || dynamicBody || isDynamic(content))),
                        rule, tag.name.length)
                }

                fun external(attr: XmlAttribute?, kind: ResourceKind, rule: CspRule, dynamicType: Boolean = false) {
                    if (config.baseline || attr == null) return
                    val dynamic = dynamicValue(attr) || dynamicOpeningTag || dynamicType ||
                        (kind == ResourceKind.SCRIPT_ELEMENT && dynamicNonce)
                    val url = attr.value.orEmpty()
                    if (url.isBlank() && !dynamic) return
                    report(attr, evaluator.evaluateExternal(ExternalResource(
                        kind, url, literalNonce, hasNonce, "integrity" in attrs, baseMayDiffer,
                        dynamic || url.contains('&') || url.contains('\\'))), rule)
                }

                for ((name, attribute) in attrs) {
                    val value = attribute.value.orEmpty()
                    val dynamic = dynamicValue(attribute)
                    if (value.isBlank() && !dynamic) continue
                    when {
                        name in EVENT_ATTRIBUTES -> report(attribute, evaluator.evaluateInline(
                            InlineResource(ResourceKind.SCRIPT_ATTRIBUTE, dynamic = dynamic || dynamicOpeningTag)),
                            CspRule.INLINE_EVENT_HANDLER)
                        name == "style" -> report(attribute, evaluator.evaluateInline(
                            InlineResource(ResourceKind.STYLE_ATTRIBUTE, dynamic = dynamic || dynamicOpeningTag)),
                            CspRule.STYLE_ATTRIBUTE)
                        tagName in setOf("a", "area") && name == "href" &&
                            (value.trimStart().startsWith("javascript:", ignoreCase = true) || blade && dynamic) ->
                            report(attribute, evaluator.evaluateInline(
                                InlineResource(ResourceKind.JAVASCRIPT_URL, dynamic = dynamic || dynamicOpeningTag)),
                                CspRule.JAVASCRIPT_URL)
                    }
                }

                val dynamicType = blade && dynamicValue(attrs["type"])
                when (tagName) {
                    "script" -> {
                        val type = attrs["type"]?.value?.trim()?.lowercase(Locale.ROOT).orEmpty()
                        // Data blocks, import maps and speculation rules are outside this subset.
                        if (dynamicType || type.isEmpty() || type == "module" || type.substringBefore(';') in SCRIPT_TYPES) {
                            if ("src" in attrs) external(attrs["src"], ResourceKind.SCRIPT_ELEMENT,
                                CspRule.EXTERNAL_SCRIPT, dynamicType)
                            else inline(ResourceKind.SCRIPT_ELEMENT, CspRule.INLINE_SCRIPT, dynamicType)
                        }
                    }
                    "style" -> {
                        val type = attrs["type"]?.value?.trim()?.lowercase(Locale.ROOT)
                        if (dynamicType || type.isNullOrEmpty() || type == "text/css")
                            inline(ResourceKind.STYLE_ELEMENT, CspRule.INLINE_STYLE, dynamicType)
                    }
                    "link" -> {
                        val dynamicRel = blade && dynamicValue(attrs["rel"])
                        if (dynamicRel || attrs["rel"]?.value?.split(Regex("\\s+"))
                                ?.any { it.equals("stylesheet", true) } == true)
                            external(attrs["href"], ResourceKind.STYLE_ELEMENT, CspRule.EXTERNAL_STYLESHEET, dynamicRel)
                    }
                    "img" -> external(attrs["src"], ResourceKind.IMAGE, CspRule.IMAGE_URL)
                    "iframe" -> if ("srcdoc" !in attrs) external(attrs["src"], ResourceKind.FRAME, CspRule.FRAME_URL)
                }
            }
        }
    }

    private fun belongsToTemplateView(element: PsiElement, file: PsiFile): Boolean = element.containingFile == file

    // Blade directives among attributes can add or replace CSP-relevant attributes at render time.
    private fun hasTemplateAttributes(tag: XmlTag): Boolean =
        tagParts(tag).takeWhile { !isOpeningTagEnd(it) }.any { it !is XmlAttribute && hasTemplateCode(it) }

    private fun tagParts(tag: PsiElement): Sequence<PsiElement> = generateSequence(tag.firstChild) { it.nextSibling }

    private fun isOpeningTagEnd(element: PsiElement): Boolean =
        element is XmlToken && element.tokenType in openingTagEnds

    private fun hasTemplateCode(element: PsiElement): Boolean =
        element is OuterLanguageElement || PsiTreeUtil.findChildOfType(element, OuterLanguageElement::class.java) != null

    private val openingTagEnds = setOf(XmlTokenType.XML_TAG_END, XmlTokenType.XML_EMPTY_ELEMENT_END)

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
