package dev.cspinspector.ide

import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiManager
import com.intellij.psi.PsiRecursiveElementWalkingVisitor
import com.intellij.psi.PsiElement
import dev.cspinspector.core.ConfigProblem
import dev.cspinspector.core.DiagnosticLanguage
import dev.cspinspector.core.UnknownReason
import dev.cspinspector.core.InspectorConfig
import dev.cspinspector.core.Verdict
import dev.cspinspector.core.presentDiagnostic
import java.nio.file.FileSystems
import java.nio.file.Path
import java.nio.file.PathMatcher
import java.security.MessageDigest
import java.time.Instant
import java.util.HexFormat
import java.util.Locale

internal fun scanExtension(fileName: String): String {
    val name = fileName.lowercase(Locale.ROOT)
    return if (name.endsWith(".blade.php")) "blade.php" else name.substringAfterLast('.', "")
}

internal enum class ScanFileStatus(val english: String, val japanese: String) {
    POLICY("Configured policy", "設定済みポリシー"), BASELINE("No policy", "設定なし"),
    EXCLUDED("Excluded", "除外"), INVALID_CONFIG("Invalid configuration", "設定不正"),
    FAILED("Inspection failed", "検査失敗");

    fun label(language: DiagnosticLanguage) = language.text(english, japanese)
}

internal enum class ScanFindingKind(val english: String, val japanese: String) {
    BLOCKED("Blocked", "拒否"), ADOPTION("Adoption candidate", "導入候補"), UNKNOWN("Unknown", "判定不能");

    fun label(language: DiagnosticLanguage) = language.text(english, japanese)
}

internal data class ScanFinding(
    val rule: String,
    val line: Int,
    val column: Int,
    val kind: ScanFindingKind,
    val directive: String?,
    val message: String
)

internal data class ScanFile(
    val path: String,
    val status: ScanFileStatus,
    val configuration: String? = null,
    val findings: List<ScanFinding> = emptyList(),
    val hiddenUnknown: Int = 0,
    val error: String? = null,
    val conditions: ScanFileConditions? = null,
    val hiddenUnknownReasons: Map<UnknownReason, Int> = emptyMap()
) {
    fun hiddenUnknownSummary(language: DiagnosticLanguage): String? {
        if (hiddenUnknown == 0) return null
        val headline = language.text("$hiddenUnknown hidden unknown findings", "非表示の判定不能 $hiddenUnknown 件")
        val breakdown = hiddenUnknownReasons.entries.sortedBy { it.key }.joinToString(" · ") { (reason, occurrences) ->
            "${reason.label(language)} $occurrences"
        }
        return if (breakdown.isEmpty()) headline else "$headline · $breakdown"
    }
}

internal data class ScanFileConditions(val modifiedAt: Long?, val reportUnknown: Boolean)
internal data class ScanExclusions(val count: Int, val fingerprint: String)

internal data class ScanResult(
    val scope: String,
    val extensions: Set<String>,
    val version: String,
    val language: DiagnosticLanguage,
    val started: Instant,
    val files: List<ScanFile>,
    val exclusions: ScanExclusions? = null
) {
    val inspected = files.count { it.status == ScanFileStatus.POLICY || it.status == ScanFileStatus.BASELINE }
    val excluded = files.count { it.status == ScanFileStatus.EXCLUDED }
    val failed = files.count { it.status == ScanFileStatus.INVALID_CONFIG || it.status == ScanFileStatus.FAILED }
    val findings = files.sumOf { it.findings.size }
    val hiddenUnknown = files.sumOf { it.hiddenUnknown }
    val unknown = hiddenUnknown + files.sumOf { it.findings.count { finding -> finding.kind == ScanFindingKind.UNKNOWN } }
    val hiddenUnknownReasons: Map<UnknownReason, Int> = buildMap {
        for (file in files) {
            for ((reason, count) in file.hiddenUnknownReasons) put(reason, (get(reason) ?: 0) + count)
        }
    }
    val byRule = files.asSequence().flatMap { it.findings }.groupingBy { it.rule }.eachCount().toSortedMap()

    fun summary(): String = language.text(
        "Examined $inspected of ${files.size} files · $findings findings · $unknown unknown · $excluded excluded · $failed failed",
        "対象 ${files.size}ファイル · 検査済み $inspected · 指摘 $findings · 判定不能 $unknown · 除外 $excluded · 失敗 $failed"
    )
}

internal class ScanOptions(val target: VirtualFile, val extensions: Set<String>, excludeGlobs: List<String>) {
    val excludes: List<PathMatcher>
    val exclusions: ScanExclusions

    init {
        val patterns = excludeGlobs.toSortedSet()
        excludes = patterns.map { FileSystems.getDefault().getPathMatcher("glob:$it") }
        val packed = patterns.joinToString("") { "${it.length}:$it" }.toByteArray(Charsets.UTF_8)
        val fingerprint = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(packed))
        exclusions = ScanExclusions(patterns.size, fingerprint)
    }
}

internal class CspScan(private val project: Project, private val root: VirtualFile, private val language: DiagnosticLanguage) {
    fun run(options: ScanOptions, version: String, indicator: ProgressIndicator): ScanResult {
        val started = Instant.now()
        indicator.isIndeterminate = true
        indicator.text = language.text("Collecting files", "ファイルを収集中")
        val candidates = read { collect(options) }
        indicator.isIndeterminate = false
        val files = candidates.mapIndexed { index, (file, path) ->
            indicator.checkCanceled()
            indicator.fraction = index.toDouble() / candidates.size
            indicator.text = language.text("Inspecting $path", "$path を検査中")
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
            val failure = language.text("Could not inspect this file.", "このファイルを検査できませんでした。")
            return try {
                val (psi, analyzer) = PsiManager.getInstance(project).findFile(file)?.let(CspSourceAnalysis::target)
                    ?: return ScanFile(path, ScanFileStatus.FAILED, error = failure)
                val document = PsiDocumentManager.getInstance(project).getLastCommittedDocument(psi)
                    ?: return ScanFile(path, ScanFileStatus.FAILED, error = failure)
                when (val check = CspSourceAnalysis.prepare(psi)) {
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
                            val presentation = presentDiagnostic(finding.rule, finding.decision, check.config.baseline,
                                check.config.reportUnknown, language, emphasizeAdoption = false)
                            if (presentation == null) {
                                if (verdict == Verdict.UNKNOWN) {
                                    hiddenUnknown++
                                    finding.decision.unknownReason?.let { hiddenUnknownReasons.merge(it, 1, Int::plus) }
                                }
                                return@visitor
                            }
                            val kind = when {
                                verdict == Verdict.UNKNOWN -> ScanFindingKind.UNKNOWN
                                check.config.baseline -> ScanFindingKind.ADOPTION
                                else -> ScanFindingKind.BLOCKED
                            }
                            val offset = finding.element.textRange.startOffset + (finding.range?.startOffset ?: 0)
                            val line = document.getLineNumber(offset)
                            findings.add(ScanFinding(finding.rule.id, line + 1, offset - document.getLineStartOffset(line) + 1,
                                kind, finding.decision.directive, presentation.message))
                        }
                        psi.accept(object : PsiRecursiveElementWalkingVisitor() {
                            override fun visitElement(element: PsiElement) {
                                element.accept(visitor)
                                super.visitElement(element)
                            }
                        })
                        val status = if (check.config.baseline) ScanFileStatus.BASELINE else ScanFileStatus.POLICY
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
