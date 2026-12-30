package dev.cspinspector.ide.inspection

import dev.cspinspector.adapter.i18n.message
import dev.cspinspector.application.i18n.DiagnosticLanguage
import dev.cspinspector.ide.settings.CspPreferences

class CspHtmlInspection : CspSourceInspection() {
    override val languageId = "HTML"

    override fun getStaticDescription(): String? = if (CspPreferences.read().diagnosticLanguage() == DiagnosticLanguage.JAPANESE)
        DiagnosticLanguage.JAPANESE.message("inspection.description.html")
        else super.getStaticDescription()
}
