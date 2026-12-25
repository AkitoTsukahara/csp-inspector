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

/** A diagnostic safe to show in the IDE; never includes raw configuration values. */
class ConfigValidationException(message: String) : IllegalArgumentException(message)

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
        private val supportedFields = setOf("policy", "origin", "exclude", "reportUnknown")
        private fun matcher(pattern: String) = FileSystems.getDefault().getPathMatcher("glob:$pattern")

        fun baseline(): InspectorConfig = InspectorConfig(
            Policy.parse("script-src 'self'; style-src 'self'"), null,
            defaultExcludes.map(::matcher), false, baseline = true
        )

        fun parse(json: String): InspectorConfig {
            val obj = parseObject(json)
            val policyText = obj.string("policy") ?: invalid("policy is required")
            val policy = try {
                Policy.parse(policyText)
            } catch (_: IllegalArgumentException) {
                invalid("policy must be a non-empty single CSP header value")
            }
            val origin = obj.string("origin")?.let {
                val uri = try {
                    URI(it)
                } catch (_: java.net.URISyntaxException) {
                    invalid("origin must be an HTTP(S) origin without a path")
                }
                checkField(uri.scheme in listOf("http", "https") && uri.host != null &&
                    uri.userInfo == null && uri.query == null && uri.fragment == null &&
                    (uri.port == -1 || uri.port in 1..65535) &&
                    (uri.path.isNullOrEmpty() || uri.path == "/"),
                    "origin must be an HTTP(S) origin without a path")
                uri
            }
            val excludes = obj.get("exclude")?.let { array ->
                checkField(array.isJsonArray, "exclude must be an array of glob strings")
                array.asJsonArray.map {
                    checkField(it.isJsonPrimitive && it.asJsonPrimitive.isString, "exclude must contain strings")
                    it.asString
                }
            }.orEmpty()
            val reportUnknown = obj.get("reportUnknown")?.let {
                checkField(it.isJsonPrimitive && it.asJsonPrimitive.isBoolean, "reportUnknown must be boolean")
                it.asBoolean
            } ?: false
            val matchers = try {
                (defaultExcludes + excludes).map(::matcher)
            } catch (_: IllegalArgumentException) {
                invalid("exclude contains an invalid glob pattern")
            }
            return InspectorConfig(policy, origin, matchers, reportUnknown)
        }

        // Gson's JsonObject otherwise overwrites duplicate top-level keys. A mistyped
        // or repeated policy must not silently result in checking a different policy.
        private fun parseObject(json: String): JsonObject {
            try {
                val reader = JsonReader(StringReader(json)).apply { strictness = Strictness.STRICT }
                checkField(reader.peek() == JsonToken.BEGIN_OBJECT, "Expected a single JSON object")
                val obj = JsonObject()
                reader.beginObject()
                while (reader.hasNext()) {
                    val name = reader.nextName()
                    checkField(name in supportedFields, "Unknown configuration field; supported fields: policy, origin, exclude, reportUnknown")
                    checkField(!obj.has(name), "Duplicate configuration field: $name")
                    obj.add(name, JsonParser.parseReader(reader))
                }
                reader.endObject()
                checkField(reader.peek() == JsonToken.END_DOCUMENT, "Expected a single JSON object")
                return obj
            } catch (ex: ConfigValidationException) {
                throw ex
            } catch (_: com.google.gson.JsonParseException) {
                invalid("Expected a single valid JSON object")
            } catch (_: java.io.IOException) {
                invalid("Expected a single valid JSON object")
            } catch (_: IllegalStateException) {
                invalid("Expected a single valid JSON object")
            }
        }

        private fun checkField(condition: Boolean, message: String) {
            if (!condition) invalid(message)
        }

        private fun invalid(message: String): Nothing = throw ConfigValidationException(message)

        private fun JsonObject.string(key: String): String? {
            val value = get(key) ?: return null
            checkField(value.isJsonPrimitive && value.asJsonPrimitive.isString, "$key must be a string")
            return value.asString
        }
    }
}
