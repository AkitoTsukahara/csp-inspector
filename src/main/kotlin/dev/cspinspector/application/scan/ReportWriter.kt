package dev.cspinspector.application.scan

import java.io.Writer

internal fun interface ReportWriter {
    fun write(writer: Writer, result: ScanResult)
}
