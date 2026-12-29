package dev.cspinspector.application.config

const val CONFIG_FILENAME = "csp-inspector.json"
internal const val MAX_CONFIG_BYTES = 128 * 1024

/** Stable configuration errors. */
enum class ConfigProblem {
    POLICY_REQUIRED,
    INVALID_POLICY,
    INVALID_ORIGIN,
    EXCLUDE_ARRAY,
    EXCLUDE_STRING,
    UNKNOWN_BOOLEAN,
    INVALID_GLOB,
    SINGLE_OBJECT,
    MALFORMED_OBJECT,
    UNKNOWN_FIELD,
    DUPLICATE_FIELD,
    STRING_REQUIRED,
    TOO_LARGE,
    UNREADABLE,
}
