package dev.cspinspector.ide.extract.html

import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.xml.XmlAttribute
import com.intellij.psi.xml.XmlTag
import java.util.Locale

internal object HtmlScriptAttributes {
    fun isEventHandler(tag: XmlTag, name: String): Boolean {
        val element = tag.name.lowercase(Locale.ROOT)
        if (name in windowEvents) return element == "body" || element == "frameset"
        if (name !in globalEvents || '-' in element || ':' in element) return false
        // Inline SVG and MathML also expose the standard event attributes.
        return element in htmlElements || tag.namespace in foreignEventNamespaces
    }

    fun navigationAttribute(tag: XmlTag, attrs: Map<String, XmlAttribute>): String? =
        when (tag.name.lowercase(Locale.ROOT)) {
            "a", "area" -> "href"
            "iframe" -> "src".takeIf { "srcdoc" !in attrs }
            "frame" -> "src".takeIf { (tag.parent as? XmlTag)?.name.equals("frameset", true) }
            "form" -> "action".takeUnless { attrs["method"]?.value.equals("dialog", true) }
            "button" -> "formaction".takeIf {
                val type = attrs["type"]?.value?.lowercase(Locale.ROOT)
                (type == "submit" || type !in nonSubmitButtonTypes && "command" !in attrs && "commandfor" !in attrs) &&
                    usesNavigationSubmission(tag, attrs)
            }
            "input" -> "formaction".takeIf {
                attrs["type"]?.value?.lowercase(Locale.ROOT) in submitInputTypes && usesNavigationSubmission(tag, attrs)
            }
            else -> null
        }

    private fun usesNavigationSubmission(tag: XmlTag, attrs: Map<String, XmlAttribute>): Boolean {
        val method = attrs["formmethod"]?.value
        if (method.equals("dialog", true)) return false
        attrs["form"]?.let { return !it.value.isNullOrBlank() }
        val owner = generateSequence(PsiTreeUtil.getParentOfType(tag, XmlTag::class.java)) {
            PsiTreeUtil.getParentOfType(it, XmlTag::class.java)
        }.firstOrNull { it.name.equals("form", true) } ?: return false
        return method != null || !owner.getAttributeValue("method").equals("dialog", true)
    }

    fun isJavaScriptUrl(attribute: XmlAttribute): Boolean {
        val raw = attribute.value ?: return false
        val display = attribute.displayValue ?: return false
        // XML PSI leaves these HTML named references unchanged. Match them in the raw value
        // so an ampersand produced by another reference is never decoded a second time.
        val references = urlReferences.findAll(raw).iterator()
        val value = if (!references.hasNext()) display else buildString {
            var written = 0
            for (reference in references) {
                val start = attribute.physicalToDisplay(reference.range.first)
                val end = attribute.physicalToDisplay(reference.range.last + 1)
                if (start !in written..display.length || end !in start..display.length) continue
                append(display, written, start)
                append(urlReferenceCharacters.getValue(reference.value))
                written = end
            }
            append(display, written, display.length)
        }
        // The URL parser trims leading C0 controls and spaces and removes all ASCII tabs and newlines.
        val scheme = value.trimStart { it <= ' ' }.substringBefore(':', missingDelimiterValue = "")
            .filterNot { it == '\t' || it == '\n' || it == '\r' }
        return scheme.all { it <= '\u007f' } && scheme.equals("javascript", ignoreCase = true)
    }

    private val urlReferenceCharacters = mapOf("&Tab;" to '\t', "&NewLine;" to '\n', "&colon;" to ':')
    private val urlReferences = Regex(urlReferenceCharacters.keys.joinToString("|"))

    private val nonSubmitButtonTypes = setOf("button", "reset")
    private val submitInputTypes = setOf("submit", "image")
    private val foreignEventNamespaces = setOf("http://www.w3.org/2000/svg", "http://www.w3.org/1998/Math/MathML")

    // HTML Standard, indices.html#elements-3. Includes the foreign-content roots and selected legacy elements.
    private val htmlElements = setOf(
        "a", "abbr", "address", "area", "article", "aside", "audio", "b", "base", "bdi", "bdo", "blockquote",
        "body", "br", "button", "canvas", "caption", "cite", "code", "col", "colgroup", "data", "datalist", "dd",
        "del", "details", "dfn", "dialog", "div", "dl", "dt", "em", "embed", "fieldset", "figcaption", "figure",
        "footer", "form", "frame", "frameset", "h1", "h2", "h3", "h4", "h5", "h6", "head", "header", "hgroup", "hr", "html", "i", "iframe", "img",
        "input", "ins", "kbd", "label", "legend", "li", "link", "main", "map", "mark", "marquee", "math", "menu", "meta",
        "meter", "nav", "noscript", "object", "ol", "optgroup", "option", "output", "p", "param", "picture", "pre",
        "progress", "q", "rp", "rt", "ruby", "s", "samp", "script", "search", "section", "select",
        "selectedcontent", "slot", "small", "source", "span", "strong", "style", "sub", "summary", "sup", "svg", "table",
        "tbody", "td", "template", "textarea", "tfoot", "th", "thead", "time", "title", "tr", "track", "u", "ul",
        "var", "video", "wbr"
    )

    // HTML Standard, indices.html#ix-event-handlers, plus the existing UI, pointer and touch events.
    private val globalEvents = setOf(
        "onabort", "onanimationcancel", "onanimationend", "onanimationiteration", "onanimationstart", "onauxclick",
        "onbeforeinput", "onbeforematch", "onbeforetoggle", "onblur", "oncancel", "oncanplay", "oncanplaythrough",
        "onchange", "onclick", "onclose", "oncommand", "oncontextlost", "oncontextmenu", "oncontextrestored",
        "oncopy", "oncuechange", "oncut", "ondblclick", "ondrag", "ondragend", "ondragenter", "ondragleave",
        "ondragover", "ondragstart", "ondrop", "ondurationchange", "onemptied", "onended", "onerror", "onfocus",
        "onfocusin", "onfocusout", "onformdata", "ongotpointercapture", "oninput", "oninvalid", "onkeydown",
        "onkeypress", "onkeyup", "onload", "onloadeddata", "onloadedmetadata", "onloadstart",
        "onlostpointercapture", "onmousedown", "onmouseenter", "onmouseleave", "onmousemove", "onmouseout",
        "onmouseover", "onmouseup", "onpaste", "onpause", "onplay", "onplaying", "onpointercancel", "onpointerdown",
        "onpointerenter", "onpointerleave", "onpointermove", "onpointerout", "onpointerover", "onpointerup",
        "onprogress", "onratechange", "onreset", "onresize", "onscroll", "onscrollend", "onsecuritypolicyviolation",
        "onseeked", "onseeking", "onselect", "onslotchange", "onstalled", "onsubmit", "onsuspend", "ontimeupdate",
        "ontoggle", "ontouchcancel", "ontouchend", "ontouchmove", "ontouchstart", "ontransitioncancel",
        "ontransitionend", "ontransitionrun", "ontransitionstart", "onvolumechange", "onwaiting", "onwheel"
    )

    private val windowEvents = setOf(
        "onafterprint", "onbeforeprint", "onbeforeunload", "onhashchange", "onlanguagechange", "onmessage",
        "onmessageerror", "onoffline", "ononline", "onpagehide", "onpagereveal", "onpageshow", "onpageswap",
        "onpopstate", "onrejectionhandled", "onstorage", "onunhandledrejection", "onunload"
    )
}
