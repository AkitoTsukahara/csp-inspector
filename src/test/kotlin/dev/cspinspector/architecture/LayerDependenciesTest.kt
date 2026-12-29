package dev.cspinspector.architecture

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.readText

class LayerDependenciesTest {
    private val sourceRoot = Path.of("src/main/kotlin/dev/cspinspector")
    private val allowedInternalLayers = mapOf(
        "core" to setOf("core", "domain"),
        "domain" to setOf("domain"),
        "application" to setOf("application", "domain"),
        "adapter" to setOf("adapter", "application", "domain"),
        "ide" to setOf("ide", "adapter", "application", "domain", "core")
    )
    private val imports = Regex("""^import\s+([\w.*]+)""", RegexOption.MULTILINE)
    private val migrationExceptions = setOf(
        "core/Config.kt:com.google.gson.JsonObject",
        "core/Config.kt:com.google.gson.JsonParser",
        "core/Config.kt:com.google.gson.Strictness",
        "core/Config.kt:com.google.gson.stream.JsonReader",
        "core/Config.kt:com.google.gson.stream.JsonToken",
        "adapter/report/CspScanReport.kt:dev.cspinspector.core.DiagnosticLanguage",
        "adapter/report/CspStructuredReports.kt:dev.cspinspector.core.DiagnosticLanguage",
        "adapter/report/json/CspPreviousReportReader.kt:dev.cspinspector.core.DiagnosticLanguage",
        "application/config/ConfigScope.kt:dev.cspinspector.core.CONFIG_FILENAME",
        "application/scan/ScanResult.kt:dev.cspinspector.core.DiagnosticLanguage",
        "domain/evaluation/PolicyEvaluator.kt:dev.cspinspector.core.DiagnosticLanguage",
        "domain/evaluation/UnknownReason.kt:dev.cspinspector.core.DiagnosticLanguage",
        "domain/review/PolicyDiagnostics.kt:dev.cspinspector.core.DiagnosticLanguage",
        "domain/rule/CspRule.kt:dev.cspinspector.core.DiagnosticLanguage"
    )

    @Test fun dependenciesPointInward() {
        val violations = Files.walk(sourceRoot).use { files ->
            files.filter { it.extension == "kt" }.toList().flatMap { file ->
                val path = sourceRoot.relativize(file)
                val layer = path.getName(0).toString()
                val relativePath = path.joinToString("/")
                val found = imports.findAll(file.readText()).map { it.groupValues[1] }
                val disallowed = found.filterNot { isAllowed(layer, it) }.map { "$relativePath:$it" }
                val unknownLayer = listOf("$relativePath:unrecognized layer").filter { layer !in allowedInternalLayers }
                unknownLayer + disallowed.toList()
            }.toSet()
        }
        assertEquals("Remove resolved exceptions and check new dependencies against the architecture.", migrationExceptions, violations)
    }

    private fun isAllowed(layer: String, dependency: String): Boolean = when {
        dependency.startsWith("dev.cspinspector.") ->
            dependency.removePrefix("dev.cspinspector.").substringBefore('.') in allowedInternalLayers[layer].orEmpty()
        dependency.startsWith("com.google.gson.") -> layer == "adapter"
        dependency.startsWith("com.intellij.") || dependency.startsWith("org.jetbrains.") ||
            dependency.startsWith("javax.swing.") || dependency.startsWith("java.awt.") ->
            layer == "ide"
        else -> dependency.startsWith("java.") || dependency.startsWith("kotlin.")
    }
}
