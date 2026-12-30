package dev.cspinspector.adapter.config

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import dev.cspinspector.adapter.i18n.message
import dev.cspinspector.application.config.ACCEPTED_FINDINGS
import dev.cspinspector.application.config.CONFIG_FIELDS
import dev.cspinspector.application.config.ConfigProblem
import dev.cspinspector.application.config.FindingAcceptance
import dev.cspinspector.application.config.INCLUDE_DEFAULT_EXCLUDED
import dev.cspinspector.application.config.InspectorConfig
import dev.cspinspector.application.i18n.DiagnosticLanguage
import dev.cspinspector.application.port.ConfigParser
import dev.cspinspector.domain.policy.Policy
import dev.cspinspector.domain.rule.CspRule
import java.io.StringReader
import java.net.URI
import java.nio.file.InvalidPathException
import java.nio.file.Path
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
            includeDefaultExcluded = obj.globMatchers(INCLUDE_DEFAULT_EXCLUDED),
            acceptedFindings = parseAcceptances(obj.getAsJsonArray(ACCEPTED_FINDINGS)))
    }

    private val acceptanceFields = setOf("path", "rule", "line", "column", "sourceSha256", "reason")
    private val sourceDigest = Regex("[0-9a-f]{64}")
    private val rulesById = CspRule.entries.associateBy(CspRule::id)

    private fun parseAcceptances(array: JsonArray?): Map<Path, List<FindingAcceptance>> {
        if (array == null) return emptyMap()
        val entries = mutableMapOf<Path, MutableList<FindingAcceptance>>()
        for ((index, item) in array.withIndex()) {
            val obj = item.asJsonObject
            val path = obj.string("path") ?: invalidAcceptance(index)
            if (path.any { it < ' ' || it == '\\' || it == ':' } ||
                path.split('/').any { it.isEmpty() || it == "." || it == ".." }) invalidAcceptance(index)
            val rule = rulesById[obj.string("rule")] ?: invalidAcceptance(index)
            val line = obj.positiveInteger("line", index)
            val column = obj.positiveInteger("column", index)
            val digest = obj.string("sourceSha256")?.takeIf(sourceDigest::matches) ?: invalidAcceptance(index)
            if (obj.string("reason").isNullOrBlank()) invalidAcceptance(index)
            val file = try {
                Path.of(path)
            } catch (_: InvalidPathException) {
                invalidAcceptance(index)
            }
            val matches = entries.getOrPut(file) { mutableListOf() }
            if (matches.any { it.rule == rule && it.line == line && it.column == column }) invalidAcceptance(index)
            matches.add(FindingAcceptance(rule, line, column, digest))
        }
        return entries
    }

    private fun JsonObject.positiveInteger(field: String, index: Int): Int {
        val value = getAsJsonPrimitive(field)
        if (!value.isNumber) invalidAcceptance(index)
        return value.asString.toIntOrNull()?.takeIf { it > 0 } ?: invalidAcceptance(index)
    }

    // Preserve duplicate-key detection for decisions that accept a finding.
    private fun readAcceptances(reader: JsonReader): JsonArray {
        if (reader.peek() != JsonToken.BEGIN_ARRAY) invalidAcceptance()
        val entries = JsonArray()
        reader.beginArray()
        while (reader.hasNext()) {
            val index = entries.size()
            if (reader.peek() != JsonToken.BEGIN_OBJECT) invalidAcceptance(index)
            reader.beginObject()
            val entry = JsonObject()
            while (reader.hasNext()) {
                val name = reader.nextName()
                if (name !in acceptanceFields || entry.has(name)) invalidAcceptance(index)
                val expected = if (name == "line" || name == "column") JsonToken.NUMBER else JsonToken.STRING
                if (reader.peek() != expected) invalidAcceptance(index)
                entry.add(name, JsonParser.parseReader(reader))
            }
            reader.endObject()
            if (entry.keySet() != acceptanceFields) invalidAcceptance(index)
            entries.add(entry)
        }
        reader.endArray()
        return entries
    }

    private fun invalidAcceptance(index: Int? = null): Nothing =
        throw ConfigValidationException(ConfigProblem.INVALID_ACCEPTANCE, ACCEPTED_FINDINGS, itemIndex = index)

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
                obj.add(name, if (name == ACCEPTED_FINDINGS) readAcceptances(reader) else JsonParser.parseReader(reader))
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
