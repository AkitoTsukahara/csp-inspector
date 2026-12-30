package dev.cspinspector.adapter.i18n

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Properties

class MessageCatalogTest {
    @Test fun localesDeclareTheSameMessagesAndArguments() {
        val english = properties("CspInspector")
        val japanese = properties("CspInspector_ja")
        assertEquals(english.stringPropertyNames(), japanese.stringPropertyNames())
        val argument = Regex("\\{[0-9]+\\}")
        for (key in english.stringPropertyNames()) {
            val expected = argument.findAll(english.getProperty(key)).map { it.value }.toSet()
            val translated = argument.findAll(japanese.getProperty(key)).map { it.value }.toSet()
            assertEquals(key, expected, translated)
        }
    }

    private fun properties(name: String): Properties = Properties().apply {
        val resource = requireNotNull(this@MessageCatalogTest.javaClass.getResourceAsStream("/messages/$name.properties"))
        resource.reader(Charsets.UTF_8).use { load(it) }
    }
}
