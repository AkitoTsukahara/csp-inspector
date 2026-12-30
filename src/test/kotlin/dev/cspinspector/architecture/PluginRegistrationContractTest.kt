package dev.cspinspector.architecture

import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element

class PluginRegistrationContractTest {
    private val resources = Path.of("src/main/resources")

    @Test fun pluginAndEntryPointIdsStayStable() {
        val plugin = readDescriptor("plugin.xml")
        assertEquals("dev.cspinspector", plugin.elements("id").single().textContent)
        assertEquals("dev.cspinspector.ScanAndReport", plugin.elements("action").single().getAttribute("id"))
        assertEquals("dev.cspinspector.preferences", plugin.elements("applicationConfigurable").single().getAttribute("id"))
        assertEquals("sourceAnalyzer", plugin.elements("extensionPoint").single().getAttribute("name"))
        val metadata = Properties().apply {
            requireNotNull(javaClass.getResourceAsStream("/dev/cspinspector/build.properties")).use { load(it) }
        }
        val range = plugin.elements("idea-version").single()
        assertEquals(metadata.getProperty("version"), plugin.elements("version").single().textContent)
        assertEquals(metadata.getProperty("sinceBuild"), range.getAttribute("since-build"))
        assertEquals(metadata.getProperty("untilBuild"), range.getAttribute("until-build"))
    }

    @Test fun inspectionAndLanguageRegistrationsStayCompatible() {
        val plugin = readDescriptor("plugin.xml")
        val dependencies = plugin.elements("depends")
        assertEquals(
            setOf("com.intellij.modules.platform", "com.intellij.modules.lang", "com.intellij.modules.xml"),
            dependencies.filterNot { it.getAttribute("optional") == "true" }.map { it.textContent }.toSet()
        )
        val optional = dependencies.filter { it.getAttribute("optional") == "true" }
            .associate { it.textContent to it.getAttribute("config-file") }
        assertEquals(
            mapOf("com.intellij.modules.json" to "csp-json.xml", "JavaScript" to "csp-javascript.xml",
                "com.jetbrains.php.blade" to "csp-blade.xml"),
            optional
        )
        val registrations = listOf(plugin) + optional.values.map(::readDescriptor)
        val inspections = registrations.flatMap { it.elements("localInspection") }
            .associate { it.getAttribute("shortName") to it.getAttribute("language") }
        assertEquals(mapOf("CspHtml" to "HTML", "CspJavaScript" to "JavaScript", "CspPolicy" to "JSON"), inspections)
        assertEquals(
            setOf("HTML", "JavaScript", "Blade"),
            registrations.flatMap { it.elements("sourceAnalyzer") }.map { it.getAttribute("language") }.toSet()
        )
        for (shortName in inspections.keys) {
            val description = resources.resolve("inspectionDescriptions/$shortName.html")
            check(Files.isRegularFile(description)) { "Missing inspection description for $shortName" }
        }
    }

    private fun readDescriptor(name: String): Element {
        val builder = DocumentBuilderFactory.newInstance().apply {
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }.newDocumentBuilder()
        return requireNotNull(javaClass.getResourceAsStream("/META-INF/$name")).use { builder.parse(it).documentElement }
    }

    private fun Element.elements(tag: String): List<Element> {
        val items = getElementsByTagName(tag)
        return List(items.length) { index -> items.item(index) as Element }
    }
}
