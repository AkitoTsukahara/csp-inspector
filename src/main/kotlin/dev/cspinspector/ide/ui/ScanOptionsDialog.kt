package dev.cspinspector.ide.ui

import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.FormBuilder
import dev.cspinspector.adapter.i18n.message
import dev.cspinspector.application.i18n.DiagnosticLanguage
import dev.cspinspector.application.scan.scanExtension
import dev.cspinspector.ide.extract.CspSourceAnalysis
import dev.cspinspector.ide.scan.ScanOptions
import dev.cspinspector.ide.scan.isScanTarget
import java.awt.Dimension
import java.nio.file.Path
import java.util.Locale
import javax.swing.JComponent

internal class ScanOptionsDialog(
    private val project: Project,
    private val root: VirtualFile,
    selection: VirtualFile?,
    private val language: DiagnosticLanguage,
    rememberedExtensions: Set<String>?,
    rememberedExclusions: List<String>
) : DialogWrapper(project) {
    private val target = TextFieldWithBrowseButton()
    private val supportedExtensions = CspSourceAnalysis.scanExtensions()
    private val extensions = JBTextField()
    private val excludes = JBTextField(rememberedExclusions.joinToString("; "))
    var options: ScanOptions? = null
        private set

    init {
        title = language.message("scan.options.csp.inspector.scan")
        setOKButtonText(language.message("scan.options.scan"))
        target.text = selection?.let { VfsUtilCore.getRelativePath(it, root) }.orEmpty()
        val remembered = rememberedExtensions.orEmpty().intersect(supportedExtensions)
        val initial = remembered.ifEmpty { supportedExtensions }
        val required = selection?.takeUnless { it.isDirectory }?.let { scanExtension(it.name) }
        extensions.text = (initial + listOfNotNull(required).filter { it in supportedExtensions }).sorted().joinToString(", ")
        target.addActionListener {
            val descriptor = FileChooserDescriptorFactory.createSingleFileOrFolderDescriptor()
            FileChooser.chooseFile(descriptor, project, root)?.let {
                val relative = VfsUtilCore.getRelativePath(it, root)
                if (relative != null && project.isScanTarget(root, it)) target.text = relative
                else Messages.showErrorDialog(project,
                    language.message("scan.options.select.a.file.or.folder.inside"),
                    "CSP Inspector")
            }
        }
        init()
    }

    override fun createCenterPanel(): JComponent = FormBuilder.createFormBuilder()
        .addLabeledComponent(language.message("scan.options.file.or.folder"), target)
        .addComponent(JBLabel(language.message("scan.options.leave.empty.to.scan.the.project")))
        .addLabeledComponent(language.message("scan.options.extensions"), extensions)
        .addLabeledComponent(language.message("scan.options.exclude.globs"), excludes)
        .addComponent(JBLabel(language.message("scan.options.project.relative.glob.patterns.separated.by")))
        .panel.apply { preferredSize = Dimension(460, preferredSize.height) }

    override fun doValidate(): ValidationInfo? {
        val invalidScope = language.message("scan.options.enter.a.project.relative.file.or")
        val relative = try {
            Path.of(target.text.trim()).normalize()
        } catch (_: IllegalArgumentException) {
            return ValidationInfo(invalidScope, target)
        }
        if (relative.isAbsolute || relative.startsWith("..")) return ValidationInfo(invalidScope, target)
        val file = if (relative.toString().isEmpty()) root else root.findFileByRelativePath(relative.joinToString("/"))
        if (file == null || !project.isScanTarget(root, file))
            return ValidationInfo(invalidScope, target)

        val selectedTypes = extensions.text.split(',').map { it.trim().trimStart('.').lowercase(Locale.ROOT) }.toSet()
        if (selectedTypes.any { it !in supportedExtensions }) {
            val supported = supportedExtensions.joinToString(", ")
            return ValidationInfo(language.message("scan.options.choose.extensions.from.0", supported), extensions)
        }
        if (!file.isDirectory && scanExtension(file.name) !in selectedTypes)
            return ValidationInfo(language.message("scan.options.the.file.must.match.one.of"), target)
        try {
            val globs = excludes.text.split(';').map(String::trim).filter(String::isNotEmpty)
            options = ScanOptions(file, selectedTypes, globs)
        } catch (_: IllegalArgumentException) {
            return ValidationInfo(language.message("scan.options.check.the.exclude.glob.syntax"), excludes)
        }
        return null
    }
}
