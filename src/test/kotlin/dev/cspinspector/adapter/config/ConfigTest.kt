package dev.cspinspector.adapter.config

import dev.cspinspector.application.config.InspectorConfig
import org.junit.Assert.*
import org.junit.Test

class ConfigTest {
    @Test fun validConfigAndExclusions() {
        val config = GsonConfigParser.parse("""{"origin":"https://example.test","policy":"default-src 'self'","exclude":["generated/**"],"reportUnknown":true}""")
        assertEquals("example.test", config.origin!!.host)
        assertTrue(config.isExcluded("generated/a.html"))
        assertTrue(config.isExcluded("vendor/a.html"))
        assertTrue(config.isExcluded("sub/node_modules/x/a.html"))
        assertFalse(config.isExcluded("src/index.html"))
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
