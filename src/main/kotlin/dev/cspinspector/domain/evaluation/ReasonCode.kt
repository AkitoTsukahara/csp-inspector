package dev.cspinspector.domain.evaluation

sealed interface ReasonCode

enum class EvaluationReason : ReasonCode {
    NO_DIRECTIVE,
    STRING_EVALUATION_ALLOWED,
    STRING_EVALUATION_BLOCKED,
    INLINE_NONCE,
    INLINE_HASH,
    UNSAFE_INLINE,
    NO_INLINE_SOURCE,
    INLINE_BLOCKED,
    SCRIPT_NONCE,
    PARSER_INSERTED_SCRIPT_BLOCKED,
    URL_ALLOWED,
    URL_BLOCKED,
    STYLE_NONCE
}
