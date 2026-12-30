package dev.cspinspector.ide

import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.ActionUiKind
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.components.service
import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.util.Computable
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.newvfs.events.VFileContentChangeEvent
import com.intellij.openapi.vfs.newvfs.events.VFileDeleteEvent
import com.intellij.openapi.vfs.newvfs.events.VFileMoveEvent
import com.intellij.openapi.vfs.newvfs.events.VFilePropertyChangeEvent
import com.intellij.testFramework.HeavyPlatformTestCase
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.fixtures.IdeaTestFixtureFactory
import dev.cspinspector.adapter.report.CspScanReport
import dev.cspinspector.adapter.report.ScanReportFormat
import dev.cspinspector.adapter.report.json.CspPreviousReportReader
import dev.cspinspector.application.config.CONFIG_FILENAME
import dev.cspinspector.application.i18n.DiagnosticLanguage
import dev.cspinspector.application.scan.ScanFileStatus
import dev.cspinspector.application.finding.FindingKind
import dev.cspinspector.application.scan.ScanResult
import dev.cspinspector.domain.evaluation.UnknownReason
import dev.cspinspector.ide.config.CspConfigRepository
import dev.cspinspector.ide.config.CspFileCheck
import dev.cspinspector.ide.config.affectsCspConfiguration
import dev.cspinspector.ide.extract.CspSourceAnalysis
import dev.cspinspector.ide.inspection.CspHtmlInspection
import dev.cspinspector.ide.scan.CspScanAction
import dev.cspinspector.ide.scan.CspScanRunner
import dev.cspinspector.ide.scan.isScanTarget
import dev.cspinspector.ide.scan.ScanOptions
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Callable

class CspScanScopeTest : HeavyPlatformTestCase() {
    fun testBundledExampleHasEightFindings() {
        val base = Path.of(requireNotNull(project.basePath))
        val examples = Path.of("examples")
        Files.createDirectories(base)
        Files.copy(examples.resolve(CONFIG_FILENAME), base.resolve(CONFIG_FILENAME))
        Files.copy(examples.resolve("index.html"), base.resolve("index.html"))
        val root = requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base))
        PsiTestUtil.addContentRoot(module, root)
        val file = runScan(root, ScanOptions(root, setOf("html"), emptyList())).files.single()
        assertEquals(listOf("CSP007", "CSP001", "CSP009", "CSP002", "CSP008", "CSP003", "CSP011", "CSP013"),
            file.findings.map { it.rule })
        assertEquals(listOf(7, 8, 9, 14, 15, 16, 17, 18), file.findings.map { it.line })
        assertTrue(file.findings.all { it.kind == FindingKind.BLOCKED })
    }

    fun testHtmlRulesAcrossBlockedAllowedAndUnknown() {
        val base = Path.of(requireNotNull(project.basePath))
        val cases = listOf(
            Triple("CSP001", "<script>run()</script>", "<script>{{ body }}</script>"),
            Triple("CSP002", "<button onclick=\"run()\">Run</button>", "<button onclick=\"{{ handler }}\">Run</button>"),
            Triple("CSP003", "<a href=\"javascript:void(0)\">Run</a>", "<a href=\"javascript:{{ target }}\">Run</a>"),
            Triple("CSP007", "<style>body { color: red; }</style>", "<style>{{ styles }}</style>"),
            Triple("CSP008", "<p style=\"color:red\">Text</p>", "<p style=\"{{ style }}\">Text</p>"),
            Triple("CSP009", "<script src=\"https://example.test/app.js\"></script>", "<script src=\"/app.js\"></script>"),
            Triple("CSP010", "<link rel=\"stylesheet\" href=\"https://example.test/app.css\">",
                "<link rel=\"stylesheet\" href=\"/app.css\">"),
            Triple("CSP011", "<img src=\"https://example.test/image.png\" alt=\"\">", "<img src=\"/image.png\" alt=\"\">"),
            Triple("CSP013", "<iframe src=\"https://example.test/frame\"></iframe>", "<iframe src=\"/frame\"></iframe>")
        )
        put(base, "blocked/$CONFIG_FILENAME", """{"policy":"default-src 'none'","reportUnknown":true}""")
        put(base, "allowed/$CONFIG_FILENAME", """{"policy":"default-src 'unsafe-inline' https:","reportUnknown":true}""")
        put(base, "unknown/$CONFIG_FILENAME", """{"policy":"default-src 'self'","reportUnknown":true}""")
        for ((rule, literal, runtime) in cases) {
            put(base, "blocked/$rule.html", literal)
            put(base, "allowed/$rule.html", literal)
            put(base, "unknown/$rule.html", runtime)
        }
        val root = requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base))
        PsiTestUtil.addContentRoot(module, root)
        val files = runScan(root, ScanOptions(root, setOf("html"), emptyList())).files.associateBy { it.path }
        for ((rule) in cases) {
            val blocked = files.getValue("blocked/$rule.html").findings.single()
            assertEquals(rule, blocked.rule)
            assertEquals(FindingKind.BLOCKED, blocked.kind)
            assertTrue(files.getValue("allowed/$rule.html").findings.isEmpty())
            val unknown = files.getValue("unknown/$rule.html").findings.single()
            assertEquals(rule, unknown.rule)
            assertEquals(FindingKind.UNKNOWN, unknown.kind)
        }
    }

    fun testUnknownGuidanceAcrossReportsAndHiddenCountsInBothLanguages() {
        val base = Path.of(requireNotNull(project.basePath))
        val source = """
            <script src="./private.js?token=example"></script>
            <img src="{{ privateImage }}">
        """.trimIndent()
        put(base, CONFIG_FILENAME, """{"policy":"default-src 'self'"}""")
        put(base, "hidden.html", source)
        put(base, "visible/$CONFIG_FILENAME", """{"policy":"default-src 'self'","reportUnknown":true}""")
        put(base, "visible/index.html", source)
        val root = requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base))
        root.refresh(false, true)
        PsiTestUtil.addContentRoot(module, root)
        val options = ScanOptions(root, setOf("html"), emptyList())
        for (language in DiagnosticLanguage.entries) {
            val result = runScan(root, options, language)
            assertEquals(4, result.unknown)
            assertEquals(2, result.hiddenUnknown)
            assertEquals(mapOf(UnknownReason.MISSING_ORIGIN to 1, UnknownReason.DYNAMIC_URL to 1), result.hiddenUnknownReasons)
            val hidden = result.files.single { it.path == "hidden.html" }
            assertTrue(hidden.findings.isEmpty())
            assertEquals(result.hiddenUnknownReasons, hidden.hiddenUnknownReasons)
            val visible = result.files.single { it.path == "visible/index.html" }
            assertEquals(listOf(FindingKind.UNKNOWN, FindingKind.UNKNOWN), visible.findings.map { it.kind })
            val originGuidance = (if (language == DiagnosticLanguage.JAPANESE) "origin に指定" else "set origin in csp-inspector.json")
            val dynamicGuidance = (if (language == DiagnosticLanguage.JAPANESE) "ネットワークパネル" else "Network panel")
            assertTrue(visible.findings[0].message.contains(originGuidance))
            assertTrue(visible.findings[1].message.contains(dynamicGuidance))
            for (format in ScanReportFormat.entries) {
                val report = base.resolve("unknown-${language.name}.${format.extension}")
                CspScanReport.save(report, result, format)
                val text = Files.readString(report)
                assertTrue(text.contains(originGuidance))
                assertTrue(text.contains(dynamicGuidance))
                assertFalse(text.contains("private.js"))
                assertFalse(text.contains("privateImage"))
                assertFalse(text.contains("token=example"))
                if (format != ScanReportFormat.HTML) assertTrue(text.contains("missing_origin"))
                Files.delete(report)
            }
        }
    }

    fun testMixedSourcesUseNearestPoliciesAndProduceReportsWithoutSourceData() {
        val base = Path.of(requireNotNull(project.basePath))
        put(base, CONFIG_FILENAME, """{"origin":"https://fixture-origin.example","policy":"default-src 'none'","reportUnknown":true,"exclude":["skip.ts"]}""")
        put(base, "index.html", """<button onclick="test()">Action</button><script nonce="fixture-nonce" src="https://fixture-resource.example/script.js"></script>""")
        put(base, "scripts/main.js", """eval("example-literal"); new Function("return 1"); setTimeout("void 0", 1);
            fetch("https://fixture-blocked.example/private-path?token=private-fetch-query");""".trimIndent())
        put(base, "scripts/main.ts", """function run(source: string) { eval(source); fetch(source); } setInterval("void 0", 2);""")
        put(base, "allowed/$CONFIG_FILENAME", """{"policy":"script-src 'unsafe-eval'; connect-src https://fixture-allowed.example; default-src 'none'"}""")
        put(base, "allowed/main.ts", """eval("void 0"); fetch("https://fixture-allowed.example/data");""")
        put(base, "skip.ts", """eval("void 0");""")
        val root = requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base))
        root.refresh(false, true)
        PsiTestUtil.addContentRoot(module, root)

        val expectedExtensions = buildSet {
            addAll(listOf("html", "htm", "js", "ts", "mjs", "cjs", "jsx", "tsx"))
            if (java.lang.Boolean.getBoolean("csp.fixture.blade")) add("blade.php")
        }
        assertEquals(expectedExtensions, CspSourceAnalysis.scanExtensions())
        val result = runScan(root, ScanOptions(root, CspSourceAnalysis.scanExtensions(), emptyList()))
        assertEquals(5, result.files.size)
        assertEquals(4, result.inspected)
        assertEquals(1, result.excluded)
        assertEquals(0, result.failed)
        assertEquals(9, result.findings)
        assertEquals(1, result.unknown)
        val fetches = result.files.flatMap { it.findings }.filter { it.rule == "CSP014" }
        assertEquals(listOf(FindingKind.BLOCKED, FindingKind.UNKNOWN), fetches.map { it.kind })
        val typescript = result.files.single { it.path == "scripts/main.ts" }
        assertEquals(listOf(FindingKind.BLOCKED, FindingKind.UNKNOWN, FindingKind.BLOCKED), typescript.findings.map { it.kind })
        assertTrue(typescript.findings.all { it.line == 1 && it.directive == "default-src" })
        val allowed = result.files.single { it.path == "allowed/main.ts" }
        assertEquals("allowed/$CONFIG_FILENAME", allowed.configuration)
        assertTrue(allowed.findings.isEmpty())

        val report = base.resolve("report.html")
        CspScanReport.save(report, result)
        val markup = Files.readString(report)
        assertTrue(markup.contains("<h3>scripts/main.js</h3>"))
        assertTrue(markup.contains("<h3>scripts/main.ts</h3>"))
        assertTrue(markup.contains("<td>CSP004</td>"))
        assertTrue(markup.contains("<td>CSP014</td>"))
        assertTrue(markup.contains("<td>default-src</td>"))
        assertFalse(markup.contains("example-literal"))
        assertFalse(markup.contains(base.toString()))
        assertFalse(markup.contains("private-fetch-query"))
        assertFalse(markup.contains("fixture-blocked.example"))
        for (format in listOf(ScanReportFormat.JSON, ScanReportFormat.SARIF)) {
            val output = base.resolve("report.${format.extension}")
            CspScanReport.save(output, result, format)
            val exported = Files.readString(output)
            assertTrue(exported.contains("scripts/main.ts"))
            assertTrue(exported.contains("CSP009"))
            assertTrue(exported.contains("CSP014"))
            assertTrue(exported.contains("default-src"))
            for (privateValue in listOf(base.toString(), "fixture-origin.example", "fixture-resource.example",
                "fixture-nonce", "example-literal", "test()", "'none'", "fixture-blocked.example", "private-fetch-query",
                "private-path")) {
                assertFalse("Found private value in ${format.name}", exported.contains(privateValue))
            }
        }
    }

    fun testModuleAndJsxFilesAppearInEveryReportFormat() {
        val base = Path.of(requireNotNull(project.basePath))
        val sourceFiles = listOf("script.cjs", "script.mjs", "view.jsx", "view.tsx")
        put(base, CONFIG_FILENAME, """{"policy":"script-src 'none'"}""")
        for (name in sourceFiles) {
            val call = """eval("fixture-source");"""
            val code = if (name.endsWith("x")) "const view = <span>{${call.removeSuffix(";")}}</span>;" else call
            put(base, name, code)
        }
        put(base, "ignored.txt", """eval("fixture-source");""")
        val root = requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base))
        root.refresh(false, true)
        PsiTestUtil.addContentRoot(module, root)

        val result = runScan(root, ScanOptions(root, CspSourceAnalysis.scanExtensions(), emptyList()))
        assertEquals(sourceFiles, result.files.map { it.path })
        assertTrue(result.files.all { file ->
            val finding = file.findings.single()
            finding.rule == "CSP004" && finding.kind == FindingKind.BLOCKED && finding.line == 1
        })
        for (format in ScanReportFormat.entries) {
            val output = base.resolve("report.${format.extension}")
            CspScanReport.save(output, result, format)
            val text = Files.readString(output)
            assertTrue(sourceFiles.all(text::contains))
            assertTrue("CSP004" in text)
            assertFalse("fixture-source" in text)
        }
    }

    fun testSavedConfigChangesAreUsedByTheNextScan() {
        val base = Path.of(requireNotNull(project.basePath))
        put(base, CONFIG_FILENAME, """{"policy":"default-src 'none'"}""")
        put(base, "source/$CONFIG_FILENAME", """{"policy":"script-src-attr 'unsafe-inline'"}""")
        put(base, "source/index.html", """<button onclick="test()">Action</button>""")
        val root = requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base))
        root.refresh(false, true)
        PsiTestUtil.addContentRoot(module, root)
        val file = requireNotNull(root.findFileByRelativePath("source/index.html"))
        val childConfig = requireNotNull(root.findFileByRelativePath("source/$CONFIG_FILENAME"))
        val options = ScanOptions(file, setOf("html"), emptyList())

        val allowed = runScan(root, options).files.single()
        assertEquals("source/$CONFIG_FILENAME", allowed.configuration)
        assertTrue(allowed.findings.isEmpty())

        WriteAction.run<Exception> { VfsUtil.saveText(childConfig, """{"policy":false}""") }
        val invalid = runScan(root, options).files.single()
        assertEquals(ScanFileStatus.INVALID_CONFIG, invalid.status)
        assertEquals("source/$CONFIG_FILENAME", invalid.configuration)
        assertEquals("CSP Inspector: invalid $CONFIG_FILENAME; policy must be a string", invalid.error)
        assertTrue(invalid.findings.isEmpty())

        WriteAction.run<Exception> { childConfig.rename(this, "renamed.json") }
        val inherited = runScan(root, options).files.single()
        assertEquals(CONFIG_FILENAME, inherited.configuration)
        assertEquals("CSP002", inherited.findings.single().rule)
    }

    fun testParsedConfigReuseRespectsMoveDeletionAndReplacement() {
        val base = Path.of(requireNotNull(project.basePath))
        val allowing = """{"policy":"script-src-attr 'unsafe-inline'"}"""
        val blocking = """{"policy":"default-src 'none'"}"""
        val html = """<button onclick="test()">Action</button>"""
        put(base, CONFIG_FILENAME, blocking)
        put(base, "first/$CONFIG_FILENAME", allowing)
        put(base, "first/a.html", html)
        put(base, "second/b.html", html)
        val root = requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base))
        root.refresh(false, true)
        PsiTestUtil.addContentRoot(module, root)
        val repository = project.service<CspConfigRepository>()
        val config = requireNotNull(root.findFileByRelativePath("first/$CONFIG_FILENAME"))
        ReadAction.run<RuntimeException> {
            val source = requireNotNull(root.findFileByRelativePath("first/a.html"))
            assertSame((repository.prepare(source) as CspFileCheck.Ready).config,
                (repository.prepare(source) as CspFileCheck.Ready).config)
        }

        fun check(firstFindings: Int, secondFindings: Int) {
            val files = runScan(root, ScanOptions(root, setOf("html"), emptyList())).files.associateBy { it.path }
            assertEquals(firstFindings, files.getValue("first/a.html").findings.size)
            assertEquals(secondFindings, files.getValue("second/b.html").findings.size)
        }

        check(0, 1)
        val second = requireNotNull(root.findChild("second"))
        WriteAction.run<Exception> { config.move(this, second) }
        check(1, 0)
        WriteAction.run<Exception> { config.delete(this) }
        check(1, 1)
        WriteAction.run<Exception> { VfsUtil.saveText(second.createChildData(this, CONFIG_FILENAME), allowing) }
        check(1, 0)
    }

    fun testRefreshEventsRecognizeConfigurationsEnteringAndLeavingTheProject() {
        val base = Path.of(requireNotNull(project.basePath))
        put(base, "source/$CONFIG_FILENAME", "{}")
        put(base, "source/other.json", "{}")
        put(base, "sibling/index.html", "<html></html>")
        val source = requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base.resolve("source")))
        val sibling = requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base.resolve("sibling")))
        val config = requireNotNull(source.findChild(CONFIG_FILENAME))
        val other = requireNotNull(source.findChild("other.json"))

        assertTrue(VFileContentChangeEvent(this, config, 0, 1).affectsCspConfiguration(base.toString()))
        assertFalse(VFileContentChangeEvent(this, other, 0, 1).affectsCspConfiguration(base.toString()))
        assertTrue(VFileDeleteEvent(this, config).affectsCspConfiguration(source.path))
        assertFalse(VFileDeleteEvent(this, config).affectsCspConfiguration("${source.path}-other"))

        val renamedAway = VFilePropertyChangeEvent(this, config, VirtualFile.PROP_NAME, CONFIG_FILENAME, "renamed.json")
        val renamedIntoPlace = VFilePropertyChangeEvent(this, other, VirtualFile.PROP_NAME, other.name, CONFIG_FILENAME)
        assertTrue(renamedAway.affectsCspConfiguration(source.path))
        assertTrue(renamedIntoPlace.affectsCspConfiguration(source.path))

        val move = VFileMoveEvent(this, config, sibling)
        assertTrue(move.affectsCspConfiguration(source.path))
        assertTrue(move.affectsCspConfiguration(sibling.path))
    }

    fun testProjectExceptionsReincludeFilesButRespectExplicitExclusions() {
        val base = Path.of(requireNotNull(project.basePath))
        val maintained = "app/vendor/managed/index.html"
        val configuredSkip = "app/vendor/managed/skip.html"
        val defaultSkip = "app/vendor/other.html"
        val dist = "dist/start.html"
        val html = """<button onclick="sampleAction()">Action</button>"""
        for (path in listOf(maintained, configuredSkip, defaultSkip, dist)) put(base, path, html)
        val plainConfig = """{"policy":"script-src-attr 'unsafe-inline'"}"""
        put(base, CONFIG_FILENAME, plainConfig)
        put(base, "app/$CONFIG_FILENAME", """{"policy":"script-src-attr 'none'","exclude":["vendor/managed/skip.html"]}""")
        val root = requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base))
        root.refresh(false, true)
        PsiTestUtil.addContentRoot(module, root)
        val options = ScanOptions(root, setOf("html"), emptyList())

        val fixture = IdeaTestFixtureFactory.getFixtureFactory().createCodeInsightFixtureForExistingProject(project)
        fixture.setUp()
        try {
            fixture.enableInspections(CspHtmlInspection())
            val maintainedFile = requireNotNull(root.findFileByRelativePath(maintained))
            val rootConfig = requireNotNull(root.findChild(CONFIG_FILENAME))
            fixture.configureFromExistingVirtualFile(maintainedFile)

            fun scan() = runScan(root, options)
            fun editorFindings() = fixture.doHighlighting().count { it.description?.startsWith("CSP002") == true }

            assertEquals(4, scan().excluded)
            assertEquals(0, editorFindings())
            val withExceptions = """{"policy":"script-src-attr 'unsafe-inline'",
                "includeDefaultExcluded":["app/vendor/managed/**","dist/start.html"]}"""
            WriteAction.run<Exception> { VfsUtil.saveText(rootConfig, withExceptions) }

            val result = scan()
            assertEquals(2, result.inspected)
            assertEquals(2, result.excluded)
            assertEquals(1, result.findings)
            assertEquals(0, result.failed)
            assertEquals(result.findings, editorFindings())
            val files = result.files.associateBy { it.path }
            val included = files.getValue(maintained)
            assertEquals(ScanFileStatus.POLICY, included.status)
            assertEquals("app/$CONFIG_FILENAME", included.configuration)
            assertEquals("CSP002", included.findings.single().rule)
            assertEquals(ScanFileStatus.POLICY, files.getValue(dist).status)
            assertTrue(files.getValue(dist).findings.isEmpty())
            for (path in listOf(configuredSkip, defaultSkip)) {
                assertEquals(ScanFileStatus.EXCLUDED, files.getValue(path).status)
            }
            val excludedByScan = runScan(root, ScanOptions(maintainedFile, setOf("html"), listOf(maintained)))
            assertEquals(ScanFileStatus.EXCLUDED, excludedByScan.files.single().status)
            assertEquals(0, excludedByScan.findings)

            val output = base.resolve("exclusions.html")
            CspScanReport.save(output, result, ScanReportFormat.HTML)
            val report = Files.readString(output)
            assertTrue(report.contains("<h3>$maintained</h3>"))
            assertTrue(report.contains("<td>CSP002</td>"))
            assertTrue(report.contains("<h3>$defaultSkip</h3><p>Excluded</p>"))
            assertFalse(report.contains("app/vendor/managed/**"))
            assertFalse(report.contains("sampleAction()"))
            Files.delete(output)
            val json = base.resolve("exclusions.json")
            CspScanReport.save(json, result, ScanReportFormat.JSON)
            val exported = Files.newBufferedReader(json).use { CspPreviousReportReader.read(it) }
            assertEquals(result.version, exported.version)
            assertNotNull(result.ideBuildRange)
            assertEquals(result.ideBuildRange, exported.ideBuildRange)
            assertEquals(files.mapValues { it.value.status }, exported.files.associate { it.path to it.status })

            // An invalid project config supplies no exceptions. A subsequent save clears the cached error.
            WriteAction.run<Exception> { VfsUtil.saveText(rootConfig, withExceptions.replace("dist/start.html", "[")) }
            assertEquals(4, scan().excluded)
            assertEquals(0, editorFindings())
            WriteAction.run<Exception> { VfsUtil.saveText(rootConfig, withExceptions) }
            assertEquals(2, scan().inspected)
            assertEquals(1, editorFindings())
        } finally {
            fixture.tearDown()
        }
    }

    fun testProjectScanIncludesInternalContentRootsAndSkipsExternalRoots() {
        val base = Path.of(requireNotNull(project.basePath))
        val external = Files.createTempDirectory(base.parent, "csp-external-content")
        try {
            val button = """<button onclick="sampleAction()">Example</button>"""
            put(base, CONFIG_FILENAME, """{"policy":"script-src-attr 'none'"}""")
            put(base, "first/index.html", button)
            put(base, "second/index.html", button)
            put(base, "second/$CONFIG_FILENAME", """{"policy":"script-src-attr 'unsafe-inline'"}""")
            put(external, CONFIG_FILENAME, """{"policy":"script-src-attr 'none'"}""")
            put(external, "outside.html", button)
            val vfs = LocalFileSystem.getInstance()
            val root = requireNotNull(vfs.refreshAndFindFileByNioFile(base))
            val externalRoot = requireNotNull(vfs.refreshAndFindFileByNioFile(external))
            root.refresh(false, true)
            externalRoot.refresh(false, true)
            for (contentRoot in listOf(root.findChild("first"), root.findChild("second"), externalRoot)) {
                PsiTestUtil.addContentRoot(module, requireNotNull(contentRoot))
            }
            val outside = requireNotNull(externalRoot.findChild("outside.html"))
            assertTrue(ProjectFileIndex.getInstance(project).isInContent(outside))

            val scan = runScan(root, ScanOptions(root, setOf("html"), emptyList()))
            assertEquals(0, scan.failed)
            assertEquals(listOf("first/index.html", "second/index.html"), scan.files.map { it.path })
            val (first, second) = scan.files
            assertEquals(CONFIG_FILENAME, first.configuration)
            assertEquals("CSP002", first.findings.single().rule)
            assertEquals("second/$CONFIG_FILENAME", second.configuration)
            assertTrue(second.findings.isEmpty())

            val repository = project.service<CspConfigRepository>()
            val outsideCheck = ApplicationManager.getApplication().runReadAction(Computable {
                repository.prepare(outside)
            })
            assertTrue((outsideCheck as CspFileCheck.Ready).config.adoption)
            assertNull(outsideCheck.path)
        } finally {
            external.toFile().deleteRecursively()
        }
    }

    fun testProjectScanActionOffersOneSupportedSelectionAndRejectsDeletedTarget() {
        val base = Path.of(requireNotNull(project.basePath))
        put(base, "src/page.html", "<!doctype html>")
        put(base, "src/notes.txt", "notes")
        val root = requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base))
        root.refresh(false, true)
        PsiTestUtil.addContentRoot(module, root)
        val src = requireNotNull(root.findChild("src"))
        val html = requireNotNull(src.findChild("page.html"))
        val notes = requireNotNull(src.findChild("notes.txt"))

        fun isAvailable(vararg files: VirtualFile): Boolean {
            val data = SimpleDataContext.builder()
                .add(CommonDataKeys.PROJECT, project)
                .add(CommonDataKeys.VIRTUAL_FILE_ARRAY, arrayOf(*files))
                .build()
            val presentation = Presentation()
            val event = AnActionEvent.createEvent(data, presentation, ActionPlaces.PROJECT_VIEW_POPUP, ActionUiKind.POPUP, null)
            CspScanAction().update(event)
            return presentation.isEnabledAndVisible
        }

        assertTrue(isAvailable(src))
        assertTrue(isAvailable(html))
        assertFalse(isAvailable(notes))
        assertFalse(isAvailable(src, html))
        WriteAction.run<Exception> { html.delete(this) }
        assertFalse(project.isScanTarget(root, html))
        assertFalse(isAvailable(html))
    }

    fun testProjectDirectoryAndFileScopes() {
        val base = Path.of(requireNotNull(project.basePath))
        val html = """<button onclick="test()">Action</button><script>test()</script><script src="{{ source }}"></script>"""
        put(base, "csp-inspector.json", """{"policy":"default-src 'none'"}""")
        put(base, "page.html", html)
        put(base, "vendor/third-party.html", html)
        put(base, "source/csp-inspector.json", """{"policy":"script-src 'none'; script-src-attr 'unsafe-inline'","exclude":["ignored/**"]}""")
        put(base, "source/index.htm", html)
        put(base, "source/ignored/index.html", html)
        put(base, "source/custom.html", html)
        put(base, "invalid/csp-inspector.json", """{"policy":false}""")
        put(base, "invalid/index.html", html)
        val root = requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base))
        root.refresh(false, true)
        PsiTestUtil.addContentRoot(module, root)

        val projectScan = runScan(root, ScanOptions(root, setOf("html", "htm"), listOf("source/custom.html")))
        assertEquals(".", projectScan.scope)
        assertEquals(6, projectScan.files.size)
        assertEquals(2, projectScan.inspected)
        assertEquals(3, projectScan.findings)
        assertEquals(2, projectScan.unknown)
        assertEquals(3, projectScan.excluded)
        assertEquals(1, projectScan.failed)
        assertEquals(ScanFileStatus.INVALID_CONFIG, projectScan.files.single { it.path == "invalid/index.html" }.status)
        val childCheck = projectScan.files.single { it.path == "source/index.htm" }
        assertEquals("source/csp-inspector.json", childCheck.configuration)
        assertEquals("CSP001", childCheck.findings.single().rule)

        val directory = requireNotNull(root.findFileByRelativePath("source"))
        val directoryScan = runScan(root, ScanOptions(directory, setOf("htm"), emptyList()))
        assertEquals("source", directoryScan.scope)
        assertEquals(listOf("source/index.htm"), directoryScan.files.map { it.path })
        val file = requireNotNull(root.findFileByRelativePath("page.html"))
        val fileScan = runScan(root, ScanOptions(file, setOf("html"), emptyList()))
        assertEquals("page.html", fileScan.scope)
        assertEquals(2, fileScan.findings)
        assertEquals("csp-inspector.json", fileScan.files.single().configuration)

        val canceled = EmptyProgressIndicator()
        val attempt = ApplicationManager.getApplication().executeOnPooledThread(Callable {
            try {
                ProgressManager.getInstance().runProcess(Computable {
                    canceled.cancel()
                    CspScanRunner(project, root, DiagnosticLanguage.ENGLISH).run(
                        ScanOptions(root, setOf("html"), emptyList()), canceled)
                }, canceled)
                false
            } catch (_: ProcessCanceledException) {
                true
            }
        })
        assertTrue(PlatformTestUtil.waitForFuture(attempt))
    }

    private fun runScan(root: VirtualFile, options: ScanOptions, language: DiagnosticLanguage = DiagnosticLanguage.ENGLISH): ScanResult =
        PlatformTestUtil.waitForFuture(ApplicationManager.getApplication().executeOnPooledThread(Callable {
            scan(root, options, EmptyProgressIndicator(), language)
        }))

    private fun scan(root: VirtualFile, options: ScanOptions, indicator: EmptyProgressIndicator,
                     language: DiagnosticLanguage = DiagnosticLanguage.ENGLISH): ScanResult =
        ProgressManager.getInstance().runProcess(Computable {
            CspScanRunner(project, root, language).run(options, indicator)
        }, indicator)

    private fun put(base: Path, path: String, contents: String) {
        val target = base.resolve(path)
        Files.createDirectories(target.parent)
        Files.writeString(target, contents)
    }
}
