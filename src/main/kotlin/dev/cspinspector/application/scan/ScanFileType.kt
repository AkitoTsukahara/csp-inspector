package dev.cspinspector.application.scan

import java.util.Locale

internal val javaScriptSourceExtensions = setOf("js", "ts", "mjs", "cjs", "jsx", "tsx")

internal fun scanExtension(fileName: String): String {
    val name = fileName.lowercase(Locale.ROOT)
    return if (name.endsWith(".blade.php")) "blade.php" else name.substringAfterLast('.', "")
}
