package dev.cspinspector.ide.extract.html

import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.xml.XmlAttribute
import com.intellij.psi.xml.XmlTag
import com.intellij.psi.xml.XmlTokenType
import com.intellij.xml.util.XmlUtil
import dev.cspinspector.application.scan.scanExtension
import dev.cspinspector.domain.evaluation.CspResource
import dev.cspinspector.domain.evaluation.ExternalResource
import dev.cspinspector.domain.evaluation.InlineResource
import dev.cspinspector.domain.evaluation.ResourceKind
import dev.cspinspector.domain.rule.CspRule
import dev.cspinspector.ide.extract.PsiObservation
import dev.cspinspector.ide.extract.PsiSourceLocation
import dev.cspinspector.ide.extract.CspSourceAnalyzer
import java.util.Locale

internal class CspHtmlAnalysis : CspSourceAnalyzer {
    override fun visitor(file: PsiFile, observe: (PsiObservation) -> Unit): PsiElementVisitor =
        visitor(file, PlainHtmlSyntax, observe)

    fun visitor(file: PsiFile, syntax: HtmlTemplateSyntax, observe: (PsiObservation) -> Unit): PsiElementVisitor {
        val embedded = HtmlEmbeddedJavaScript(file, observe)
        val baseMayDiffer by lazy {
            PsiTreeUtil.findChildrenOfType(file, XmlTag::class.java)
                .any { it.localName.equals("base", true) && it.getAttribute("href") != null }
        }

        fun report(element: PsiElement, resource: CspResource, rule: CspRule, nameLength: Int? = null) {
            // Highlight the opening tag name, not its entire subtree.
            val range = if (nameLength != null && element.textLength >= nameLength + 1 && element.text.startsWith("<"))
                TextRange(1, nameLength + 1) else null
            observe(PsiObservation(rule, resource, PsiSourceLocation(element, range)))
        }

        return object : PsiElementVisitor() {
            override fun visitElement(element: PsiElement) {
                ProgressManager.checkCanceled()
                if (element !is XmlTag || !syntax.accepts(element, file)) return
                val tag = element
                val tagName = tag.localName.lowercase(Locale.ROOT)
                val attrs = tag.attributes.associateBy { it.name.lowercase(Locale.ROOT) }
                val navigationAttribute = HtmlScriptAttributes.navigationAttribute(tag, attrs)
                val navigation = navigationAttribute?.let(attrs::get)
                val isJavaScriptNavigation = navigation?.let(HtmlScriptAttributes::isJavaScriptUrl) == true
                val dynamicOpeningTag = syntax.hasGeneratedAttributes(tag)

                fun dynamicValue(attr: XmlAttribute?): Boolean =
                    attr != null && (attr.value?.let(::isDynamic) == true || syntax.containsGeneratedCode(attr))

                val nonce = attrs["nonce"]
                val literalNonce = nonce?.value?.takeUnless { dynamicOpeningTag || dynamicValue(nonce) }
                val hasNonce = nonce != null
                val dynamicNonce = syntax.mayRenderDifferentAttributeValue(dynamicValue(nonce))

                val templatePrefix by lazy { syntax.literalBodyPrefix(tag, file) }

                fun inline(kind: ResourceKind, rule: CspRule, dynamicType: Boolean) {
                    val content = tag.value.text
                    if (content.isBlank() && templatePrefix == null) return
                    // If the body starts with literal content, subsequent interpolation cannot make it empty.
                    // Keep the rendered bytes unknown so the evaluator still defers applicable hash checks.
                    val staticPrefix = templatePrefix ?: content
                    val firstMarker = staticPrefix.indexOfAny(templateMarkers).takeIf { it >= 0 } ?: staticPrefix.length
                    val bodyMayBeEmpty = staticPrefix.subSequence(0, firstMarker).isBlank()
                    report(tag, InlineResource(kind, text = null,
                        nonce = literalNonce, hasNonce = hasNonce,
                        dynamic = dynamicOpeningTag || dynamicNonce || dynamicType || bodyMayBeEmpty),
                        rule, tag.name.length)
                }

                fun external(attr: XmlAttribute?, kind: ResourceKind, rule: CspRule,
                             dynamicType: Boolean = false, parserInsertedClassic: Boolean = false) {
                    if (attr == null) return
                    val dynamic = dynamicValue(attr) || dynamicOpeningTag || dynamicType ||
                        (kind == ResourceKind.SCRIPT_ELEMENT && dynamicNonce)
                    val url = attr.value.orEmpty()
                    if (url.isBlank() && !dynamic) return
                    val externalNonce = literalNonce?.takeUnless {
                        (kind == ResourceKind.SCRIPT_ELEMENT || kind == ResourceKind.STYLE_ELEMENT) &&
                            ('&' in it || tag.attributes.count { attribute -> attribute.name.equals("nonce", true) } > 1)
                    }
                    report(attr, ExternalResource(
                        kind, url, externalNonce, hasNonce, "integrity" in attrs, baseMayDiffer,
                        dynamic || url.contains('&') || url.contains('\\'), parserInsertedClassic), rule)
                }

                for ((name, attribute) in attrs) {
                    val value = attribute.value.orEmpty()
                    val dynamic = dynamicValue(attribute)
                    if (value.isBlank() && !dynamic) continue
                    when {
                        HtmlScriptAttributes.isEventHandler(tag, name) -> {
                            report(attribute, InlineResource(ResourceKind.SCRIPT_ATTRIBUTE, dynamic = dynamic || dynamicOpeningTag),
                                CspRule.INLINE_EVENT_HANDLER)
                            if (!dynamic && !dynamicOpeningTag) embedded.inspectHandler(attribute)
                        }
                        name == "style" -> report(attribute,
                            InlineResource(ResourceKind.STYLE_ATTRIBUTE, dynamic = dynamic || dynamicOpeningTag),
                            CspRule.STYLE_ATTRIBUTE)
                        name == navigationAttribute && (isJavaScriptNavigation ||
                            name == "href" && syntax.mayRenderDifferentAttributeValue(dynamic)) ->
                            report(attribute,
                                InlineResource(ResourceKind.JAVASCRIPT_URL, dynamic = dynamic || dynamicOpeningTag),
                                CspRule.JAVASCRIPT_URL)
                    }
                }

                val dynamicType = syntax.mayRenderDifferentAttributeValue(dynamicValue(attrs["type"]))
                when (tagName) {
                    "script" -> {
                        val type = attrs["type"]?.value?.trim()?.lowercase(Locale.ROOT).orEmpty()
                        // Data blocks, import maps and speculation rules are outside this subset.
                        if (dynamicType || type.isEmpty() || type == "module" || type.substringBefore(';') in SCRIPT_TYPES) {
                            if ("src" in attrs) {
                                val parserInsertedClassic = syntax === PlainHtmlSyntax && (type.isEmpty() || type in SCRIPT_TYPES) &&
                                    isParserInsertedClassic(tag, file, attrs)
                                external(attrs["src"], ResourceKind.SCRIPT_ELEMENT,
                                    CspRule.EXTERNAL_SCRIPT, dynamicType, parserInsertedClassic)
                            } else {
                                inline(ResourceKind.SCRIPT_ELEMENT, CspRule.INLINE_SCRIPT, dynamicType)
                                if (!dynamicType && !dynamicOpeningTag && templatePrefix == null)
                                    embedded.inspectScript(tag)
                            }
                        }
                    }
                    "style" -> {
                        val type = attrs["type"]?.value?.trim()?.lowercase(Locale.ROOT)
                        if (dynamicType || type.isNullOrEmpty() || type == "text/css")
                            inline(ResourceKind.STYLE_ELEMENT, CspRule.INLINE_STYLE, dynamicType)
                    }
                    "link" -> {
                        val dynamicRel = syntax.mayRenderDifferentAttributeValue(dynamicValue(attrs["rel"]))
                        if (dynamicRel || attrs["rel"]?.value?.split(Regex("\\s+"))
                                ?.any { it.equals("stylesheet", true) } == true)
                            external(attrs["href"], ResourceKind.STYLE_ELEMENT, CspRule.EXTERNAL_STYLESHEET, dynamicRel)
                    }
                    "img" -> external(attrs["src"], ResourceKind.IMAGE, CspRule.IMAGE_URL)
                    "iframe" -> if ("srcdoc" !in attrs && !isJavaScriptNavigation)
                        external(attrs["src"], ResourceKind.FRAME, CspRule.FRAME_URL)
                }
            }
        }
    }

    private fun isParserInsertedClassic(tag: XmlTag, file: PsiFile, attrs: Map<String, XmlAttribute>): Boolean {
        if (scanExtension(file.name) !in setOf("html", "htm") || !tag.name.equals("script", true) ||
            tag.namespace !in setOf("", XmlUtil.HTML_URI, XmlUtil.XHTML_URI) ||
            "nomodule" in attrs || ("type" !in attrs && !attrs["language"]?.value.isNullOrEmpty()) ||
            attrs.size != tag.attributes.size) return false
        val end = tag.node.findChildByType(XmlTokenType.XML_TAG_END)?.textRange?.endOffset ?: return false
        val openingTag = file.viewProvider.contents.subSequence(tag.textRange.startOffset, end)
        return !isDynamic(openingTag.toString()) && generateSequence(tag.parentTag) { it.parentTag }
            .none { it.localName.lowercase(Locale.ROOT) in uncertainScriptAncestors }
    }

    private val uncertainScriptAncestors = setOf("template", "noscript", "iframe", "noframes", "svg", "math")

    private val templateMarkers = listOf("{{", "{%", "<%", "<?", "${'$'}{", "@php")

    private fun isDynamic(text: String): Boolean = text.indexOfAny(templateMarkers) >= 0

    private val SCRIPT_TYPES = setOf(
        "text/javascript", "application/javascript", "application/ecmascript", "text/ecmascript",
        "application/x-javascript", "text/jscript", "text/livescript", "text/x-javascript"
    )
}
