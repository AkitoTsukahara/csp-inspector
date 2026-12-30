package dev.cspinspector.ide.scan

import com.intellij.openapi.vfs.VirtualFile
import dev.cspinspector.application.scan.ScanExclusions
import java.nio.file.FileSystems
import java.nio.file.PathMatcher
import java.security.MessageDigest
import java.util.HexFormat

internal class ScanOptions(val target: VirtualFile, val extensions: Set<String>, excludeGlobs: List<String>) {
    val excludeGlobs = excludeGlobs.toSortedSet().toList()
    val excludes: List<PathMatcher>
    val exclusions: ScanExclusions

    init {
        excludes = this.excludeGlobs.map { FileSystems.getDefault().getPathMatcher("glob:$it") }
        val packed = this.excludeGlobs.joinToString("") { "${it.length}:$it" }.toByteArray(Charsets.UTF_8)
        val fingerprint = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(packed))
        exclusions = ScanExclusions(this.excludeGlobs.size, fingerprint)
    }
}
