import java.nio.file.Files
import org.jetbrains.intellij.platform.gradle.TestFrameworkType
import org.jetbrains.intellij.platform.gradle.tasks.SignPluginTask
import org.jetbrains.intellij.platform.gradle.tasks.VerifyPluginSignatureTask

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
        zipSigner("0.1.45")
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
    signing {
        privateKeyFile.set(layout.file(providers.environmentVariable("CSP_SIGNING_PRIVATE_KEY_FILE").map { file(it) }))
        certificateChainFile.set(layout.file(providers.environmentVariable("CSP_SIGNING_CERTIFICATE_CHAIN_FILE").map { file(it) }))
    }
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

val nativeReleaseDirectory = providers.gradleProperty("cspNativeReleaseDirectory")
val nativeValidationLibrary = providers.gradleProperty("cspNativeValidationLibrary")
val nativeValidationDirectory = providers.gradleProperty("cspNativeValidationDirectory")
val nativeFileNames = mapOf(
    "macos" to "libcsp_probe.dylib",
    "linux" to "libcsp_probe.so",
    "windows" to "csp_probe.dll"
)
val nativeArchitectures = listOf("x64", "arm64")
val releaseNativeFiles = listOf(
    "macos/x64/libcsp_probe.dylib",
    "macos/arm64/libcsp_probe.dylib",
    "linux/x64/libcsp_probe.so",
    "linux/arm64/libcsp_probe.so",
    "windows/x64/csp_probe.dll"
)
val releaseRustPlatforms = listOf("macos", "linux/x64", "linux/arm64", "windows/x64")
val requiredRustNotices = listOf("COPYRIGHT-library.html", "rustc-version.txt", "licenses/Apache-2.0.txt", "licenses/MIT.txt")
tasks.buildPlugin {
    require(listOf(nativeReleaseDirectory, nativeValidationLibrary, nativeValidationDirectory).count { it.isPresent } <= 1) {
        "Choose one native release directory, validation library, or validation directory."
    }
    nativeReleaseDirectory.orNull?.let { path ->
        val directory = file(path)
        require(releaseNativeFiles.all { relative ->
            val binary = directory.resolve(relative)
            binary.isFile && binary.length() > 0 && !Files.isSymbolicLink(binary.toPath())
        }) {
            "The native release directory must contain every required library: ${releaseNativeFiles.joinToString()}."
        }
        from(directory) {
            include(releaseNativeFiles)
            into("native")
        }
        val rustNotices = directory.resolve("rust-notices")
        require(releaseRustPlatforms.all { platform ->
            requiredRustNotices.all { relative ->
                val notice = rustNotices.resolve(platform).resolve(relative)
                notice.isFile && notice.length() > 0
            }
        }) {
            "The native release directory must contain the Rust Standard Library notices for every platform."
        }
        from(rustNotices) {
            for (platform in releaseRustPlatforms) {
                include("$platform/COPYRIGHT-library.html", "$platform/rustc-version.txt", "$platform/licenses/*.txt")
            }
            into("licenses/rust")
        }
    }
    nativeValidationDirectory.orNull?.let { path ->
        val variants = fileTree(path) {
            for ((platform, name) in nativeFileNames) {
                for (arch in nativeArchitectures) include("$platform/$arch/$name")
            }
        }
        require(variants.files.isNotEmpty()) { "No recognized native validation libraries found." }
        from(variants) { into("native") }
    }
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
    from(layout.projectDirectory.file("LICENSE")) {
        into("licenses")
    }
}

val signNativeRelease = tasks.named<SignPluginTask>("signPlugin")
val checkReleaseSigning = tasks.register("checkReleaseSigning") {
    doLast {
        require(nativeReleaseDirectory.isPresent) { "Set -PcspNativeReleaseDirectory before signing a release." }
        require(providers.environmentVariable("CSP_SIGNING_PRIVATE_KEY_FILE").isPresent &&
            providers.environmentVariable("CSP_SIGNING_CERTIFICATE_CHAIN_FILE").isPresent) {
            "Set CSP_SIGNING_PRIVATE_KEY_FILE and CSP_SIGNING_CERTIFICATE_CHAIN_FILE."
        }
    }
}
signNativeRelease.configure { dependsOn(checkReleaseSigning) }
val verifyNativeReleaseSignature = tasks.named<VerifyPluginSignatureTask>("verifyPluginSignature") {
    mustRunAfter(signNativeRelease)
}
tasks.register("signReleasePlugin") {
    description = "Signs the complete native release archive and verifies its signature."
    dependsOn(signNativeRelease, verifyNativeReleaseSignature)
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
