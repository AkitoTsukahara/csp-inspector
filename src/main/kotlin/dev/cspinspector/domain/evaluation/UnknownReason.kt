package dev.cspinspector.domain.evaluation

/** A fixed explanation and next check, independent of the source and policy values. */
enum class UnknownReason : ReasonCode {
    MISSING_ORIGIN,
    DOCUMENT_BASE,
    DYNAMIC_URL,
    RENDERED_MARKUP,
    NONCE,
    HASH,
    STRICT_DYNAMIC,
    INTEGRITY,
    STRING_EVALUATION,
    TRUSTED_TYPES,
    BROWSER_URL,
    FETCH_URL,
    JAVASCRIPT_URL,
    OBJECT_URL,
    SOURCE_EXPRESSION
}
