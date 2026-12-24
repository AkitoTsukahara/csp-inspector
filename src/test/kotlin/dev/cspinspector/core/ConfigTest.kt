package dev.cspinspector.core

import org.junit.Assert.*
import org.junit.Test

class ConfigTest {
    @Test fun validConfigAndExclusions() {
        val config = InspectorConfig.parse("""{"origin":"https://example.test","policy":"default-src 'self'","exclude":["generated/**"],"reportUnknown":true}""")
        assertEquals("example.test", config.origin!!.host)
        assertTrue(config.isExcluded("generated/a.html"))
        assertTrue(config.isExcluded("vendor/a.html"))
        assertTrue(config.isExcluded("sub/node_modules/x/a.html"))
        assertFalse(config.isExcluded("src/index.html"))
        assertTrue(config.reportUnknown)
        assertFalse(config.baseline)
    }
    @Test fun baselineHasNoAssumedOrigin() {
        val config = InspectorConfig.baseline()
        assertTrue(config.baseline)
        assertNull(config.origin)
        assertFalse(config.reportUnknown)
    }
    @Test fun strictJsonAndRequiredPolicy() {
        for (input in listOf("{}", "{policy:'test'}", """{"policy":"script-src 'none'"} {}""", """{"policy":123}""")) {
            assertThrows(Exception::class.java) { InspectorConfig.parse(input) }
        }
    }
    @Test fun rejectsPathAndCredentialsInOrigin() {
        for (origin in listOf("https://user@example.test", "https://example.test/path", "file:///tmp/", "https://example.test?q=a")) {
            assertThrows(Exception::class.java) {
                InspectorConfig.parse("""{"origin":"$origin","policy":"default-src 'self'"}""")
            }
        }
    }
    @Test fun validatesOptionalFields() {
        assertThrows(Exception::class.java) { InspectorConfig.parse("""{"policy":"script-src 'self'","reportUnknown":"true"}""") }
        assertThrows(Exception::class.java) { InspectorConfig.parse("""{"policy":"script-src 'self'","exclude":[1]}""") }
    }
}
