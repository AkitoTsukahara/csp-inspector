package dev.cspinspector.adapter.config

import dev.cspinspector.application.config.ConfigProblem
import dev.cspinspector.application.config.InspectorConfig
import java.nio.file.Path
import org.junit.Assert.*
import org.junit.Test

class ConfigTest {
    @Test fun validConfigAndExclusions() {
        val config = GsonConfigParser.parse("""{"origin":"https://example.test","policy":"default-src 'self'","exclude":["generated/**"],"reportUnknown":true}""")
        assertEquals("example.test", config.origin!!.host)
        assertTrue(config.isExcluded(Path.of("generated/a.html")))
        assertFalse(config.isExcluded(Path.of("src/index.html")))
        assertTrue(InspectorConfig.isDefaultExcluded(Path.of("vendor/a.html")))
        assertTrue(InspectorConfig.isDefaultExcluded(Path.of("sub/node_modules/x/a.html")))
        assertFalse(config.includesDefaultExcluded(Path.of("vendor/a.html")))
        assertTrue(config.reportUnknown)
        assertFalse(config.adoption)
    }
    @Test fun baselineHasNoAssumedOrigin() {
        val config = InspectorConfig.adoption()
        assertTrue(config.adoption)
        assertNull(config.origin)
        assertFalse(config.reportUnknown)
    }
    @Test fun strictJsonAndRequiredPolicy() {
        for (input in listOf("{}", "{policy:'test'}", """{"policy":"script-src 'none'"} {}""", """{"policy":123}""")) {
            assertThrows(Exception::class.java) { GsonConfigParser.parse(input) }
        }
    }
    @Test fun rejectsPathAndCredentialsInOrigin() {
        for (origin in listOf("https://user@example.test", "https://example.test/path", "file:///tmp/", "https://example.test?q=a")) {
            assertThrows(Exception::class.java) {
                GsonConfigParser.parse("""{"origin":"$origin","policy":"default-src 'self'"}""")
            }
        }
    }
    @Test fun validatesOptionalFields() {
        assertThrows(Exception::class.java) { GsonConfigParser.parse("""{"policy":"script-src 'self'","reportUnknown":"true"}""") }
        assertThrows(Exception::class.java) { GsonConfigParser.parse("""{"policy":"script-src 'self'","exclude":[1]}""") }
    }
    @Test fun validatesDefaultExclusionExceptionsWithRedactedDiagnostics() {
        val prefix = """{"policy":"script-src 'self'","includeDefaultExcluded":"""
        for ((value, problem) in listOf(
            "true" to ConfigProblem.EXCLUDE_ARRAY,
            "[123]" to ConfigProblem.EXCLUDE_STRING,
            "[\"[private\"]" to ConfigProblem.INVALID_GLOB
        )) {
            val error = assertThrows(ConfigValidationException::class.java) { GsonConfigParser.parse("$prefix$value}") }
            assertEquals("includeDefaultExcluded", error.field)
            assertEquals(problem, error.problem)
            assertFalse(error.message.orEmpty().contains("private"))
        }
        val nested = assertThrows(ConfigValidationException::class.java) {
            GsonConfigParser.parse("$prefix[]}", isProjectRoot = false)
        }
        assertEquals(ConfigProblem.PROJECT_ROOT_ONLY, nested.problem)
        assertEquals("includeDefaultExcluded", nested.field)
    }

    @Test fun rejectsDuplicateFieldsInsteadOfUsingLastValue() {
        for (input in listOf(
            """{"policy":"script-src 'none'","policy":"script-src 'unsafe-inline'"}""",
            """{"policy":"script-src 'none'","reportUnknown":false,"reportUnknown":true}"""
        )) {
            val error = assertThrows(ConfigValidationException::class.java) { GsonConfigParser.parse(input) }
            assertTrue(error.message!!.startsWith("Duplicate configuration field:"))
        }
    }

    @Test fun rejectsUnknownFieldsInsteadOfSilentlyIgnoringTypos() {
        val error = assertThrows(ConfigValidationException::class.java) {
            GsonConfigParser.parse("""{"policy":"script-src 'none'","reportUnkown":true}""")
        }
        assertTrue(error.message!!.startsWith("Unknown configuration field"))
    }

    @Test fun diagnosticDoesNotEchoConfigurationValues() {
        val origin = assertThrows(ConfigValidationException::class.java) {
            GsonConfigParser.parse("""{"policy":"script-src 'none'","origin":"https://private-user:secret@example.test"}""")
        }
        assertEquals("origin must be an HTTP(S) origin without a path", origin.message)
        val policy = assertThrows(ConfigValidationException::class.java) {
            GsonConfigParser.parse("""{"policy":"script-src 'nonce-secret', default-src 'none'"}""")
        }
        assertEquals("policy must be a non-empty single CSP header value", policy.message)
        val glob = assertThrows(ConfigValidationException::class.java) {
            GsonConfigParser.parse("""{"policy":"script-src 'none'","exclude":["[secret"]}""")
        }
        assertEquals("exclude contains an invalid glob pattern", glob.message)
    }

    @Test fun validatesAcceptanceEntriesAndKeepsReviewNotesOutOfDiagnostics() {
        val entry = """{"path":"pages/sample.html","rule":"CSP002","line":2,"column":9,"sourceSha256":"${"a".repeat(64)}","reason":"private review"}"""
        fun parse(value: String) = GsonConfigParser.parse("""{"policy":"script-src 'none'","acceptedFindings":$value}""")
        val accepted = parse("[$entry]").acceptedFindings.getValue(Path.of("pages/sample.html")).single()
        assertEquals("CSP002", accepted.rule.id)
        assertEquals(2, accepted.line)
        assertEquals(9, accepted.column)

        for (value in listOf(
            "null",
            "[$entry,$entry]",
            "[${entry.replace("pages/sample.html", "../sample.html")}]",
            "[${entry.replace("pages/sample.html", "/sample.html")}]",
            "[${entry.replace("CSP002", "CSP999")}]",
            "[${entry.replace(""""line":2""", """"line":0""")}]",
            "[${entry.replace(""""line":2""", """"line":2.5""")}]",
            "[${entry.replace(""""column":9""", """"column":9,"column":10""")}]",
            "[${entry.replace("a".repeat(64), "A".repeat(64))}]",
            "[${entry.replace("private review", " ")}]",
            "[${entry.substringBefore(",\"reason\"")}}]"
        )) {
            val error = assertThrows(ConfigValidationException::class.java) { parse(value) }
            assertEquals(ConfigProblem.INVALID_ACCEPTANCE, error.problem)
            assertEquals("acceptedFindings", error.field)
            assertFalse(error.message.orEmpty().contains("private review"))
        }
    }

    @Test fun malformedJsonAndTrailingContentHaveSafeDiagnostics() {
        for (input in listOf(
            """{"policy":"script-src 'none'",}""",
            """{"policy":"script-src 'none'"} {}""",
            """{"policy":"script-src 'none'","exclude":[}""",
            "null", "[]", ""
        )) {
            val error = assertThrows(ConfigValidationException::class.java) { GsonConfigParser.parse(input) }
            assertTrue(error.message!!.startsWith("Expected a single"))
        }
    }
}
