package dev.cspinspector.core

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import dev.cspinspector.domain.policy.Policy
import java.io.StringReader
import java.net.URI
import java.nio.file.FileSystems
import java.nio.file.Path
import java.nio.file.PathMatcher

const val CONFIG_FILENAME = "csp-inspector.json"
internal const val MAX_CONFIG_BYTES = 128 * 1024

/** Stable configuration errors with safe, localizable text (no raw values). */
enum class ConfigProblem(private val english: String, private val japanese: String) {
    POLICY_REQUIRED("policy is required", "policy は必須です"),
    INVALID_POLICY("policy must be a non-empty single CSP header value", "policy には空でない単一のCSPヘッダー値を指定してください"),
    INVALID_ORIGIN("origin must be an HTTP(S) origin without a path", "origin にはパスのないHTTP(S)オリジンを指定してください"),
    EXCLUDE_ARRAY("exclude must be an array of glob strings", "exclude にはglob文字列の配列を指定してください"),
    EXCLUDE_STRING("exclude must contain strings", "exclude の各要素は文字列である必要があります"),
    UNKNOWN_BOOLEAN("reportUnknown must be boolean", "reportUnknown は真偽値である必要があります"),
    INVALID_GLOB("exclude contains an invalid glob pattern", "exclude に無効なglobパターンが含まれています"),
    SINGLE_OBJECT("Expected a single JSON object", "単一のJSONオブジェクトを指定してください"),
    MALFORMED_OBJECT("Expected a single valid JSON object", "有効な単一のJSONオブジェクトを指定してください"),
    UNKNOWN_FIELD("Unknown configuration field; supported fields: policy, origin, exclude, reportUnknown",
        "不明な設定項目です。指定可能な項目: policy, origin, exclude, reportUnknown"),
    DUPLICATE_FIELD("Duplicate configuration field: {field}", "設定項目が重複しています: {field}"),
    STRING_REQUIRED("{field} must be a string", "{field} は文字列である必要があります"),
    TOO_LARGE("Expected a file no larger than 128 KiB", "128 KiB以下の設定ファイルを指定してください"),
    UNREADABLE("Unable to read the configuration", "設定ファイルを読み込めません");

    fun message(language: DiagnosticLanguage, field: String? = null): String =
        language.text(english, japanese).replace("{field}", safeField(field))

    private fun safeField(field: String?): String =
        field?.takeIf { it in setOf("policy", "origin", "exclude", "reportUnknown") } ?: "?"
}

class ConfigValidationException(
    val problem: ConfigProblem,
    val field: String? = null,
    internal val propertyIndex: Int? = null,
    internal val itemIndex: Int? = null
) : IllegalArgumentException(problem.message(DiagnosticLanguage.ENGLISH, field))

data class InspectorConfig(
    val policy: Policy,
    val origin: URI?,
    val excludes: List<PathMatcher>,
    val reportUnknown: Boolean,
    val adoption: Boolean = false
) {
    fun isExcluded(path: String): Boolean = excludes.any { it.matches(Path.of(path)) }

    companion object {
        private val defaultExcludes = listOf("node_modules/**", "vendor/**", "dist/**", "**/node_modules/**", "**/vendor/**", "**/dist/**")
        private val supportedFields = setOf("policy", "origin", "exclude", "reportUnknown")
        private fun matcher(pattern: String) = FileSystems.getDefault().getPathMatcher("glob:$pattern")
        private val defaultMatchers = defaultExcludes.map(::matcher)

        /** Default excluded folders apply to the entire project, even with nested configs. */
        fun isDefaultExcluded(projectRelativePath: Path): Boolean =
            defaultMatchers.any { it.matches(projectRelativePath) }

        fun adoption(): InspectorConfig = InspectorConfig(
            Policy.parse("script-src 'self'; style-src 'self'"), null,
            defaultMatchers, false, adoption = true
        )

        fun parse(json: String): InspectorConfig {
            val obj = parseObject(json)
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
            val excludes = obj.get("exclude")?.let { array ->
                checkField(array.isJsonArray, ConfigProblem.EXCLUDE_ARRAY, "exclude")
                array.asJsonArray.mapIndexed { index, it ->
                    if (!it.isJsonPrimitive || !it.asJsonPrimitive.isString) {
                        throw ConfigValidationException(ConfigProblem.EXCLUDE_STRING, "exclude", itemIndex = index)
                    }
                    it.asString
                }
            }.orEmpty()
            val reportUnknown = obj.get("reportUnknown")?.let {
                checkField(it.isJsonPrimitive && it.asJsonPrimitive.isBoolean, ConfigProblem.UNKNOWN_BOOLEAN, "reportUnknown")
                it.asBoolean
            } ?: false
            val matchers = defaultMatchers + excludes.mapIndexed { index, pattern ->
                try {
                    matcher(pattern)
                } catch (_: IllegalArgumentException) {
                    throw ConfigValidationException(ConfigProblem.INVALID_GLOB, "exclude", itemIndex = index)
                }
            }
            return InspectorConfig(policy, origin, matchers, reportUnknown)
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
                    if (name !in supportedFields) {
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
}
