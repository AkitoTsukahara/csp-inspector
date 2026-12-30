import org.jetbrains.intellij.platform.gradle.TestFrameworkType

plugins {
    kotlin("jvm") version "2.3.0"
    id("org.jetbrains.intellij.platform") version "2.20.1"
}
group = "dev.cspinspector"
version = "0.1.6-SNAPSHOT"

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
            sinceBuild = "261"
            untilBuild = "263.*"
        }
    }
}
tasks.test {
    useJUnit()
    systemProperty("csp.fixture.blade", bladeFixturePlugins.isPresent)
}

val reportPluginVersion = project.version.toString()
tasks.processResources {
    inputs.property("reportPluginVersion", reportPluginVersion)
    filesMatching("dev/cspinspector/version.txt") {
        expand("pluginVersion" to reportPluginVersion)
    }
}

tasks.buildPlugin {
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
