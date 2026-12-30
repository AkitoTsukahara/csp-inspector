package dev.cspinspector.application.config

import dev.cspinspector.domain.policy.Policy
import java.net.URI
import java.nio.file.FileSystems
import java.nio.file.Path
import java.nio.file.PathMatcher

data class InspectorConfig(
    val policy: Policy,
    val origin: URI?,
    val excludes: List<PathMatcher>,
    val reportUnknown: Boolean,
    val adoption: Boolean = false,
    val includeDefaultExcluded: List<PathMatcher> = emptyList(),
    val acceptedFindings: Map<Path, List<FindingAcceptance>> = emptyMap()
) {
    fun isExcluded(path: Path): Boolean = excludes.any { it.matches(path) }

    internal fun includesDefaultExcluded(projectRelativePath: Path): Boolean =
        includeDefaultExcluded.any { it.matches(projectRelativePath) }

    companion object {
        private val defaultExcludes = listOf("node_modules/**", "vendor/**", "dist/**", "**/node_modules/**", "**/vendor/**", "**/dist/**")
        internal fun matcher(pattern: String) = FileSystems.getDefault().getPathMatcher("glob:$pattern")
        private val defaultMatchers = defaultExcludes.map(::matcher)

        /** Default excluded folders apply to the entire project, even with nested configs. */
        fun isDefaultExcluded(projectRelativePath: Path): Boolean =
            defaultMatchers.any { it.matches(projectRelativePath) }

        fun adoption(): InspectorConfig = InspectorConfig(
            Policy.parse("script-src 'self'; style-src 'self'"), null,
            emptyList(), false, adoption = true
        )
    }
}
