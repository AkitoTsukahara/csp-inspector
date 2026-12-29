package dev.cspinspector.ide.config

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.intellij.openapi.vfs.newvfs.events.VFileMoveEvent
import com.intellij.openapi.vfs.newvfs.events.VFilePropertyChangeEvent
import dev.cspinspector.application.config.CONFIG_FILENAME

/** Highlighting also depends on configurations outside the HTML file's PSI tree. */
class CspConfigRefreshListener(private val project: Project) : BulkFileListener {
    override fun after(events: List<VFileEvent>) {
        val root = project.basePath ?: return
        if (!events.any { it.affectsCspConfiguration(root) }) return

        // Wait for the VFS write action and all of its listeners to finish.
        ApplicationManager.getApplication().invokeLater({
            DaemonCodeAnalyzer.getInstance(project).restart("CSP Inspector configuration changed")
        }, ModalityState.nonModal(), project.disposed)
    }
}

internal fun VFileEvent.affectsCspConfiguration(root: String): Boolean {
    val localFileSystem = fileSystem as? LocalFileSystem ?: return false
    fun isConfiguration(path: String) =
        path.substringAfterLast('/').equals(CONFIG_FILENAME, ignoreCase = !localFileSystem.isCaseSensitive) &&
            FileUtil.isAncestor(root, path, true)

    return when (this) {
        is VFileMoveEvent -> isConfiguration(oldPath) || isConfiguration(newPath)
        is VFilePropertyChangeEvent -> isRename && (isConfiguration(oldPath) || isConfiguration(newPath))
        else -> isConfiguration(path)
    }
}
