package dev.cspinspector.application.config

import dev.cspinspector.core.CONFIG_FILENAME
import java.nio.file.Path

/** Lexical project bounds and the nearest configuration directory for a source file.
 * File lookup stays with the caller (IDE VFS, tests, or batch scanner).
 */
class ConfigScope private constructor(val projectRoot: Path, val sourceFile: Path) {
    val projectRelativePath: Path get() = projectRoot.relativize(sourceFile)

    data class Located<T : Any>(val directory: Path, val config: T)

    /** The closest existing config wins, even if the caller later finds it invalid. */
    fun <T : Any> findNearest(lookup: (Path) -> T?): Located<T>? {
        var directory = sourceFile.parent
        while (directory != null && directory.startsWith(projectRoot)) {
            val config = lookup(directory.resolve(CONFIG_FILENAME))
            if (config != null) return Located(directory, config)
            if (directory == projectRoot) break
            directory = directory.parent
        }
        return null
    }

    fun relativeToConfiguration(directory: Path?): Path =
        (directory ?: projectRoot).relativize(sourceFile)

    companion object {
        fun create(projectRoot: Path, sourceFile: Path): ConfigScope? {
            if (!projectRoot.isAbsolute || !sourceFile.isAbsolute) return null
            val root = projectRoot.normalize()
            val file = sourceFile.normalize()
            // Path.startsWith compares complete components, not string prefixes.
            if (file == root || !file.startsWith(root)) return null
            return ConfigScope(root, file)
        }
    }
}
