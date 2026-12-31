package dev.cspinspector.architecture

import java.nio.file.Files
import java.nio.file.Path
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class PluginRegistrationContractTest {
    private val resources = Path.of("src/main/resources")
    private val descriptors = resources.resolve("META-INF")

    @Test fun pluginLogosHaveTheExpectedCanvasForBothThemes() {
        for (name in listOf("pluginIcon.svg", "pluginIcon_dark.svg")) {
            val icon = readDescriptor(name)
            assertEquals("svg", icon.tagName)
            assertEquals("40", icon.getAttribute("width"))
            assertEquals("40", icon.getAttribute("height"))
            assertEquals("0 0 40 40", icon.getAttribute("viewBox"))
        }
    }

    @Test fun pluginAndEntryPointIdsStayStable() {
        val plugin = readDescriptor("plugin.xml")
        assertEquals("dev.cspinspector", plugin.elements("id").single().textContent)
        val actions = plugin.elements("action").associateBy { it.getAttribute("id") }
        val scanAction = actions.getValue("dev.cspinspector.ScanAndReport")
        assertEquals(setOf("ToolsMenu", "ProjectViewPopupMenu"),
            scanAction.elements("add-to-group").map { it.getAttribute("group-id") }.toSet())
        assertEquals("ToolsMenu", actions.getValue("dev.cspinspector.LastScanResult")
            .elements("add-to-group").single().getAttribute("group-id"))
        assertEquals("dev.cspinspector.preferences", plugin.elements("applicationConfigurable").single().getAttribute("id"))
        assertEquals("sourceAnalyzer", plugin.elements("extensionPoint").single().getAttribute("name"))
        assertTrue(plugin.elements("version").isEmpty())
        assertTrue(plugin.elements("idea-version").isEmpty())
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

    private fun readDescriptor(name: String): Element = DocumentBuilderFactory.newInstance().apply {
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
    }.newDocumentBuilder().parse(descriptors.resolve(name).toFile()).documentElement

    private fun Element.elements(tag: String): List<Element> {
        val items = getElementsByTagName(tag)
        return List(items.length) { index -> items.item(index) as Element }
    }
}
