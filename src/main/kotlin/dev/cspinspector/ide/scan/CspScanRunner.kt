package dev.cspinspector.ide.scan

import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiManager
import com.intellij.psi.PsiRecursiveElementWalkingVisitor
import dev.cspinspector.adapter.i18n.message
import dev.cspinspector.adapter.i18n.renderSourceDiagnostic
import dev.cspinspector.application.config.ConfigProblem
import dev.cspinspector.application.config.InspectorConfig
import dev.cspinspector.application.i18n.DiagnosticLanguage
import dev.cspinspector.application.scan.ScanFile
import dev.cspinspector.application.scan.ScanFileConditions
import dev.cspinspector.application.scan.ScanFileStatus
import dev.cspinspector.application.scan.ScanFinding
import dev.cspinspector.application.scan.ScanFindingKind
import dev.cspinspector.application.scan.ScanResult
import dev.cspinspector.application.scan.scanExtension
import dev.cspinspector.domain.evaluation.UnknownReason
import dev.cspinspector.domain.evaluation.Verdict
import dev.cspinspector.ide.config.CspConfigResolver
import dev.cspinspector.ide.config.CspFileCheck
import dev.cspinspector.ide.extract.CspSourceAnalysis
import java.nio.file.Path
import java.time.Instant

internal class CspScanRunner(private val project: Project, private val root: VirtualFile, private val language: DiagnosticLanguage) {
    fun run(options: ScanOptions, version: String, indicator: ProgressIndicator): ScanResult {
        val started = Instant.now()
        indicator.isIndeterminate = true
        indicator.text = language.message("scan.progress.collecting.files")
        val candidates = read { collect(options) }
        indicator.isIndeterminate = false
        val files = candidates.mapIndexed { index, (file, path) ->
            indicator.checkCanceled()
            indicator.fraction = index.toDouble() / candidates.size
            indicator.text = language.message("scan.progress.inspecting.0", path)
            val relative = Path.of(path)
            if (InspectorConfig.isDefaultExcluded(relative) || options.excludes.any { it.matches(relative) })
                ScanFile(path, ScanFileStatus.EXCLUDED)
            else read {
                if (file.isValid && !isInsideRoot(file)) ScanFile(path, ScanFileStatus.EXCLUDED)
                else scanFile(project, file, path, language)
            }
        }
        indicator.checkCanceled()
        indicator.fraction = 1.0
        val scope = relativePath(options.target)?.ifEmpty { "." } ?: "."
        return ScanResult(scope, options.extensions, version, language, started, files, options.exclusions)
    }

    private fun collect(options: ScanOptions): List<Pair<VirtualFile, String>> {
        val index = ProjectFileIndex.getInstance(project)
        val files = mutableListOf<Pair<VirtualFile, String>>()
        fun add(file: VirtualFile): Boolean {
            ProgressManager.checkCanceled()
            if (!file.isDirectory && scanExtension(file.name) in options.extensions) {
                relativePath(file)?.let { files.add(file to it) }
            }
            return true
        }
        if (options.target.isDirectory) index.iterateContentUnderDirectory(options.target, ::add)
        else if (index.isInContent(options.target)) add(options.target)
        return files.sortedBy { it.second }
    }

    private fun relativePath(file: VirtualFile): String? = VfsUtilCore.getRelativePath(file, root)

    private fun isInsideRoot(file: VirtualFile): Boolean {
        val realFile = file.canonicalFile ?: return false
        val realRoot = root.canonicalFile ?: return false
        return VfsUtilCore.isAncestor(realRoot, realFile, false)
    }

    private fun <T> read(action: () -> T): T = ReadAction.nonBlocking<T> { action() }
        .inSmartMode(project).expireWith(project).executeSynchronously()

    companion object {
        fun scanFile(project: Project, file: VirtualFile, path: String, language: DiagnosticLanguage): ScanFile {
            val failure = language.message("scan.progress.could.not.inspect.this.file")
            return try {
                val (psi, analyzer) = PsiManager.getInstance(project).findFile(file)?.let(CspSourceAnalysis::target)
                    ?: return ScanFile(path, ScanFileStatus.FAILED, error = failure)
                val document = PsiDocumentManager.getInstance(project).getLastCommittedDocument(psi)
                    ?: return ScanFile(path, ScanFileStatus.FAILED, error = failure)
                when (val check = CspConfigResolver.prepare(psi)) {
                    is CspFileCheck.Excluded -> ScanFile(path, ScanFileStatus.EXCLUDED, check.path)
                    is CspFileCheck.Invalid -> ScanFile(path,
                        if (check.problem == ConfigProblem.UNREADABLE) ScanFileStatus.FAILED else ScanFileStatus.INVALID_CONFIG,
                        check.path, error = check.message(language))
                    is CspFileCheck.Ready -> {
                        val findings = mutableListOf<ScanFinding>()
                        var hiddenUnknown = 0
                        val hiddenUnknownReasons = mutableMapOf<UnknownReason, Int>()
                        val visitor = analyzer.visitor(psi, check.config) { finding ->
                            val verdict = finding.decision.verdict
                            val presentation = renderSourceDiagnostic(finding.rule, finding.decision, check.config.adoption,
                                check.config.reportUnknown, language)
                            if (presentation == null) {
                                if (verdict == Verdict.UNKNOWN) {
                                    hiddenUnknown++
                                    finding.decision.unknownReason?.let { hiddenUnknownReasons.merge(it, 1, Int::plus) }
                                }
                                return@visitor
                            }
                            val kind = when {
                                verdict == Verdict.UNKNOWN -> ScanFindingKind.UNKNOWN
                                check.config.adoption -> ScanFindingKind.ADOPTION
                                else -> ScanFindingKind.BLOCKED
                            }
                            val offset = finding.element.textRange.startOffset + (finding.range?.startOffset ?: 0)
                            val line = document.getLineNumber(offset)
                            findings.add(ScanFinding(finding.rule.id, line + 1, offset - document.getLineStartOffset(line) + 1,
                                kind, finding.decision.directive, presentation))
                        }
                        psi.accept(object : PsiRecursiveElementWalkingVisitor() {
                            override fun visitElement(element: PsiElement) {
                                element.accept(visitor)
                                super.visitElement(element)
                            }
                        })
                        val status = if (check.config.adoption) ScanFileStatus.ADOPTION else ScanFileStatus.POLICY
                        ScanFile(path, status, check.path, findings, hiddenUnknown,
                            conditions = ScanFileConditions(check.modifiedAt, check.config.reportUnknown),
                            hiddenUnknownReasons = hiddenUnknownReasons)
                    }
                }
            } catch (ex: ProcessCanceledException) {
                throw ex
            } catch (_: Exception) {
                ScanFile(path, ScanFileStatus.FAILED, error = failure)
            }
        }
    }
}
