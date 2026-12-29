package dev.cspinspector.ide.config

import com.intellij.openapi.components.Service
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import dev.cspinspector.adapter.config.GsonConfigParser
import dev.cspinspector.application.config.InspectorConfig
import java.nio.charset.Charset

/** Reuses parsed configs across files within a project. Call within the IDE read action. */
@Service(Service.Level.PROJECT)
internal class CspConfigCache {
    private data class Entry(val stamp: Long, val charset: Charset, val config: InspectorConfig)
    private val entries = LinkedHashMap<VirtualFile, Entry>(16, 0.75f, true)

    fun load(file: VirtualFile): InspectorConfig {
        val stamp = file.modificationStamp
        val charset = file.charset
        synchronized(entries) {
            entries[file]?.takeIf { it.stamp == stamp && it.charset == charset }?.let { return it.config }
        }
        // Read the saved VFS text. PSI can still reflect an older version immediately after a VFS write.
        val config = GsonConfigParser.parse(VfsUtilCore.loadText(file))
        synchronized(entries) {
            entries[file] = Entry(stamp, charset, config)
            if (entries.size > MAX_ENTRIES) {
                val oldest = entries.keys.iterator()
                oldest.next()
                oldest.remove()
            }
        }
        return config
    }

    private companion object {
        const val MAX_ENTRIES = 32
    }
}
