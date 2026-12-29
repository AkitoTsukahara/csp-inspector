package dev.cspinspector.ide.settings

import com.intellij.DynamicBundle
import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.FormBuilder
import dev.cspinspector.adapter.i18n.message
import dev.cspinspector.application.i18n.DiagnosticLanguage
import dev.cspinspector.ide.settings.DiagnosticLanguagePreference
import javax.swing.JComponent

data class CspPreferences(
    val languagePreference: DiagnosticLanguagePreference = DiagnosticLanguagePreference.IDE,
    val emphasizeAdoption: Boolean = false
) {
    fun diagnosticLanguage() = languagePreference.resolve(DynamicBundle.getLocale())

    companion object {
        private const val LANGUAGE_KEY = "dev.cspinspector.language"
        private const val EMPHASIS_KEY = "dev.cspinspector.emphasizeAdoption"

        fun read(): CspPreferences {
            val properties = PropertiesComponent.getInstance()
            return CspPreferences(
                DiagnosticLanguagePreference.fromStored(properties.getValue(LANGUAGE_KEY)),
                properties.getBoolean(EMPHASIS_KEY, false)
            )
        }

        fun write(value: CspPreferences) {
            val properties = PropertiesComponent.getInstance()
            properties.setValue(LANGUAGE_KEY, value.languagePreference.name, DiagnosticLanguagePreference.IDE.name)
            properties.setValue(EMPHASIS_KEY, value.emphasizeAdoption, false)
        }
    }
}

/** Application-level preferences, independent of the project's checked-in CSP policy. */
class CspPreferencesConfigurable : Configurable {
    private var language: ComboBox<DiagnosticLanguagePreference>? = null
    private var emphasizeAdoption: JBCheckBox? = null

    override fun getDisplayName(): String = "CSP Inspector"

    override fun createComponent(): JComponent {
        val current = CspPreferences.read()
        val languageSelector = ComboBox(DiagnosticLanguagePreference.entries.toTypedArray()).apply {
            selectedItem = current.languagePreference
        }
        val emphasisSelector = JBCheckBox(
            DiagnosticLanguage.ENGLISH.message("settings.emphasis.label"),
            current.emphasizeAdoption
        )
        language = languageSelector
        emphasizeAdoption = emphasisSelector
        return FormBuilder.createFormBuilder()
            .addLabeledComponent(JBLabel(DiagnosticLanguage.ENGLISH.message("settings.language.label")), languageSelector)
            .addComponent(emphasisSelector)
            .addTooltip(DiagnosticLanguage.ENGLISH.message("settings.emphasis.help"))
            .addComponentFillVertically(javax.swing.JPanel(), 0)
            .panel
    }

    private fun selectedPreferences(): CspPreferences? {
        val selectedLanguage = language?.selectedItem as? DiagnosticLanguagePreference ?: return null
        return CspPreferences(selectedLanguage, emphasizeAdoption?.isSelected ?: return null)
    }

    override fun isModified(): Boolean = selectedPreferences()?.let { it != CspPreferences.read() } ?: false

    override fun apply() {
        val selected = selectedPreferences() ?: return
        if (selected == CspPreferences.read()) return
        CspPreferences.write(selected)
        // Re-run inspections in open projects so an IDE restart is not necessary.
        for (project in ProjectManager.getInstance().openProjects) {
            if (!project.isDisposed) DaemonCodeAnalyzer.getInstance(project).restart("CSP Inspector preferences changed")
        }
    }

    override fun reset() {
        val current = CspPreferences.read()
        language?.selectedItem = current.languagePreference
        emphasizeAdoption?.isSelected = current.emphasizeAdoption
    }

    override fun disposeUIResources() {
        language = null
        emphasizeAdoption = null
    }
}
