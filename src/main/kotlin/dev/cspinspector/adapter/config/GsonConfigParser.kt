package dev.cspinspector.adapter.config

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import dev.cspinspector.adapter.i18n.message
import dev.cspinspector.application.config.CONFIG_FIELDS
import dev.cspinspector.application.config.ConfigProblem
import dev.cspinspector.application.config.INCLUDE_DEFAULT_EXCLUDED
import dev.cspinspector.application.config.InspectorConfig
import dev.cspinspector.application.i18n.DiagnosticLanguage
import dev.cspinspector.application.port.ConfigParser
import dev.cspinspector.domain.policy.Policy
import java.io.StringReader
import java.net.URI
import java.nio.file.PathMatcher

class ConfigValidationException(
    val problem: ConfigProblem,
    val field: String? = null,
    internal val propertyIndex: Int? = null,
    internal val itemIndex: Int? = null
) : IllegalArgumentException(problem.message(DiagnosticLanguage.ENGLISH, field))

internal object GsonConfigParser : ConfigParser {
    override fun parse(json: String, isProjectRoot: Boolean): InspectorConfig {
        val obj = parseObject(json)
        if (!isProjectRoot && obj.has(INCLUDE_DEFAULT_EXCLUDED))
            invalid(ConfigProblem.PROJECT_ROOT_ONLY, INCLUDE_DEFAULT_EXCLUDED)
        val policyText = obj.string("policy") ?: invalid(ConfigProblem.POLICY_REQUIRED)
        val policy = try {
            Policy.parse(policyText)
        } catch (_: IllegalArgumentException) {
            invalid(ConfigProblem.INVALID_POLICY, "policy")
        }
        val origin = obj.string("origin")?.let {
            val uri = try {
                URI(it)
            } catch (_: java.net.URISyntaxException) {
                invalid(ConfigProblem.INVALID_ORIGIN, "origin")
            }
            checkField(uri.scheme in listOf("http", "https") && uri.host != null &&
                uri.userInfo == null && uri.query == null && uri.fragment == null &&
                (uri.port == -1 || uri.port in 1..65535) &&
                (uri.path.isNullOrEmpty() || uri.path == "/"),
                ConfigProblem.INVALID_ORIGIN, "origin")
            uri
        }
        val reportUnknown = obj.get("reportUnknown")?.let {
            checkField(it.isJsonPrimitive && it.asJsonPrimitive.isBoolean, ConfigProblem.UNKNOWN_BOOLEAN, "reportUnknown")
            it.asBoolean
        } ?: false
        return InspectorConfig(policy, origin, obj.globMatchers("exclude"), reportUnknown,
            includeDefaultExcluded = obj.globMatchers(INCLUDE_DEFAULT_EXCLUDED))
    }

    private fun JsonObject.globMatchers(field: String): List<PathMatcher> {
        val array = get(field) ?: return emptyList()
        checkField(array.isJsonArray, ConfigProblem.EXCLUDE_ARRAY, field)
        return array.asJsonArray.mapIndexed { index, item ->
            if (!item.isJsonPrimitive || !item.asJsonPrimitive.isString) {
                throw ConfigValidationException(ConfigProblem.EXCLUDE_STRING, field, itemIndex = index)
            }
            try {
                InspectorConfig.matcher(item.asString)
            } catch (_: IllegalArgumentException) {
                throw ConfigValidationException(ConfigProblem.INVALID_GLOB, field, itemIndex = index)
            }
        }
    }

    // Gson's JsonObject otherwise overwrites duplicate top-level keys. A mistyped
    // or repeated policy must not silently result in checking a different policy.
    private fun parseObject(json: String): JsonObject {
        try {
            val reader = JsonReader(StringReader(json)).apply { strictness = Strictness.STRICT }
            checkField(reader.peek() == JsonToken.BEGIN_OBJECT, ConfigProblem.SINGLE_OBJECT)
            val obj = JsonObject()
            reader.beginObject()
            while (reader.hasNext()) {
                val name = reader.nextName()
                if (name !in CONFIG_FIELDS) {
                    throw ConfigValidationException(ConfigProblem.UNKNOWN_FIELD, propertyIndex = obj.size())
                }
                if (obj.has(name)) {
                    throw ConfigValidationException(ConfigProblem.DUPLICATE_FIELD, name, propertyIndex = obj.size())
                }
                obj.add(name, JsonParser.parseReader(reader))
            }
            reader.endObject()
            checkField(reader.peek() == JsonToken.END_DOCUMENT, ConfigProblem.SINGLE_OBJECT)
            return obj
        } catch (ex: ConfigValidationException) {
            throw ex
        } catch (_: com.google.gson.JsonParseException) {
            invalid(ConfigProblem.MALFORMED_OBJECT)
        } catch (_: java.io.IOException) {
            invalid(ConfigProblem.MALFORMED_OBJECT)
        } catch (_: IllegalStateException) {
            invalid(ConfigProblem.MALFORMED_OBJECT)
        }
    }

    private fun checkField(condition: Boolean, problem: ConfigProblem, field: String? = null) {
        if (!condition) invalid(problem, field)
    }

    private fun invalid(problem: ConfigProblem, field: String? = null): Nothing = throw ConfigValidationException(problem, field)

    private fun JsonObject.string(key: String): String? {
        val value = get(key) ?: return null
        checkField(value.isJsonPrimitive && value.asJsonPrimitive.isString, ConfigProblem.STRING_REQUIRED, key)
        return value.asString
    }
}
