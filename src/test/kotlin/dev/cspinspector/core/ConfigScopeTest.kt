package dev.cspinspector.core

import dev.cspinspector.application.config.CONFIG_FILENAME
import dev.cspinspector.application.config.InspectorConfig
import dev.cspinspector.adapter.config.ConfigValidationException
import dev.cspinspector.adapter.config.GsonConfigParser
import dev.cspinspector.application.config.ConfigScope
import dev.cspinspector.domain.evaluation.InlineResource
import dev.cspinspector.domain.evaluation.PolicyEvaluator
import dev.cspinspector.domain.evaluation.ResourceKind
import dev.cspinspector.domain.evaluation.Verdict
import java.nio.file.Path
import org.junit.Assert.*
import org.junit.Test

class ConfigScopeTest {
    private val root = Path.of("csp-test-project").toAbsolutePath().normalize()
    private val examples = root.resolve("examples")
    private val index = examples.resolve("index.html")
    private val rootConfig = root.resolve(CONFIG_FILENAME)
    private val nestedConfig = examples.resolve(CONFIG_FILENAME)

    @Test fun nestedConfigWorksWhenParentProjectIsOpen() {
        val scope = ConfigScope.create(root, index)!!
        val selected = scope.findNearest { path -> if (path == nestedConfig) "nested" else null }!!
        assertEquals("nested", selected.config)
        assertEquals(examples, selected.directory)
        assertEquals(Path.of("index.html"), scope.relativeToConfiguration(selected.directory))
    }

    @Test fun nestedConfigWinsWithoutMergingParentPolicy() {
        val scope = ConfigScope.create(root, index)!!
        val configs = mapOf(rootConfig to "root", nestedConfig to "nested")
        assertEquals("nested", scope.findNearest(configs::get)!!.config)
    }

    @Test fun rootConfigAppliesWhenNoNearerConfigExists() {
        val scope = ConfigScope.create(root, examples.resolve("src").resolve("index.html"))!!
        val configs = mapOf(rootConfig to "root")
        val location = scope.findNearest(configs::get)!!
        assertEquals(root, location.directory)
        assertEquals("root", location.config)
        assertEquals(Path.of("examples", "src", "index.html"), scope.relativeToConfiguration(location.directory))
    }

    @Test fun siblingConfigDoesNotLeakAndSearchStopsAtRoot() {
        val scope = ConfigScope.create(root, root.resolve("other").resolve("index.html"))!!
        val lookedUp = mutableListOf<Path>()
        val configs = mapOf(nestedConfig to "nested", root.parent.resolve(CONFIG_FILENAME) to "outside")
        val located = scope.findNearest { path -> lookedUp.add(path); configs[path] }
        assertNull(located)
        assertEquals(listOf(root.resolve("other").resolve(CONFIG_FILENAME), rootConfig), lookedUp)
    }

    @Test fun outsidePathsAndStringPrefixSiblingsAreRejected() {
        assertNull(ConfigScope.create(root, root.resolve("..").resolve("outside").resolve("index.html")))
        assertNull(ConfigScope.create(root, root.resolveSibling("csp-test-project-other").resolve("index.html")))
        assertNull(ConfigScope.create(root, Path.of("index.html")))
        assertNull(ConfigScope.create(root, root))
    }

    @Test fun invalidNearestConfigRemainsSelectedForErrorReporting() {
        val scope = ConfigScope.create(root, index)!!
        val configs = mapOf(rootConfig to """{"policy":"script-src 'none'"}""", nestedConfig to "invalid json")
        val located = scope.findNearest(configs::get)!!
        assertEquals(examples, located.directory)
        assertThrows(ConfigValidationException::class.java) { GsonConfigParser.parse(located.config) }
    }

    @Test fun excludedPathsAreRelativeToChosenConfigAndDefaultsAreGlobal() {
        val source = examples.resolve("generated").resolve("index.html")
        val scope = ConfigScope.create(root, source)!!
        val config = GsonConfigParser.parse("""{"policy":"script-src 'none'","exclude":["generated/**"]}""")
        assertTrue(config.isExcluded(scope.relativeToConfiguration(examples).toString()))
        assertFalse(config.isExcluded(scope.relativeToConfiguration(root).toString()))
        for (folder in listOf("vendor", "node_modules", "dist")) {
            val path = Path.of(folder, "pkg", "examples", "index.html")
            assertTrue(InspectorConfig.isDefaultExcluded(path))
            assertTrue(InspectorConfig.isDefaultExcluded(Path.of("app").resolve(path)))
        }
        assertFalse(InspectorConfig.isDefaultExcluded(Path.of("app", "src", "index.html")))
    }

    @Test fun sampleConfigHasSameVerdictWhenEitherProjectRootIsOpen() {
        val configs = mapOf(nestedConfig to """{"policy":"default-src 'self'; script-src 'self'; style-src 'self'"}""")
        val script = InlineResource(ResourceKind.SCRIPT_ELEMENT, text = "console.log('inline')")
        for (project in listOf(root, examples)) {
            val location = ConfigScope.create(project, index)!!.findNearest(configs::get)!!
            val config = GsonConfigParser.parse(location.config)
            val decision = PolicyEvaluator(config.policy, config.origin).evaluateInline(script)
            assertEquals(Verdict.BLOCKED, decision.verdict)
            assertFalse(config.adoption)
        }
    }
}
