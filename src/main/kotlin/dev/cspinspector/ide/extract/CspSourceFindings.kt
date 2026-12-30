package dev.cspinspector.ide.extract

import com.intellij.openapi.editor.Document
import dev.cspinspector.application.config.acceptanceSourceDigest
import dev.cspinspector.application.finding.Finding
import dev.cspinspector.application.finding.FindingKind
import dev.cspinspector.application.finding.FindingPipeline
import dev.cspinspector.ide.config.CspFileCheck
import dev.cspinspector.ide.nativecore.CspNativeValidation

/** Applies the project decision to the same committed source snapshot used by inspections and scans. */
internal class CspSourceFindings(private val check: CspFileCheck.Ready, private val document: Document?) {
    private val pipeline = FindingPipeline(check.config, CspNativeValidation.evaluator(check.config.policy, check.config.origin))
    private val sourceDigest by lazy { document?.immutableCharSequence?.let(::acceptanceSourceDigest) }

    fun inspect(observation: PsiObservation): Finding<PsiSourceLocation>? {
        val finding = pipeline.inspect(observation) ?: return null
        if (finding.kind != FindingKind.BLOCKED || check.acceptances.isEmpty() || document == null) return finding
        val (line, column) = finding.location.positionIn(document)
        val accepted = check.acceptances.any {
            it.rule == finding.rule && it.line == line && it.column == column && it.sourceSha256 == sourceDigest
        }
        return if (accepted) finding.copy(accepted = true) else finding
    }
}

internal data class SourcePosition(val line: Int, val column: Int)

internal fun PsiSourceLocation.positionIn(document: Document): SourcePosition {
    val offset = element.textRange.startOffset + (range?.startOffset ?: 0)
    val line = document.getLineNumber(offset)
    return SourcePosition(line + 1, offset - document.getLineStartOffset(line) + 1)
}
