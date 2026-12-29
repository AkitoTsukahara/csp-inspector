package dev.cspinspector.ide.extract.html

import com.intellij.psi.PsiFile
import com.intellij.psi.xml.XmlAttribute
import com.intellij.psi.xml.XmlTag
import dev.cspinspector.ide.extract.CspSourceAnalysis
import dev.cspinspector.ide.extract.PsiObservation
import dev.cspinspector.ide.extract.visitSubtree

/** Script and handler PSI in the HTML view already uses the host document's offsets. */
internal class HtmlEmbeddedJavaScript(file: PsiFile, observe: (PsiObservation) -> Unit) {
    private val visitor by lazy { CspSourceAnalysis.embeddedJavaScriptVisitor(file, observe) }

    fun inspectScript(tag: XmlTag) {
        val javascript = visitor ?: return
        // Opening-tag handlers are inspected separately.
        generateSequence(tag.firstChild) { it.nextSibling }
            .filterNot { it is XmlAttribute }
            .forEach { it.visitSubtree(javascript) }
    }

    fun inspectHandler(attribute: XmlAttribute) {
        val javascript = visitor ?: return
        attribute.valueElement?.visitSubtree(javascript)
    }
}
