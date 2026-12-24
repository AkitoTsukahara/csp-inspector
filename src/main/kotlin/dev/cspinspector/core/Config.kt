package dev.cspinspector.core

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.StringReader
import java.net.URI
import java.nio.file.FileSystems
import java.nio.file.Path
import java.nio.file.PathMatcher

const val CONFIG_FILENAME = "csp-inspector.json"

data class InspectorConfig(
    val policy: Policy,
    val origin: URI?,
    val excludes: List<PathMatcher>,
    val reportUnknown: Boolean,
    val baseline: Boolean = false
) {
    fun isExcluded(path: String): Boolean = excludes.any { it.matches(Path.of(path)) }

    companion object {
        private val defaultExcludes = listOf("node_modules/**", "vendor/**", "dist/**", "**/node_modules/**", "**/vendor/**")
        private fun matcher(pattern: String) = FileSystems.getDefault().getPathMatcher("glob:$pattern")

        fun baseline(): InspectorConfig = InspectorConfig(
            Policy.parse("script-src 'self'; style-src 'self'"), null,
            defaultExcludes.map(::matcher), false, baseline = true
        )

        fun parse(json: String): InspectorConfig {
            val reader = JsonReader(StringReader(json)).apply { strictness = Strictness.STRICT }
            val element = JsonParser.parseReader(reader)
            require(reader.peek() == JsonToken.END_DOCUMENT && element.isJsonObject) { "Expected one JSON object" }
            val obj = element.asJsonObject
            val policy = Policy.parse(obj.string("policy") ?: error("policy is required"))
            val origin = obj.string("origin")?.let {
                val uri = URI(it)
                require(uri.scheme in listOf("http", "https") && uri.host != null &&
                    uri.userInfo == null && uri.query == null && uri.fragment == null &&
                    (uri.port == -1 || uri.port in 1..65535) &&
                    (uri.path.isNullOrEmpty() || uri.path == "/")) { "origin must be an HTTP(S) origin without a path" }
                uri
            }
            val excludes = obj.get("exclude")?.let { array ->
                require(array.isJsonArray) { "exclude must be an array of glob strings" }
                array.asJsonArray.map {
                    require(it.isJsonPrimitive && it.asJsonPrimitive.isString) { "exclude must contain strings" }
                    it.asString
                }
            }.orEmpty()
            val reportUnknown = obj.get("reportUnknown")?.let {
                require(it.isJsonPrimitive && it.asJsonPrimitive.isBoolean) { "reportUnknown must be boolean" }
                it.asBoolean
            } ?: false
            return InspectorConfig(policy, origin, (defaultExcludes + excludes).map(::matcher), reportUnknown)
        }

        private fun JsonObject.string(key: String): String? {
            val value = get(key) ?: return null
            require(value.isJsonPrimitive && value.asJsonPrimitive.isString) { "$key must be a string" }
            return value.asString
        }
    }
}
