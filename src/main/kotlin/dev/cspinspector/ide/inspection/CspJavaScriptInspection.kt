package dev.cspinspector.ide.inspection

import dev.cspinspector.adapter.i18n.message
import dev.cspinspector.application.i18n.DiagnosticLanguage
import dev.cspinspector.ide.settings.CspPreferences

class CspJavaScriptInspection : CspSourceInspection() {
    override val languageId = "JavaScript"

    override fun getStaticDescription(): String? =
        if (CspPreferences.read().diagnosticLanguage() == DiagnosticLanguage.JAPANESE)
            DiagnosticLanguage.JAPANESE.message("inspection.description.javascript")
        else super.getStaticDescription()
}
