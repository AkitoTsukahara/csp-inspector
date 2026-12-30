package dev.cspinspector.application.port

internal fun interface MessageCatalog {
    fun message(key: String, vararg arguments: Any?): String
}
