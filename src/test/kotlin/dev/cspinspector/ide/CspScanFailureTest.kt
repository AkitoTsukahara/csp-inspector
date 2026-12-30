package dev.cspinspector.ide

import com.intellij.openapi.fileTypes.PlainTextFileType
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.testFramework.HeavyPlatformTestCase
import com.intellij.testFramework.LightVirtualFile
import dev.cspinspector.adapter.report.CspScanReport
import dev.cspinspector.adapter.report.ScanReportFormat
import dev.cspinspector.application.i18n.DiagnosticLanguage
import dev.cspinspector.application.scan.ScanFileStatus
import dev.cspinspector.application.scan.ScanResult
import dev.cspinspector.ide.scan.CspScanRunner
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.concurrent.CancellationException

class CspScanFailureTest : HeavyPlatformTestCase() {
    fun testReportsIncludeSafeLocalizedReasonsForFailedFiles() {
        val secret = "/private/path nonce-private 'private-policy'"
        val unavailable = object : LightVirtualFile("missing.html") {
            override fun isValid() = false
        }
        val plainText = LightVirtualFile("plain.html", PlainTextFileType.INSTANCE, secret)
        val unexpected = object : LightVirtualFile("error.html") {
            override fun isValid(): Boolean = throw IllegalArgumentException(secret)
        }
        val base = Path.of(requireNotNull(project.basePath))
        Files.createDirectories(base)
        for ((language, expected) in listOf(
            DiagnosticLanguage.ENGLISH to listOf("The file is no longer available", "no CSP analyzer", "An unexpected error"),
            DiagnosticLanguage.JAPANESE to listOf("ファイルを取得できなくなりました", "CSP検査が対応していません", "予期しないエラー")
        )) {
            val failures = listOf(unavailable, plainText, unexpected).map {
                CspScanRunner.scanFile(project, it, it.name, language)
            }
            assertTrue(failures.all { it.status == ScanFileStatus.FAILED && it.findings.isEmpty() })
            failures.zip(expected).forEach { (file, prefix) ->
                assertTrue(file.error.orEmpty(), file.error.orEmpty().contains(prefix))
            }
            val scan = ScanResult(".", setOf("html"), "test", language, Instant.EPOCH, failures)
            for (format in ScanReportFormat.entries) {
                val report = base.resolve("scan-${language.name}.${format.extension}")
                CspScanReport.save(report, scan, format)
                val text = Files.readString(report)
                assertTrue(expected.all(text::contains))
                for (value in listOf("/private/path", "nonce-private", "private-policy")) {
                    assertFalse(text.contains(value))
                }
            }
        }
    }

    fun testCancellationDoesNotProduceAFailedFile() {
        for (cancellation in listOf(ProcessCanceledException(), CancellationException("Canceled"))) {
            val canceled = object : LightVirtualFile("canceled.html") {
                override fun isValid(): Boolean = throw cancellation
            }
            assertSame(cancellation, org.junit.Assert.assertThrows(CancellationException::class.java) {
                CspScanRunner.scanFile(project, canceled, "canceled.html", DiagnosticLanguage.ENGLISH)
            })
        }
    }
}
