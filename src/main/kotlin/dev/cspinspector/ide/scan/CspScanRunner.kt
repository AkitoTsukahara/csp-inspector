package dev.cspinspector.ide.scan

import com.intellij.openapi.components.service
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiManager
import dev.cspinspector.adapter.i18n.message
import dev.cspinspector.adapter.i18n.renderSourceDiagnostic
import dev.cspinspector.application.config.ConfigProblem
import dev.cspinspector.application.i18n.DiagnosticLanguage
import dev.cspinspector.application.scan.IdeBuildRange
import dev.cspinspector.application.scan.ScanFile
import dev.cspinspector.application.scan.ScanFileConditions
import dev.cspinspector.application.scan.ScanFileStatus
import dev.cspinspector.application.scan.ScanFinding
import dev.cspinspector.application.scan.ScanResult
import dev.cspinspector.application.scan.scanExtension
import dev.cspinspector.domain.evaluation.UnknownReason
import dev.cspinspector.ide.config.CspConfigRepository
import dev.cspinspector.ide.config.CspFileCheck
import dev.cspinspector.ide.extract.CspSourceAnalysis
import dev.cspinspector.ide.extract.CspSourceFindings
import dev.cspinspector.ide.extract.positionIn
import dev.cspinspector.ide.extract.visitSubtree
import java.nio.file.Path
import java.time.Instant
import java.util.Properties
import java.util.concurrent.CancellationException

internal class CspScanRunner(private val project: Project, private val root: VirtualFile, private val language: DiagnosticLanguage) {
    fun run(options: ScanOptions, indicator: ProgressIndicator): ScanResult {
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
            if (options.excludes.any { it.matches(relative) })
                ScanFile(path, ScanFileStatus.EXCLUDED)
            else read {
                if (file.isValid && !isInsideRoot(file)) ScanFile(path, ScanFileStatus.EXCLUDED)
                else scanFile(project, file, path, language)
            }
        }
        indicator.checkCanceled()
        indicator.fraction = 1.0
        val scope = relativePath(options.target)?.ifEmpty { "." } ?: "."
        return ScanResult(scope, options.extensions, pluginVersion, language, started, files, options.exclusions, ideBuildRange)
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
        private val buildProperties by lazy {
            Properties().apply {
                CspScanRunner::class.java.getResourceAsStream("/dev/cspinspector/build.properties")
                    ?.bufferedReader(Charsets.UTF_8)?.use { load(it) }
            }
        }
        private val pluginVersion get() = buildProperties.getProperty("version", "—")
        private val ideBuildRange: IdeBuildRange? by lazy {
            val since = buildProperties.getProperty("sinceBuild")
            val until = buildProperties.getProperty("untilBuild")
            if (since.isNullOrBlank() || until.isNullOrBlank()) null else IdeBuildRange(since, until)
        }

        fun scanFile(project: Project, file: VirtualFile, path: String, language: DiagnosticLanguage): ScanFile {
            fun failed(reason: String, configuration: String? = null) =
                ScanFile(path, ScanFileStatus.FAILED, configuration, error = language.message(reason))

            return try {
                if (!file.isValid) return failed("scan.failure.file.unavailable")
                when (val check = project.service<CspConfigRepository>().prepare(file)) {
                    is CspFileCheck.Excluded -> ScanFile(path, ScanFileStatus.EXCLUDED, check.path)
                    is CspFileCheck.Invalid -> {
                        if (check.problem == ConfigProblem.UNREADABLE)
                            failed("scan.failure.configuration.unreadable", check.path)
                        else ScanFile(path, ScanFileStatus.INVALID_CONFIG, check.path, error = check.message(language))
                    }
                    is CspFileCheck.Ready -> {
                        val syntax = PsiManager.getInstance(project).findFile(file)
                            ?: return failed("scan.failure.syntax.unavailable", check.path)
                        val (psi, analyzer) = CspSourceAnalysis.target(syntax)
                            ?: return failed("scan.failure.language.unsupported", check.path)
                        val document = PsiDocumentManager.getInstance(project).getLastCommittedDocument(psi)
                            ?: return failed("scan.failure.document.unavailable", check.path)
                        val findings = mutableListOf<ScanFinding>()
                        var hiddenUnknown = 0
                        val hiddenUnknownReasons = mutableMapOf<UnknownReason, Int>()
                        val pipeline = CspSourceFindings(check, document)
                        val visitor = analyzer.visitor(psi) { observation ->
                            val finding = pipeline.inspect(observation) ?: return@visitor
                            if (finding.hidden) {
                                hiddenUnknown++
                                finding.decision.unknownReason?.let { hiddenUnknownReasons.merge(it, 1, Int::plus) }
                                return@visitor
                            }
                            val (line, column, anchorWidth) = finding.location.positionIn(document)
                            findings.add(ScanFinding(finding.rule.id, line, column, finding.kind,
                                finding.decision.directive, renderSourceDiagnostic(finding, language), finding.accepted, anchorWidth))
                        }
                        psi.visitSubtree(visitor)
                        val status = if (check.config.adoption) ScanFileStatus.ADOPTION else ScanFileStatus.POLICY
                        ScanFile(path, status, check.path, findings, hiddenUnknown,
                            conditions = ScanFileConditions(check.modifiedAt, check.config.reportUnknown),
                            hiddenUnknownReasons = hiddenUnknownReasons)
                    }
                }
            } catch (ex: CancellationException) {
                throw ex
            } catch (_: Exception) {
                ProgressManager.checkCanceled()
                failed("scan.failure.inspection.interrupted")
            }
        }
    }
}
