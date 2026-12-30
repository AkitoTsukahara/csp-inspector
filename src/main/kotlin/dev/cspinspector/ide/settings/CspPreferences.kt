package dev.cspinspector.ide.settings

import com.intellij.DynamicBundle
import com.intellij.ide.util.PropertiesComponent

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
