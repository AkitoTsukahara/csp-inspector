package dev.cspinspector.adapter.report

import dev.cspinspector.adapter.i18n.guidance
import dev.cspinspector.adapter.i18n.hiddenUnknownSummary
import dev.cspinspector.adapter.i18n.label
import dev.cspinspector.adapter.i18n.message
import dev.cspinspector.adapter.i18n.summary
import dev.cspinspector.application.i18n.DiagnosticLanguage
import dev.cspinspector.application.scan.ScanResult
import java.io.Writer
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE

internal enum class ScanReportFormat(val extension: String) {
    HTML("html"), JSON("json"), SARIF("sarif")
}

internal object CspScanReport {
    fun save(path: Path, result: ScanResult, format: ScanReportFormat = ScanReportFormat.HTML) {
        Files.newBufferedWriter(path, Charsets.UTF_8, CREATE_NEW, WRITE).use { writer ->
            when (format) {
                ScanReportFormat.HTML -> renderHtml(writer, result)
                ScanReportFormat.JSON -> CspStructuredReports.writeJson(writer, result)
                ScanReportFormat.SARIF -> CspStructuredReports.writeSarif(writer, result)
            }
        }
    }

    private fun renderHtml(writer: Writer, result: ScanResult) {
        val language = result.language
        val locale = if (language == DiagnosticLanguage.JAPANESE) "ja" else "en"
                val title = escape(language.message("report.html.csp.inspector.report"))
        val completion = if (result.failed == 0) escape(language.message("report.html.completed"))
            else escape(language.message("report.html.completed.with.inspection.errors"))
        writer.write("""
            <!doctype html>
            <html lang="$locale">
            <head>
            <meta charset="UTF-8">
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'">
            <title>$title</title>
            <style>
              :root { color-scheme: light dark; }
              body { max-width: 74rem; margin: 2rem auto; padding: 0 1rem; font: 1rem/1.6 system-ui, sans-serif; }
              h1, h2, h3 { line-height: 1.25; }
              table { border-collapse: collapse; width: 100%; }
              td, th { padding: .4rem .65rem; border: 1px solid; text-align: start; vertical-align: top; }
              dl { display: grid; grid-template-columns: max-content 1fr; gap: .25rem 1rem; }
              dd { margin: 0; overflow-wrap: anywhere; }
              code, h3 { overflow-wrap: anywhere; }
            </style>
            </head>
            <body>
            <h1>$title</h1>
            <p>$completion · ${escape(result.summary())}</p>
            <dl>
            <dt>${escape(language.message("report.html.started.utc"))}</dt><dd>${escape(result.started.toString())}</dd>
            <dt>${escape(language.message("report.html.plugin.version"))}</dt><dd>${escape(result.version)}</dd>
            <dt>${escape(language.message("report.html.scope"))}</dt><dd><code>${escape(result.scope)}</code></dd>
            <dt>${escape(language.message("report.html.extensions"))}</dt><dd>${escape(result.extensions.sorted().joinToString(", "))}</dd>
            </dl>
            <p>${escape(language.message("report.html.static.csp.analysis.zero.findings.do"))}</p>
        """.trimIndent())
        if (result.hiddenUnknown > 0) {
            writer.write("<h2>${escape(language.message("report.html.hidden.unknown.findings"))} · ${result.hiddenUnknown}</h2>")
            if (result.hiddenUnknownReasons.isNotEmpty()) {
                writer.write("<ul>")
                for ((reason, count) in result.hiddenUnknownReasons.toSortedMap()) {
                    writer.write("<li>${escape(reason.label(language))} · $count <br>${escape(reason.guidance(language))}</li>")
                }
                writer.write("</ul>")
            }
            writer.write("<p>${escape(language.message("report.html.set.reportunknown.to.true.in.the"))}</p>")
        }
        writer.write("<h2>${escape(language.message("report.html.findings.by.rule"))}</h2>")
        if (result.byRule.isEmpty()) writer.write("<p>${escape(language.message("report.html.no.findings"))}</p>")
        else {
            writer.write("<ul>")
            for ((rule, count) in result.byRule) writer.write("<li>${escape(rule)} · $count</li>")
            writer.write("</ul>")
        }
        writer.write("<h2>${escape(language.message("report.html.files"))}</h2>")
        for (file in result.files) {
            val status = escape(file.status.label(language))
            val config = file.configuration?.let { " · <code>${escape(it)}</code>" }.orEmpty()
            writer.write("<section><h3>${escape(file.path)}</h3><p>$status$config</p>")
            file.error?.let { writer.write("<p>${escape(it)}</p>") }
            file.hiddenUnknownSummary(language)?.let { writer.write("<p>${escape(it)}</p>") }
            if (file.findings.isNotEmpty()) {
                writer.write("<table><thead><tr><th>${escape(language.message("report.html.rule"))}</th><th>${escape(language.message("report.html.line.column"))}</th>" +
                    "<th>${escape(language.message("report.html.verdict"))}</th><th>${escape(language.message("report.html.directive"))}</th>" +
                    "<th>${escape(language.message("report.html.message"))}</th></tr></thead><tbody>")
                for (finding in file.findings) {
                    writer.write("<tr><td>${escape(finding.rule)}</td><td>${finding.line}:${finding.column}</td>" +
                        "<td>${escape(finding.kind.label(language))}</td><td>${escape(finding.directive.orEmpty())}</td>" +
                        "<td>${escape(finding.message)}</td></tr>")
                }
                writer.write("</tbody></table>")
            }
            writer.write("</section>")
        }
        writer.write("</body></html>\n")
    }

    private fun escape(text: String): String = buildString {
        for (character in text) append(when (character) {
            '&' -> "&amp;"
            '<' -> "&lt;"
            '>' -> "&gt;"
            '"' -> "&quot;"
            '\'' -> "&#39;"
            else -> character
        })
    }
}
