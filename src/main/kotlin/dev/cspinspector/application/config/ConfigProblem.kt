package dev.cspinspector.application.config

const val CONFIG_FILENAME = "csp-inspector.json"
internal const val INCLUDE_DEFAULT_EXCLUDED = "includeDefaultExcluded"
internal const val ACCEPTED_FINDINGS = "acceptedFindings"
internal val CONFIG_FIELDS = setOf("policy", "origin", "exclude", "reportUnknown", INCLUDE_DEFAULT_EXCLUDED, ACCEPTED_FINDINGS)
internal const val MAX_CONFIG_BYTES = 128 * 1024

/** Stable configuration errors. */
enum class ConfigProblem {
    POLICY_REQUIRED,
    PROJECT_ROOT_ONLY,
    INVALID_POLICY,
    INVALID_ORIGIN,
    EXCLUDE_ARRAY,
    EXCLUDE_STRING,
    UNKNOWN_BOOLEAN,
    INVALID_GLOB,
    INVALID_ACCEPTANCE,
    SINGLE_OBJECT,
    MALFORMED_OBJECT,
    UNKNOWN_FIELD,
    DUPLICATE_FIELD,
    STRING_REQUIRED,
    TOO_LARGE,
    UNREADABLE,
}
