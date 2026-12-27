package dev.cspinspector.ide

import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemHighlightType
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.json.psi.JsonFile
import com.intellij.json.psi.JsonObject
import com.intellij.json.psi.JsonStringLiteral
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.PsiFile
import dev.cspinspector.core.CONFIG_FILENAME
import dev.cspinspector.core.ConfigValidationException
import dev.cspinspector.core.DiagnosticLanguage
import dev.cspinspector.core.InspectorConfig
import dev.cspinspector.core.MAX_CONFIG_BYTES
import dev.cspinspector.core.PolicyDiagnostics
import dev.cspinspector.core.PolicyFindingKind

class CspPolicyInspection : LocalInspectionTool() {
    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor =
        object : PsiElementVisitor() {
            override fun visitFile(file: PsiFile) = inspectPolicy(file, holder)
        }

    private fun inspectPolicy(psi: PsiFile, holder: ProblemsHolder) {
        val file = psi as? JsonFile ?: return
        val virtualFile = file.virtualFile
        if (!file.name.equals(CONFIG_FILENAME, ignoreCase = virtualFile?.fileSystem?.isCaseSensitive == false) ||
            file.textLength > MAX_CONFIG_BYTES || (virtualFile?.length ?: 0) > MAX_CONFIG_BYTES) return
        val property = (file.topLevelValue as? JsonObject)?.findProperty("policy") ?: return
        val literal = property.value as? JsonStringLiteral ?: return
        val config = try {
            InspectorConfig.parse(file.text)
        } catch (_: ConfigValidationException) {
            // The configuration validation path owns file-format errors.
            return
        }
        val language = CspPreferences.read().diagnosticLanguage()
        val offsets by lazy { decodedOffsets(literal) }
        for (finding in PolicyDiagnostics.inspect(config.policy)) {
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
            "<html><body><code>csp-inspector.json</code> のCSPを検査し、無視される指定や見直し箇所を表示します。</body></html>"
        else super.getStaticDescription()
}
