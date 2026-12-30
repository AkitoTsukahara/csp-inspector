package dev.cspinspector.ide.extract.html

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.xml.XmlTag

internal interface HtmlTemplateSyntax {
    fun accepts(tag: XmlTag, file: PsiFile): Boolean = true
    fun hasGeneratedAttributes(tag: XmlTag): Boolean = false
    fun containsGeneratedCode(element: PsiElement): Boolean = false
    fun literalBodyPrefix(tag: XmlTag, file: PsiFile): CharSequence? = null
    fun mayRenderDifferentAttributeValue(dynamic: Boolean): Boolean = false
}

internal object PlainHtmlSyntax : HtmlTemplateSyntax
