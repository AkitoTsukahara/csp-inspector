package dev.cspinspector.ide.extract.blade

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.templateLanguages.OuterLanguageElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.xml.XmlAttribute
import com.intellij.psi.xml.XmlTag
import com.intellij.psi.xml.XmlToken
import com.intellij.psi.xml.XmlTokenType
import dev.cspinspector.ide.extract.html.HtmlTemplateSyntax

internal object BladeTemplateSyntax : HtmlTemplateSyntax {
    override fun accepts(tag: XmlTag, file: PsiFile): Boolean =
        tag.containingFile == file && !tag.name.startsWith("x-") && !tag.name.startsWith("x:")

    override fun mayRenderDifferentAttributeValue(dynamic: Boolean): Boolean = dynamic

    // Blade directives among attributes can add or replace CSP-relevant attributes at render time.
    override fun hasGeneratedAttributes(tag: XmlTag): Boolean =
        tagParts(tag).takeWhile { !isOpeningTagEnd(it) }.any { it !is XmlAttribute && containsGeneratedCode(it) }

    private fun tagParts(tag: PsiElement): Sequence<PsiElement> = generateSequence(tag.firstChild) { it.nextSibling }

    private fun isOpeningTagEnd(element: PsiElement): Boolean =
        element is XmlToken && element.tokenType in openingTagEnds

    override fun literalBodyPrefix(tag: XmlTag, file: PsiFile): CharSequence? {
        val openingEnd = tagParts(tag).firstOrNull(::isOpeningTagEnd) ?: return null
        val templateCode = generateSequence(openingEnd.nextSibling) { it.nextSibling }
            .takeWhile { it !is XmlToken || it.tokenType != XmlTokenType.XML_END_TAG_START }
            .firstNotNullOfOrNull(::firstTemplateCode) ?: return null
        return file.viewProvider.contents.subSequence(openingEnd.textRange.endOffset, templateCode.textRange.startOffset)
    }

    override fun containsGeneratedCode(element: PsiElement): Boolean = firstTemplateCode(element) != null

    private fun firstTemplateCode(element: PsiElement): PsiElement? =
        if (element is OuterLanguageElement) element else PsiTreeUtil.findChildOfType(element, OuterLanguageElement::class.java)

    private val openingTagEnds = setOf(XmlTokenType.XML_TAG_END, XmlTokenType.XML_EMPTY_ELEMENT_END)
}
