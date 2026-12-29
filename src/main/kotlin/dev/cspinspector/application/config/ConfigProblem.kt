package dev.cspinspector.application.config

import dev.cspinspector.core.DiagnosticLanguage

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
