package dev.cspinspector.ide.scan

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ApplicationStarter
import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.util.Computable
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtilCore
import dev.cspinspector.adapter.report.CspScanReport
import dev.cspinspector.adapter.report.ScanReportFormat
import dev.cspinspector.application.finding.FindingKind
import dev.cspinspector.application.i18n.DiagnosticLanguage
import dev.cspinspector.ide.extract.CspSourceAnalysis
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import kotlin.system.exitProcess

internal class CspScanCommand : ApplicationStarter {
    override val requiredModality = ApplicationStarter.NOT_IN_EDT

    override fun main(args: List<String>) {
        val application = ApplicationManager.getApplication()
        if (!application.isHeadlessEnvironment) {
            System.err.println("CSP Inspector: run csp-scan in a separate headless IDE process.")
            return
        }
        application.executeOnPooledThread {
            val code = try {
                scan(args)
            } catch (_: FileAlreadyExistsException) {
                error("That SARIF destination already exists.")
            } catch (_: InvalidPathException) {
                error("Invalid project or output path.")
            } catch (_: Exception) {
                error("The scan or SARIF write could not be completed.")
            }
            exitProcess(code)
        }
    }

    private fun scan(args: List<String>): Int {
        val failOnBlocked = args.getOrNull(3) == "--fail-on-blocked"
        if (args.size != 3 && !(args.size == 4 && failOnBlocked)) {
            return error("Usage: csp-scan <project-directory> <output.sarif> [--fail-on-blocked]")
        }
        val path = Path.of(args[1]).toAbsolutePath().normalize()
        val output = Path.of(args[2]).toAbsolutePath().normalize()
        if (!Files.isDirectory(path.resolve(".idea"))) return error("Use an existing directory-based IDE project.")
        if (output.fileName?.toString()?.endsWith(".sarif") != true || !Files.isDirectory(output.parent)) {
            return error("Choose a .sarif file in an existing directory.")
        }
        if (Files.exists(output, NOFOLLOW_LINKS)) return error("That SARIF destination already exists.")

        val projectDirectory = path.toRealPath()
        val manager = ProjectManager.getInstance()
        val project = manager.loadAndOpenProject(projectDirectory.toString())
            ?: return error("The IDE could not open the project.")
        try {
            val root = LocalFileSystem.getInstance().findFileByNioFile(projectDirectory)
                ?: return error("The project directory is unavailable in the IDE.")
            val contentRoots = ProjectRootManager.getInstance(project).contentRoots
            if (contentRoots.none { VfsUtilCore.isAncestor(root, it, false) }) {
                return error("No IDE content roots are present under the project directory.")
            }
            val options = ScanOptions(root, CspSourceAnalysis.scanExtensions(), emptyList())
            val indicator = EmptyProgressIndicator()
            val result = ProgressManager.getInstance().runProcess(Computable {
                CspScanRunner(project, root, DiagnosticLanguage.ENGLISH).run(options, scanPluginVersion(), indicator)
            }, indicator)
            CspScanReport.save(output, result, ScanReportFormat.SARIF)
            val blocked = result.files.sumOf { it.findings.count { finding -> finding.kind == FindingKind.BLOCKED } }
            println("CSP Inspector: ${result.inspected} examined, $blocked blocked, ${result.unknown} unknown, " +
                "${result.excluded} excluded, ${result.failed} failed.")
            return when {
                result.failed > 0 -> 2
                failOnBlocked && blocked > 0 -> 1
                else -> 0
            }
        } finally {
            ApplicationManager.getApplication().invokeAndWait { manager.closeAndDispose(project) }
        }
    }

    private fun error(message: String): Int {
        System.err.println("CSP Inspector: $message")
        return 2
    }
}
