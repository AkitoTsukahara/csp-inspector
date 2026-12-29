package dev.cspinspector.adapter.report.json

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import dev.cspinspector.adapter.report.CspStructuredReports
import dev.cspinspector.application.i18n.DiagnosticLanguage
import dev.cspinspector.application.scan.ScanExclusions
import dev.cspinspector.application.scan.ScanFile
import dev.cspinspector.application.scan.ScanFileConditions
import dev.cspinspector.application.scan.ScanFileStatus
import dev.cspinspector.application.scan.ScanFinding
import dev.cspinspector.application.scan.ScanFindingKind
import dev.cspinspector.application.scan.ScanResult
import java.io.FilterReader
import java.io.IOException
import java.io.Reader
import java.time.Instant
import java.time.format.DateTimeParseException

internal class InvalidPreviousReport(val unsupportedSchema: Boolean = false) : IllegalArgumentException()

/** Read JSON reports produced by CSP Inspector, including version 1 reports that predate comparisons. */
internal object CspPreviousReportReader {
    private val ruleId = Regex("CSP[0-9]+")
    private val extension = Regex("[a-z0-9]+(?:\\.[a-z0-9]+)*")
    private val fingerprint = Regex("[0-9a-f]{64}")

    fun read(reader: Reader, checkCanceled: () -> Unit = {}): ScanResult {
        try {
            val cancellable = object : FilterReader(reader) {
                override fun read(buffer: CharArray, offset: Int, length: Int): Int {
                    checkCanceled()
                    return super.read(buffer, offset, length)
                }
            }
            val input = JsonReader(cancellable).apply { strictness = Strictness.STRICT }
            val report = JsonParser.parseReader(input).objectValue()
            validate(input.peek() == JsonToken.END_DOCUMENT)
            val tool = report.required("tool").objectValue()
            validate(tool.text("name") == CspStructuredReports.TOOL_NAME)
            if (report.integer("schemaVersion") != CspStructuredReports.JSON_SCHEMA_VERSION)
                throw InvalidPreviousReport(unsupportedSchema = true)
            val scope = report.text("scope").also { validate(it == "." || it.isRelativePath()) }
            val extensions = report.required("extensions").arrayValue().map { it.stringValue() }.toSet()
            validate(extensions.isNotEmpty() && extensions.all(extension::matches))
            val files = report.required("files").arrayValue().map {
                checkCanceled()
                readFile(it.objectValue(), checkCanceled)
            }
            validate(files.map { it.path }.toSet().size == files.size)
            val exclusions = report.get("scanExclusions")?.objectValue()?.let {
                val count = it.integer("count").also { value -> validate(value >= 0) }
                val key = it.text("fingerprint").also { value -> validate(fingerprint.matches(value)) }
                ScanExclusions(count, key)
            }
            val language = when (report.text("language")) {
                "en" -> DiagnosticLanguage.ENGLISH
                "ja" -> DiagnosticLanguage.JAPANESE
                else -> throw InvalidPreviousReport()
            }
            return ScanResult(scope, extensions, tool.text("version"), language,
                Instant.parse(report.text("started")), files, exclusions)
        } catch (_: JsonParseException) {
            throw InvalidPreviousReport()
        } catch (_: ArithmeticException) {
            throw InvalidPreviousReport()
        } catch (_: NumberFormatException) {
            throw InvalidPreviousReport()
        } catch (_: DateTimeParseException) {
            throw InvalidPreviousReport()
        } catch (_: com.google.gson.stream.MalformedJsonException) {
            throw InvalidPreviousReport()
        } catch (_: IOException) {
            throw InvalidPreviousReport()
        }
    }

    private fun readFile(file: JsonObject, checkCanceled: () -> Unit): ScanFile {
        val path = file.text("path").also { validate(it.isRelativePath()) }
        val statusName = file.text("status")
        val status = ScanFileStatus.entries.firstOrNull { it.reportName.equals(statusName, true) }
            ?: throw InvalidPreviousReport()
        val configuration = file.get("configuration")?.stringValue()?.also { validate(it.isRelativePath()) }
        val hidden = file.integer("hiddenUnknown").also { validate(it >= 0) }
        val conditions = file.get("scanConditions")?.objectValue()?.let {
            val modifiedAt = it.get("configurationModifiedAt")?.numberValue()?.longValueExact()
            val reportUnknown = it.required("reportUnknown")
            validate(reportUnknown.isJsonPrimitive && reportUnknown.asJsonPrimitive.isBoolean)
            ScanFileConditions(modifiedAt, reportUnknown.asBoolean)
        }
        val findings = file.required("findings").arrayValue().map {
            checkCanceled()
            readFinding(it.objectValue())
        }
        validate((status == ScanFileStatus.POLICY || status == ScanFileStatus.ADOPTION) ||
            (findings.isEmpty() && hidden == 0))
        return ScanFile(path, status, configuration, findings, hidden, conditions = conditions)
    }

    private fun readFinding(finding: JsonObject): ScanFinding {
        val rule = finding.text("ruleId").also { validate(ruleId.matches(it)) }
        val line = finding.integer("line").also { validate(it > 0) }
        val column = finding.integer("column").also { validate(it > 0) }
        val verdict = finding.text("verdict")
        val kind = ScanFindingKind.entries.firstOrNull { it.name.equals(verdict, true) } ?: throw InvalidPreviousReport()
        return ScanFinding(rule, line, column, kind, finding.get("directive")?.stringValue(), finding.text("message"))
    }

    private fun JsonElement.objectValue() = if (isJsonObject) asJsonObject else throw InvalidPreviousReport()
    private fun JsonElement.arrayValue() = if (isJsonArray) asJsonArray else throw InvalidPreviousReport()
    private fun JsonElement.stringValue() =
        if (isJsonPrimitive && asJsonPrimitive.isString) asString else throw InvalidPreviousReport()
    private fun JsonElement.numberValue() =
        if (isJsonPrimitive && asJsonPrimitive.isNumber) asBigDecimal else throw InvalidPreviousReport()
    private fun JsonObject.required(name: String) = get(name) ?: throw InvalidPreviousReport()
    private fun JsonObject.text(name: String) = required(name).stringValue()
    private fun JsonObject.integer(name: String) = required(name).numberValue().intValueExact()

    private fun String.isRelativePath(): Boolean =
        '\u0000' !in this && split('/').none { it.isEmpty() || it == "." || it == ".." }

    private fun validate(condition: Boolean) {
        if (!condition) throw InvalidPreviousReport()
    }
}
