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
import java.nio.file.Path
import java.nio.file.InvalidPathException

class CspHtmlInspection : LocalInspectionTool() {
    override fun getStaticDescription(): String? = if (CspPreferences.read().diagnosticLanguage() == DiagnosticLanguage.JAPANESE)
        """<html><body>設定したCSPに抵触するHTML要素を検査します。設定がない場合は厳格なCSP導入の障害候補を検出します。
            プロジェクトルートまたは対象ディレクトリに <code>csp-inspector.json</code> を配置してください。動的な値など判定できないケースは違反と断定しません。
            <p>この検査はCSPの静的解析の一部であり、ブラウザ上の安全性を保証するものではありません。</p></body></html>""".trimIndent()
        else super.getStaticDescription()

    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor {
        val file = holder.file
        val preferences = CspPreferences.read()
        val language = preferences.diagnosticLanguage()
        val scope = configScope(file)
        if (scope != null && InspectorConfig.isDefaultExcluded(scope.projectRelativePath))
            return PsiElementVisitor.EMPTY_VISITOR
        val resolution = resolveConfig(file, scope)
        val config = when (resolution) {
            is ConfigResolution.Valid -> {
                val relative = scope?.relativeToConfiguration(resolution.directory)
                if (relative != null && resolution.config.isExcluded(relative.toString()))
                    return PsiElementVisitor.EMPTY_VISITOR
                resolution.config
            }
            is ConfigResolution.Invalid -> {
                val message = language.text("CSP Inspector: invalid $CONFIG_FILENAME; ",
                    "CSP Inspector: $CONFIG_FILENAME が無効です。") +
                    resolution.problem.message(language, resolution.field)
                holder.registerProblem(file, message,
                    ProblemHighlightType.WEAK_WARNING)
                return PsiElementVisitor.EMPTY_VISITOR
            }
        }
        val evaluator = PolicyEvaluator(config.policy, config.origin)
        val baseMayDiffer by lazy {
            PsiTreeUtil.findChildrenOfType(file, XmlTag::class.java)
                .any { it.localName.equals("base", true) && it.getAttribute("href") != null }
        }

        fun report(element: PsiElement, decision: Decision, rule: CspRule, nameLength: Int? = null) {
            val presentation = presentDiagnostic(rule, decision, config.baseline, config.reportUnknown,
                language, preferences.emphasizeAdoption) ?: return
            val level = if (presentation.emphasis == DiagnosticEmphasis.WEAK_WARNING)
                ProblemHighlightType.WEAK_WARNING else ProblemHighlightType.GENERIC_ERROR_OR_WARNING
            val message = presentation.message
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

    private sealed interface ConfigResolution {
        data class Valid(val config: InspectorConfig, val directory: Path? = null) : ConfigResolution
        data class Invalid(val problem: ConfigProblem, val field: String? = null) : ConfigResolution
    }

    private fun configScope(file: PsiFile): ConfigScope? {
        val root = file.project.basePath ?: return null
        val virtualFile = file.virtualFile ?: return null
        if (!virtualFile.isInLocalFileSystem) return null
        return try {
            ConfigScope.create(Path.of(root), Path.of(virtualFile.path))
        } catch (_: InvalidPathException) {
            null
        }
    }

    private fun resolveConfig(file: PsiFile, scope: ConfigScope?): ConfigResolution {
        val project = file.project
        val located = scope?.findNearest { path ->
            LocalFileSystem.getInstance().findFileByNioFile(path)
        } ?: return ConfigResolution.Valid(InspectorConfig.baseline())
        val config = located.config
        return try {
            if (config.isDirectory || config.length > 128 * 1024)
                return ConfigResolution.Invalid(ConfigProblem.TOO_LARGE)
            val text = PsiManager.getInstance(project).findFile(config)?.text ?: VfsUtilCore.loadText(config)
            ConfigResolution.Valid(InspectorConfig.parse(text), located.directory)
        } catch (ex: com.intellij.openapi.progress.ProcessCanceledException) {
            throw ex
        } catch (ex: ConfigValidationException) {
            ConfigResolution.Invalid(ex.problem, ex.field)
        } catch (_: Exception) {
            ConfigResolution.Invalid(ConfigProblem.UNREADABLE)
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
