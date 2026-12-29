package dev.cspinspector.application.port

import dev.cspinspector.application.config.InspectorConfig

internal fun interface ConfigParser {
    fun parse(json: String): InspectorConfig
}
