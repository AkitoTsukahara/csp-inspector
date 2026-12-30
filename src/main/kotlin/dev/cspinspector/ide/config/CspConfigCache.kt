package dev.cspinspector.ide.config

import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import dev.cspinspector.adapter.config.ConfigValidationException
import dev.cspinspector.adapter.config.GsonConfigParser
import dev.cspinspector.application.config.InspectorConfig
import java.nio.charset.Charset

/** Reuses parsed configs across files within a project. Call within the IDE read action. */
internal class CspConfigCache {
    private data class Entry(
        val stamp: Long,
        val charset: Charset,
        val isProjectRoot: Boolean,
        val parsed: Result<InspectorConfig>
    )
    private val entries = LinkedHashMap<VirtualFile, Entry>(16, 0.75f, true)

    fun load(file: VirtualFile, isProjectRoot: Boolean): InspectorConfig {
        val stamp = file.modificationStamp
        val charset = file.charset
        synchronized(entries) {
            val entry = entries[file]
            if (entry != null && entry.stamp == stamp && entry.charset == charset && entry.isProjectRoot == isProjectRoot) {
                return entry.parsed.getOrThrow()
            }
        }
        // Read the saved VFS text. PSI can still reflect an older version immediately after a VFS write.
        val text = VfsUtilCore.loadText(file)
        val parsed = try {
            Result.success(GsonConfigParser.parse(text, isProjectRoot))
        } catch (error: ConfigValidationException) {
            Result.failure(error)
        }
        synchronized(entries) {
            entries[file] = Entry(stamp, charset, isProjectRoot, parsed)
            if (entries.size > MAX_ENTRIES) {
                val oldest = entries.keys.iterator()
                oldest.next()
                oldest.remove()
            }
        }
        return parsed.getOrThrow()
    }

    private companion object {
        const val MAX_ENTRIES = 32
    }
}
