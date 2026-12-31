package dev.cspinspector.adapter.report

import com.google.gson.JsonParser
import dev.cspinspector.application.i18n.DiagnosticLanguage
import dev.cspinspector.application.scan.ScanFile
import dev.cspinspector.application.scan.ScanFileStatus
import dev.cspinspector.application.scan.ScanFinding
import dev.cspinspector.application.finding.FindingKind
import dev.cspinspector.application.scan.ScanResult
import dev.cspinspector.domain.rule.CspRule
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.time.Instant
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CspStructuredReportsTest {
    @get:Rule val folder = TemporaryFolder()

    private val path = "page:例 #1%.html"
    private val result = ScanResult(".", setOf("html"), "test", DiagnosticLanguage.JAPANESE, Instant.EPOCH, listOf(
        ScanFile(path, ScanFileStatus.POLICY, "csp-inspector.json", listOf(
            ScanFinding("CSP002", 2, 9, FindingKind.BLOCKED, "script-src-attr", "指摘 <検査>"),
            ScanFinding("CSP009", 3, 2, FindingKind.UNKNOWN, "script-src", "判定不能")
        ), hiddenUnknown = 1),
        ScanFile("baseline.html", ScanFileStatus.ADOPTION, findings = listOf(
            ScanFinding("CSP001", 1, 1, FindingKind.ADOPTION, null, "導入候補")
        )),
        ScanFile("excluded.html", ScanFileStatus.EXCLUDED),
        ScanFile("invalid/page.html", ScanFileStatus.INVALID_CONFIG, "invalid/csp-inspector.json", error = "設定不正"),
        ScanFile("failed.html", ScanFileStatus.FAILED, error = "読み込み失敗")
    ))

    @Test fun jsonContainsVersionedResultsAndFileStates() {
        val document = save(ScanReportFormat.JSON)
        assertEquals(1, document["schemaVersion"].asInt)
        assertEquals("ja", document["language"].asString)
        val summary = document.getAsJsonObject("summary")
        assertEquals(3, summary["findings"].asInt)
        assertEquals(2, summary["unknown"].asInt)
        assertEquals(2, summary["failed"].asInt)
        val files = document.getAsJsonArray("files").map { it.asJsonObject }
        assertEquals(listOf("policy", "baseline", "excluded", "invalid_config", "failed"), files.map { it["status"].asString })
        val first = files.first()
        assertEquals(path, first["path"].asString)
        assertEquals("csp-inspector.json", first["configuration"].asString)
        assertEquals(1, first["hiddenUnknown"].asInt)
        val finding = first.getAsJsonArray("findings")[0].asJsonObject
        assertEquals("CSP002", finding["ruleId"].asString)
        assertEquals(2, finding["line"].asInt)
        assertEquals(9, finding["column"].asInt)
        assertEquals("script-src-attr", finding["directive"].asString)
        assertEquals("指摘 <検査>", finding["message"].asString)
        assertEquals("設定不正", files[3]["error"].asString)
    }

    @Test fun sarifUsesRelativeUrisAndKeepsTheMeaningOfEachVerdict() {
        val document = save(ScanReportFormat.SARIF)
        assertEquals("2.1.0", document["version"].asString)
        val run = document.getAsJsonArray("runs")[0].asJsonObject
        assertEquals("utf16CodeUnits", run["columnKind"].asString)
        assertFalse(run.getAsJsonArray("invocations")[0].asJsonObject["executionSuccessful"].asBoolean)
        assertFalse(run.has("originalUriBaseIds"))
        val rules = run.getAsJsonObject("tool").getAsJsonObject("driver").getAsJsonArray("rules")
            .map { it.asJsonObject["id"].asString }
        assertEquals(CspRule.entries.map(CspRule::id).sorted(), rules)
        for (result in run.getAsJsonArray("results").map { it.asJsonObject }) {
            assertEquals(result["ruleId"].asString, rules[result["ruleIndex"].asInt])
        }
        val files = run.getAsJsonArray("artifacts")
        assertEquals("invalid_config", files[3].asJsonObject.getAsJsonObject("properties")["status"].asString)
        val results = run.getAsJsonArray("results").map { it.asJsonObject }
        assertEquals(listOf("fail", "open", "review"), results.map { it["kind"].asString })
        assertEquals(listOf("warning", "none", "none"), results.map { it["level"].asString })
        assertEquals(listOf("blocked", "unknown", "adoption"), results.map {
            it.getAsJsonObject("properties")["verdict"].asString
        })
        val location = results[0].getAsJsonArray("locations")[0].asJsonObject.getAsJsonObject("physicalLocation")
        val artifact = location.getAsJsonObject("artifactLocation")
        assertEquals("page%3A%E4%BE%8B%20%231%25.html", artifact["uri"].asString)
        assertEquals("SRCROOT", artifact["uriBaseId"].asString)
        assertEquals(0, artifact["index"].asInt)
        assertEquals(2, location.getAsJsonObject("region")["startLine"].asInt)
        assertEquals(9, location.getAsJsonObject("region")["startColumn"].asInt)
        assertEquals(2, location.getAsJsonObject("region")["endLine"].asInt)
        assertEquals(10, location.getAsJsonObject("region")["endColumn"].asInt)
    }

    @Test fun structuredExportsNeverOverwriteExistingReports() {
        for (format in listOf(ScanReportFormat.JSON, ScanReportFormat.SARIF)) {
            val destination = folder.newFile("already.${format.extension}").toPath()
            Files.writeString(destination, "existing")
            assertThrows(FileAlreadyExistsException::class.java) { CspScanReport.save(destination, result, format) }
            assertEquals("existing", Files.readString(destination))
        }
    }

    private fun save(format: ScanReportFormat): com.google.gson.JsonObject {
        val destination = folder.root.toPath().resolve("report.${format.extension}")
        CspScanReport.save(destination, result, format)
        return Files.newBufferedReader(destination).use { JsonParser.parseReader(it).asJsonObject }
    }
}
