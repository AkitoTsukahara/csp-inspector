package dev.cspinspector.ide

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.FormBuilder
import dev.cspinspector.core.DiagnosticLanguage
import javax.swing.JComponent

data class CspPreferences(
    val language: DiagnosticLanguage = DiagnosticLanguage.ENGLISH,
    val emphasizeAdoption: Boolean = false
) {
    companion object {
        private const val LANGUAGE_KEY = "dev.cspinspector.language"
        private const val EMPHASIS_KEY = "dev.cspinspector.emphasizeAdoption"

        fun read(): CspPreferences {
            val properties = PropertiesComponent.getInstance()
            return CspPreferences(
                DiagnosticLanguage.fromStored(properties.getValue(LANGUAGE_KEY)),
                properties.getBoolean(EMPHASIS_KEY, false)
            )
        }

        fun write(value: CspPreferences) {
            val properties = PropertiesComponent.getInstance()
            properties.setValue(LANGUAGE_KEY, value.language.name, DiagnosticLanguage.ENGLISH.name)
            properties.setValue(EMPHASIS_KEY, value.emphasizeAdoption, false)
        }
    }
}

/** Application-level preferences, independent of the project's checked-in CSP policy. */
class CspPreferencesConfigurable : Configurable {
    private var language: ComboBox<DiagnosticLanguage>? = null
    private var emphasizeAdoption: JBCheckBox? = null

    override fun getDisplayName(): String = "CSP Inspector"

    override fun createComponent(): JComponent {
        val current = CspPreferences.read()
        val languageSelector = ComboBox(DiagnosticLanguage.entries.toTypedArray()).apply {
            selectedItem = current.language
        }
        val emphasisSelector = JBCheckBox(
            "Emphasize adoption candidates / CSP導入候補を強調する",
            current.emphasizeAdoption
        )
        language = languageSelector
        emphasizeAdoption = emphasisSelector
        return FormBuilder.createFormBuilder()
            .addLabeledComponent(JBLabel("Language / 言語:"), languageSelector)
            .addComponent(emphasisSelector)
            .addTooltip("Uses normal warning highlighting for adoption candidates; does not change CSP verdicts. / 判定自体は変更しません。")
            .addComponentFillVertically(javax.swing.JPanel(), 0)
            .panel
    }

    private fun selectedPreferences(): CspPreferences? {
        val selectedLanguage = language?.selectedItem as? DiagnosticLanguage ?: return null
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
        language?.selectedItem = current.language
        emphasizeAdoption?.isSelected = current.emphasizeAdoption
    }

    override fun disposeUIResources() {
        language = null
        emphasizeAdoption = null
    }
}
