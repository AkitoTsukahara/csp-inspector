package dev.cspinspector.adapter.report

import dev.cspinspector.adapter.report.json.JsonReportWriter
import dev.cspinspector.adapter.report.sarif.SarifReportWriter
import dev.cspinspector.application.scan.ReportWriter
import dev.cspinspector.application.scan.ScanResult
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

internal enum class ScanReportFormat(val extension: String, val writer: ReportWriter) {
    HTML("html", HtmlReportWriter), JSON("json", JsonReportWriter), SARIF("sarif", SarifReportWriter)
}

internal object CspScanReport {
    private val timestamp = DateTimeFormatter.ofPattern("uuuuMMdd-HHmmss'Z'", Locale.ROOT).withZone(ZoneOffset.UTC)

    fun suggestedFileName(
        directory: Path,
        started: Instant,
        format: ScanReportFormat,
        pendingWrites: Set<Path> = emptySet()
    ): String {
        val stem = "csp-inspector-report-${timestamp.format(started)}"
        for (number in generateSequence(1) { it + 1 }) {
            val suffix = if (number == 1) "" else "-$number"
            val name = "$stem$suffix.${format.extension}"
            val path = directory.resolve(name)
            if (path !in pendingWrites && !Files.exists(path, NOFOLLOW_LINKS)) return name
        }
        error("No report filename available")
    }

    fun save(path: Path, result: ScanResult, format: ScanReportFormat = ScanReportFormat.HTML) {
        Files.newBufferedWriter(path, Charsets.UTF_8, CREATE_NEW, WRITE).use { writer ->
            format.writer.write(writer, result)
        }
    }
}
