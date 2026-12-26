package dev.cspinspector.ide

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.util.Computable
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.HeavyPlatformTestCase
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.PsiTestUtil
import dev.cspinspector.core.DiagnosticLanguage
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Callable

class CspScanScopeTest : HeavyPlatformTestCase() {
    fun testProjectDirectoryAndFileScopes() {
        val base = Path.of(requireNotNull(project.basePath))
        val html = """<button onclick="test()">Action</button><script>test()</script><script src="{{ source }}"></script>"""
        put(base, "csp-inspector.json", """{"policy":"default-src 'none'"}""")
        put(base, "page.html", html)
        put(base, "vendor/third-party.html", html)
        put(base, "source/csp-inspector.json", """{"policy":"script-src 'none'; script-src-attr 'unsafe-inline'","exclude":["ignored/**"]}""")
        put(base, "source/index.htm", html)
        put(base, "source/ignored/index.html", html)
        put(base, "source/custom.html", html)
        put(base, "invalid/csp-inspector.json", """{"policy":false}""")
        put(base, "invalid/index.html", html)
        val root = requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base))
        root.refresh(false, true)
        PsiTestUtil.addContentRoot(module, root)

        val projectScan = runScan(root, ScanOptions(root, setOf("html", "htm"), listOf(
            FileSystems.getDefault().getPathMatcher("glob:source/custom.html"))))
        assertEquals(".", projectScan.scope)
        assertEquals(6, projectScan.files.size)
        assertEquals(2, projectScan.inspected)
        assertEquals(3, projectScan.findings)
        assertEquals(2, projectScan.unknown)
        assertEquals(3, projectScan.excluded)
        assertEquals(1, projectScan.failed)
        assertEquals(ScanFileStatus.INVALID_CONFIG, projectScan.files.single { it.path == "invalid/index.html" }.status)
        val childCheck = projectScan.files.single { it.path == "source/index.htm" }
        assertEquals("source/csp-inspector.json", childCheck.configuration)
        assertEquals("CSP001", childCheck.findings.single().rule)

        val directory = requireNotNull(root.findFileByRelativePath("source"))
        val directoryScan = runScan(root, ScanOptions(directory, setOf("htm"), emptyList()))
        assertEquals("source", directoryScan.scope)
        assertEquals(listOf("source/index.htm"), directoryScan.files.map { it.path })
        val file = requireNotNull(root.findFileByRelativePath("page.html"))
        val fileScan = runScan(root, ScanOptions(file, setOf("html"), emptyList()))
        assertEquals("page.html", fileScan.scope)
        assertEquals(2, fileScan.findings)
        assertEquals("csp-inspector.json", fileScan.files.single().configuration)

        val canceled = EmptyProgressIndicator()
        val attempt = ApplicationManager.getApplication().executeOnPooledThread(Callable {
            try {
                ProgressManager.getInstance().runProcess(Computable {
                    canceled.cancel()
                    CspScan(project, root, DiagnosticLanguage.ENGLISH).run(
                        ScanOptions(root, setOf("html"), emptyList()), "test", canceled)
                }, canceled)
                false
            } catch (_: ProcessCanceledException) {
                true
            }
        })
        assertTrue(PlatformTestUtil.waitForFuture(attempt))
    }

    private fun runScan(root: VirtualFile, options: ScanOptions): ScanResult = PlatformTestUtil.waitForFuture(
        ApplicationManager.getApplication().executeOnPooledThread(Callable { scan(root, options, EmptyProgressIndicator()) }))

    private fun scan(root: VirtualFile, options: ScanOptions, indicator: EmptyProgressIndicator): ScanResult =
        ProgressManager.getInstance().runProcess(Computable {
            CspScan(project, root, DiagnosticLanguage.ENGLISH).run(options, "test", indicator)
        }, indicator)

    private fun put(base: Path, path: String, contents: String) {
        val target = base.resolve(path)
        Files.createDirectories(target.parent)
        Files.writeString(target, contents)
    }
}
