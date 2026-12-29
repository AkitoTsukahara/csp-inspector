package dev.cspinspector.adapter.report

import dev.cspinspector.adapter.report.json.JsonReportWriter
import dev.cspinspector.adapter.report.sarif.SarifReportWriter
import dev.cspinspector.application.scan.ReportWriter
import dev.cspinspector.application.scan.ScanResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE

internal enum class ScanReportFormat(val extension: String, val writer: ReportWriter) {
    HTML("html", HtmlReportWriter), JSON("json", JsonReportWriter), SARIF("sarif", SarifReportWriter)
}

internal object CspScanReport {
    fun save(path: Path, result: ScanResult, format: ScanReportFormat = ScanReportFormat.HTML) {
        Files.newBufferedWriter(path, Charsets.UTF_8, CREATE_NEW, WRITE).use { writer ->
            format.writer.write(writer, result)
        }
    }
}
