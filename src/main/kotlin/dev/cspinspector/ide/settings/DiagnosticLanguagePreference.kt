package dev.cspinspector.ide.settings

import dev.cspinspector.adapter.i18n.message
import dev.cspinspector.application.i18n.DiagnosticLanguage
import java.util.Locale

enum class DiagnosticLanguagePreference {
    IDE, ENGLISH, JAPANESE;

    override fun toString(): String = DiagnosticLanguage.ENGLISH.message("settings.language." + name.lowercase(Locale.ROOT))

    fun resolve(ideLocale: Locale): DiagnosticLanguage = when (this) {
        IDE -> if (ideLocale.language == Locale.JAPANESE.language) DiagnosticLanguage.JAPANESE
               else DiagnosticLanguage.ENGLISH
        ENGLISH -> DiagnosticLanguage.ENGLISH
        JAPANESE -> DiagnosticLanguage.JAPANESE
    }

    companion object {
        fun fromStored(value: String?): DiagnosticLanguagePreference =
            entries.firstOrNull { it.name == value } ?: IDE
    }
}
