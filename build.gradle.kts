import org.jetbrains.intellij.platform.gradle.TestFrameworkType

plugins {
    kotlin("jvm") version "2.3.0"
    id("org.jetbrains.intellij.platform") version "2.20.1"
}
group = "dev.cspinspector"
val cargoManifest = providers.fileContents(layout.projectDirectory.file("Cargo.toml")).asText
val workspaceVersionLine = Regex("""^\s*version\s*=\s*"([^"]+)"\s*(?:#.*)?$""")
val workspaceVersion = cargoManifest.get().lineSequence()
    .dropWhile { it.trim() != "[workspace.package]" }
    .drop(1)
    .takeWhile { !it.trimStart().startsWith("[") }
    .mapNotNull { workspaceVersionLine.matchEntire(it)?.groupValues?.get(1) }
    .singleOrNull()
    ?: error("Define a single version in Cargo.toml [workspace.package].")
version = workspaceVersion
val sinceIdeBuild = "261"
val untilIdeBuild = "263.*"

repositories {
    mavenCentral()
    intellijPlatform { defaultRepositories() }
}
val bladeFixturePlugins = providers.gradleProperty("bladeFixturePlugins")
dependencies {
    implementation("com.google.code.gson:gson:2.13.2")
    testImplementation("junit:junit:4.13.2")
    intellijPlatform {
        intellijIdea("2026.1")
        bundledPlugin("JavaScript")
        bundledPlugin("com.intellij.modules.json")
        testFramework(TestFrameworkType.Platform)
        bladeFixturePlugins.orNull?.let { directory ->
            testLocalPlugin(file(directory).resolve("php-impl"))
            testLocalPlugin(file(directory).resolve("blade"))
        }
    }
}
kotlin { jvmToolchain(21) }
intellijPlatform {
    pluginConfiguration {
        ideaVersion {
            sinceBuild = sinceIdeBuild
            untilBuild = untilIdeBuild
        }
    }
}
tasks.test {
    useJUnit()
    systemProperty("csp.fixture.blade", bladeFixturePlugins.isPresent)
}

val pluginMetadata = mapOf(
    "version" to project.version.toString(),
    "sinceBuild" to sinceIdeBuild,
    "untilBuild" to untilIdeBuild
)
tasks.processResources {
    inputs.properties(pluginMetadata)
    filesMatching("dev/cspinspector/build.properties") {
        expand(pluginMetadata)
    }
}

tasks.register("printPluginMetadata") {
    inputs.properties(pluginMetadata)
    doLast {
        pluginMetadata.forEach { (key, value) -> println("$key=$value") }
    }
}

val nativeValidationLibrary = providers.gradleProperty("cspNativeValidationLibrary")
tasks.buildPlugin {
    nativeValidationLibrary.orNull?.let { path ->
        val library = file(path)
        require(library.isFile && library.name == System.mapLibraryName("csp_probe")) {
            "Choose the native bridge library built for the validation host."
        }
        from(library) { into("native") }
    }
    from(layout.projectDirectory.dir("licenses")) {
        into("licenses")
    }
}

val localPluginArchive = tasks.buildPlugin.flatMap { it.archiveFile }
tasks.register("printLocalPluginArchive") {
    dependsOn(tasks.buildPlugin)
    doLast {
        println("CSP_INSPECTOR_ARCHIVE=${localPluginArchive.get().asFile.absolutePath}")
    }
}

tasks.register("printCspScanIdePath") {
    doLast {
        println(intellijPlatform.platformPath)
    }
}
