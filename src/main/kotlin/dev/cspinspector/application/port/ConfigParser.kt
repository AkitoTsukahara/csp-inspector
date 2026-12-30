package dev.cspinspector.application.port

import dev.cspinspector.application.config.InspectorConfig

internal interface ConfigParser {
    fun parse(json: String, isProjectRoot: Boolean = true): InspectorConfig
}
