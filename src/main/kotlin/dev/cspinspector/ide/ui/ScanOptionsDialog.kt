package dev.cspinspector.ide.ui

import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.FormBuilder
import dev.cspinspector.core.DiagnosticLanguage
import dev.cspinspector.ide.extract.CspSourceAnalysis
import dev.cspinspector.ide.scan.ScanOptions
import dev.cspinspector.application.scan.scanExtension
import java.awt.Dimension
import java.nio.file.Path
import java.util.Locale
import javax.swing.JComponent

internal class ScanOptionsDialog(
    private val project: Project,
    private val root: VirtualFile,
    selection: VirtualFile?,
    private val language: DiagnosticLanguage
) : DialogWrapper(project) {
    private val target = TextFieldWithBrowseButton()
    private val supportedExtensions = CspSourceAnalysis.scanExtensions()
    private val extensions = JBTextField(supportedExtensions.joinToString(", "))
    private val excludes = JBTextField()
    var options: ScanOptions? = null
        private set

    init {
        title = language.text("CSP Inspector Scan", "CSP Inspector スキャン")
        setOKButtonText(language.text("Scan", "スキャン"))
        target.text = selection?.let { VfsUtilCore.getRelativePath(it, root) }.orEmpty()
        target.addActionListener {
            val descriptor = FileChooserDescriptorFactory.createSingleFileOrFolderDescriptor()
            FileChooser.chooseFile(descriptor, project, root)?.let {
                val relative = VfsUtilCore.getRelativePath(it, root)
                if (relative != null) target.text = relative
                else Messages.showErrorDialog(project,
                    language.text("Select a file or folder inside the project.", "プロジェクト内のファイルかフォルダを選択してください。"),
                    "CSP Inspector")
            }
        }
        init()
    }

    override fun createCenterPanel(): JComponent = FormBuilder.createFormBuilder()
        .addLabeledComponent(language.text("File or folder", "ファイルまたはフォルダ"), target)
        .addComponent(JBLabel(language.text("Leave empty to scan the project.", "空欄の場合はプロジェクト全体をスキャンします。")))
        .addLabeledComponent(language.text("Extensions", "拡張子"), extensions)
        .addLabeledComponent(language.text("Exclude globs", "除外パターン"), excludes)
        .addComponent(JBLabel(language.text("Project-relative glob patterns separated by semicolons.",
            "プロジェクト相対のglobパターンをセミコロンで区切ります。")))
        .panel.apply { preferredSize = Dimension(460, preferredSize.height) }

    override fun doValidate(): ValidationInfo? {
        val invalidScope = language.text("Enter a project-relative file or folder in project content.",
            "プロジェクトのコンテンツ内にあるファイルまたはフォルダを相対パスで指定してください。")
        val relative = try {
            Path.of(target.text.trim()).normalize()
        } catch (_: IllegalArgumentException) {
            return ValidationInfo(invalidScope, target)
        }
        if (relative.isAbsolute || relative.startsWith("..")) return ValidationInfo(invalidScope, target)
        val file = if (relative.toString().isEmpty()) root else root.findFileByRelativePath(relative.joinToString("/"))
        if (file == null || (file != root && !ProjectFileIndex.getInstance(project).isInContent(file)))
            return ValidationInfo(invalidScope, target)

        val selectedTypes = extensions.text.split(',').map { it.trim().trimStart('.').lowercase(Locale.ROOT) }.toSet()
        if (selectedTypes.any { it !in supportedExtensions }) {
            val supported = supportedExtensions.joinToString(", ")
            return ValidationInfo(language.text("Choose extensions from $supported.", "$supported から拡張子を指定してください。"), extensions)
        }
        if (!file.isDirectory && scanExtension(file.name) !in selectedTypes)
            return ValidationInfo(language.text("The file must match one of the selected extensions.",
                "指定した拡張子のファイルを選択してください。"), target)
        try {
            val globs = excludes.text.split(';').map(String::trim).filter(String::isNotEmpty)
            options = ScanOptions(file, selectedTypes, globs)
        } catch (_: IllegalArgumentException) {
            return ValidationInfo(language.text("Check the exclude glob syntax.", "除外パターンのglob構文を確認してください。"), excludes)
        }
        return null
    }
}
