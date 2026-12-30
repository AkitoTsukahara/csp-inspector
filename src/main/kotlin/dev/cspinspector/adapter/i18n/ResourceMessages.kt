package dev.cspinspector.adapter.i18n

import dev.cspinspector.application.config.CONFIG_FIELDS
import dev.cspinspector.application.config.ConfigProblem
import dev.cspinspector.application.i18n.DiagnosticLanguage
import dev.cspinspector.application.port.MessageCatalog
import dev.cspinspector.domain.evaluation.UnknownReason
import dev.cspinspector.domain.rule.CspRule
import java.util.Locale
import java.util.ResourceBundle

private class ResourceMessages(locale: Locale) : MessageCatalog {
    private val bundle = ResourceBundle.getBundle("messages.CspInspector", locale,
        ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_PROPERTIES))
    private val argument = Regex("\\{([0-9]+)\\}")

    override fun message(key: String, vararg arguments: Any?): String =
        argument.replace(bundle.getString(key)) { arguments[it.groupValues[1].toInt()].toString() }
}

private val english by lazy { ResourceMessages(Locale.ROOT) }
private val japanese by lazy { ResourceMessages(Locale.JAPANESE) }

internal fun DiagnosticLanguage.message(key: String, vararg arguments: Any?): String =
    (if (this == DiagnosticLanguage.JAPANESE) japanese else english).message(key, *arguments)

internal fun CspRule.label(language: DiagnosticLanguage) = language.message("rule." + name.lowercase(Locale.ROOT))
internal fun UnknownReason.label(language: DiagnosticLanguage) = language.message("unknown." + name.lowercase(Locale.ROOT))
internal fun UnknownReason.guidance(language: DiagnosticLanguage) = language.message("unknown." + name.lowercase(Locale.ROOT) + ".guidance")
internal fun ConfigProblem.message(language: DiagnosticLanguage, field: String? = null): String =
    language.message("config.problem." + name.lowercase(Locale.ROOT))
        .replace("{field}", field?.takeIf { it in CONFIG_FIELDS } ?: "?")
