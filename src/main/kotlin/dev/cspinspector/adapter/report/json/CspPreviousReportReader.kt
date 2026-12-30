package dev.cspinspector.adapter.report.json

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import dev.cspinspector.adapter.report.REPORT_TOOL_NAME
import dev.cspinspector.adapter.report.json.JsonReportSchema.ACCEPTED
import dev.cspinspector.adapter.report.json.JsonReportSchema.COLUMN
import dev.cspinspector.adapter.report.json.JsonReportSchema.CONFIGURATION
import dev.cspinspector.adapter.report.json.JsonReportSchema.CONFIGURATION_MODIFIED_AT
import dev.cspinspector.adapter.report.json.JsonReportSchema.COUNT
import dev.cspinspector.adapter.report.json.JsonReportSchema.DIRECTIVE
import dev.cspinspector.adapter.report.json.JsonReportSchema.EXTENSIONS
import dev.cspinspector.adapter.report.json.JsonReportSchema.FILES
import dev.cspinspector.adapter.report.json.JsonReportSchema.FINDINGS
import dev.cspinspector.adapter.report.json.JsonReportSchema.FINGERPRINT
import dev.cspinspector.adapter.report.json.JsonReportSchema.HIDDEN_UNKNOWN
import dev.cspinspector.adapter.report.json.JsonReportSchema.JSON_SCHEMA_VERSION
import dev.cspinspector.adapter.report.json.JsonReportSchema.IDE_BUILD_RANGE
import dev.cspinspector.adapter.report.json.JsonReportSchema.LANGUAGE
import dev.cspinspector.adapter.report.json.JsonReportSchema.LINE
import dev.cspinspector.adapter.report.json.JsonReportSchema.MESSAGE
import dev.cspinspector.adapter.report.json.JsonReportSchema.NAME
import dev.cspinspector.adapter.report.json.JsonReportSchema.PATH
import dev.cspinspector.adapter.report.json.JsonReportSchema.REPORT_UNKNOWN
import dev.cspinspector.adapter.report.json.JsonReportSchema.RULE_ID
import dev.cspinspector.adapter.report.json.JsonReportSchema.SCAN_CONDITIONS
import dev.cspinspector.adapter.report.json.JsonReportSchema.SCAN_EXCLUSIONS
import dev.cspinspector.adapter.report.json.JsonReportSchema.SCHEMA_VERSION
import dev.cspinspector.adapter.report.json.JsonReportSchema.SCOPE
import dev.cspinspector.adapter.report.json.JsonReportSchema.SINCE_BUILD
import dev.cspinspector.adapter.report.json.JsonReportSchema.STARTED
import dev.cspinspector.adapter.report.json.JsonReportSchema.STATUS
import dev.cspinspector.adapter.report.json.JsonReportSchema.TOOL
import dev.cspinspector.adapter.report.json.JsonReportSchema.UNTIL_BUILD
import dev.cspinspector.adapter.report.json.JsonReportSchema.VERDICT
import dev.cspinspector.adapter.report.json.JsonReportSchema.VERSION
import dev.cspinspector.application.finding.FindingKind
import dev.cspinspector.application.i18n.DiagnosticLanguage
import dev.cspinspector.application.scan.IdeBuildRange
import dev.cspinspector.application.scan.ScanExclusions
import dev.cspinspector.application.scan.ScanFile
import dev.cspinspector.application.scan.ScanFileConditions
import dev.cspinspector.application.scan.ScanFileStatus
import dev.cspinspector.application.scan.ScanFinding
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
            val tool = report.required(TOOL).objectValue()
            validate(tool.text(NAME) == REPORT_TOOL_NAME)
            if (report.integer(SCHEMA_VERSION) != JSON_SCHEMA_VERSION)
                throw InvalidPreviousReport(unsupportedSchema = true)
            val scope = report.text(SCOPE).also { validate(it == "." || it.isRelativePath()) }
            val extensions = report.required(EXTENSIONS).arrayValue().map { it.stringValue() }.toSet()
            validate(extensions.isNotEmpty() && extensions.all(extension::matches))
            val files = report.required(FILES).arrayValue().map {
                checkCanceled()
                readFile(it.objectValue(), checkCanceled)
            }
            validate(files.map { it.path }.toSet().size == files.size)
            val exclusions = report.get(SCAN_EXCLUSIONS)?.objectValue()?.let {
                val count = it.integer(COUNT).also { value -> validate(value >= 0) }
                val key = it.text(FINGERPRINT).also { value -> validate(fingerprint.matches(value)) }
                ScanExclusions(count, key)
            }
            val language = when (report.text(LANGUAGE)) {
                "en" -> DiagnosticLanguage.ENGLISH
                "ja" -> DiagnosticLanguage.JAPANESE
                else -> throw InvalidPreviousReport()
            }
            val ideBuildRange = tool.get(IDE_BUILD_RANGE)?.objectValue()?.let {
                IdeBuildRange(it.text(SINCE_BUILD), it.text(UNTIL_BUILD))
            }
            return ScanResult(scope, extensions, tool.text(VERSION), language,
                Instant.parse(report.text(STARTED)), files, exclusions, ideBuildRange)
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
        val path = file.text(PATH).also { validate(it.isRelativePath()) }
        val statusName = file.text(STATUS)
        val status = ScanFileStatus.entries.firstOrNull { it.reportName.equals(statusName, true) }
            ?: throw InvalidPreviousReport()
        val configuration = file.get(CONFIGURATION)?.stringValue()?.also { validate(it.isRelativePath()) }
        val hidden = file.integer(HIDDEN_UNKNOWN).also { validate(it >= 0) }
        val conditions = file.get(SCAN_CONDITIONS)?.objectValue()?.let {
            val modifiedAt = it.get(CONFIGURATION_MODIFIED_AT)?.numberValue()?.longValueExact()
            val reportUnknown = it.required(REPORT_UNKNOWN)
            validate(reportUnknown.isJsonPrimitive && reportUnknown.asJsonPrimitive.isBoolean)
            ScanFileConditions(modifiedAt, reportUnknown.asBoolean)
        }
        val findings = file.required(FINDINGS).arrayValue().map {
            checkCanceled()
            readFinding(it.objectValue())
        }
        validate((status == ScanFileStatus.POLICY || status == ScanFileStatus.ADOPTION) ||
            (findings.isEmpty() && hidden == 0))
        return ScanFile(path, status, configuration, findings, hidden, conditions = conditions)
    }

    private fun readFinding(finding: JsonObject): ScanFinding {
        val rule = finding.text(RULE_ID).also { validate(ruleId.matches(it)) }
        val line = finding.integer(LINE).also { validate(it > 0) }
        val column = finding.integer(COLUMN).also { validate(it > 0) }
        val verdict = finding.text(VERDICT)
        val kind = FindingKind.entries.firstOrNull { it.name.equals(verdict, true) } ?: throw InvalidPreviousReport()
        val accepted = finding.get(ACCEPTED)?.let {
            validate(it.isJsonPrimitive && it.asJsonPrimitive.isBoolean)
            it.asBoolean
        } ?: false
        validate(!accepted || kind == FindingKind.BLOCKED)
        return ScanFinding(rule, line, column, kind, finding.get(DIRECTIVE)?.stringValue(), finding.text(MESSAGE), accepted)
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
