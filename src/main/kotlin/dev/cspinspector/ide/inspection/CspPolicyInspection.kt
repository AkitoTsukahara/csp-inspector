package dev.cspinspector.ide.inspection

import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemHighlightType
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.json.psi.JsonArray
import com.intellij.json.psi.JsonFile
import com.intellij.json.psi.JsonObject
import com.intellij.json.psi.JsonStringLiteral
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.util.io.FileUtil
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import dev.cspinspector.adapter.config.ConfigValidationException
import dev.cspinspector.adapter.config.GsonConfigParser
import dev.cspinspector.adapter.i18n.message
import dev.cspinspector.application.config.CONFIG_FILENAME
import dev.cspinspector.application.config.ConfigProblem
import dev.cspinspector.application.config.MAX_CONFIG_BYTES
import dev.cspinspector.application.i18n.DiagnosticLanguage
import dev.cspinspector.domain.review.PolicyDiagnostics
import dev.cspinspector.domain.review.PolicyFindingKind
import dev.cspinspector.ide.nativecore.CspNativeValidation
import dev.cspinspector.ide.settings.CspPreferences

class CspPolicyInspection : LocalInspectionTool() {
    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor =
        object : PsiElementVisitor() {
            override fun visitFile(file: PsiFile) = inspectPolicy(file, holder)
        }

    private fun inspectPolicy(psi: PsiFile, holder: ProblemsHolder) {
        val file = psi as? JsonFile ?: return
        val virtualFile = file.virtualFile
        if (!file.name.equals(CONFIG_FILENAME, ignoreCase = virtualFile?.fileSystem?.isCaseSensitive == false)) return
        val language = CspPreferences.read().diagnosticLanguage()
        val config = try {
            if (file.textLength > MAX_CONFIG_BYTES || (virtualFile != null && virtualFile.length > MAX_CONFIG_BYTES &&
                    !FileDocumentManager.getInstance().isFileModified(virtualFile))) {
                throw ConfigValidationException(ConfigProblem.TOO_LARGE)
            }
            val text = file.text
            if (text.toByteArray(virtualFile?.charset ?: Charsets.UTF_8).size > MAX_CONFIG_BYTES) {
                throw ConfigValidationException(ConfigProblem.TOO_LARGE)
            }
            val root = file.project.basePath
            val directory = virtualFile?.takeIf { it.isInLocalFileSystem }?.parent
            val isProjectRoot = root == null || directory == null || !FileUtil.isAncestor(root, directory.path, true)
            GsonConfigParser.parse(text, isProjectRoot)
        } catch (error: ConfigValidationException) {
            val message = "CSP Inspector: " + error.problem.message(language, error.field)
            holder.registerProblem(validationTarget(file, error), message, ProblemHighlightType.GENERIC_ERROR_OR_WARNING)
            return
        }
        val property = (file.topLevelValue as? JsonObject)?.findProperty("policy") ?: return
        val literal = property.value as? JsonStringLiteral ?: return
        val offsets by lazy { decodedOffsets(literal) }
        val findings = CspNativeValidation.review(literal.value) ?: PolicyDiagnostics.inspect(config.policy)
        for (finding in findings) {
            if (finding.kind == PolicyFindingKind.UNKNOWN && !config.reportUnknown) continue
            val highlight = if (finding.kind == PolicyFindingKind.CONFIGURATION)
                ProblemHighlightType.GENERIC_ERROR_OR_WARNING else ProblemHighlightType.WEAK_WARNING
            val message = finding.message(language)
            val range = finding.range
            if (range == null) {
                holder.registerProblem(property.nameElement, message, highlight)
            } else {
                val mapped = offsets?.takeIf { range.last < it.lastIndex }
                    ?.let { TextRange(it[range.first], it[range.last + 1]) }
                if (mapped == null) holder.registerProblem(literal, message, highlight)
                else holder.registerProblem(literal, message, highlight, mapped)
            }
        }
    }

    private fun validationTarget(file: JsonFile, error: ConfigValidationException): PsiElement {
        val value = file.topLevelValue
        val obj = value as? JsonObject
        val indexedProperty = error.propertyIndex?.let { obj?.propertyList?.getOrNull(it) }
        if (indexedProperty != null) return indexedProperty.nameElement
        val property = error.field?.let { obj?.findProperty(it) }
        if (property != null) {
            val fieldValue = property.value
            val item = error.itemIndex?.let { (fieldValue as? JsonArray)?.valueList?.getOrNull(it) }
            return item ?: fieldValue ?: property.nameElement
        }
        if (error.problem == ConfigProblem.MALFORMED_OBJECT) {
            val syntaxError = PsiTreeUtil.findChildOfType(file, PsiErrorElement::class.java)
            if (syntaxError != null && syntaxError.textLength > 0) return syntaxError
        }
        return value?.firstChild ?: value ?: file
    }

    // Strict JSON validation has already succeeded. Each escape encodes one UTF-16 unit.
    private fun decodedOffsets(literal: JsonStringLiteral): IntArray? {
        val source = literal.text
        val offsets = IntArray(literal.value.length + 1)
        var offset = 1
        for (index in 0 until offsets.lastIndex) {
            if (offset >= source.lastIndex) return null
            offsets[index] = offset
            offset += when {
                source[offset] != '\\' -> 1
                source[offset + 1] == 'u' -> 6
                else -> 2
            }
        }
        if (offset != source.lastIndex) return null
        offsets[offsets.lastIndex] = offset
        return offsets
    }

    override fun getStaticDescription(): String? =
        if (CspPreferences.read().diagnosticLanguage() == DiagnosticLanguage.JAPANESE)
            DiagnosticLanguage.JAPANESE.message("inspection.description.policy")
        else super.getStaticDescription()
}
