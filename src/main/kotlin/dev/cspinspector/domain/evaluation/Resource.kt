package dev.cspinspector.domain.evaluation

enum class Verdict { ALLOWED, BLOCKED, UNKNOWN }

enum class ResourceKind(val fallback: List<String>) {
    SCRIPT_ELEMENT(listOf("script-src-elem", "script-src", "default-src")),
    SCRIPT_ATTRIBUTE(listOf("script-src-attr", "script-src", "default-src")),
    STYLE_ELEMENT(listOf("style-src-elem", "style-src", "default-src")),
    STYLE_ATTRIBUTE(listOf("style-src-attr", "style-src", "default-src")),
    JAVASCRIPT_URL(listOf("script-src-elem", "script-src", "default-src")),
    EVAL(listOf("script-src", "default-src")),
    IMAGE(listOf("img-src", "default-src")),
    FRAME(listOf("frame-src", "child-src", "default-src")),
    CONNECT(listOf("connect-src", "default-src"));

    val isAttribute: Boolean
        get() = this == SCRIPT_ATTRIBUTE || this == STYLE_ATTRIBUTE || this == JAVASCRIPT_URL
    val isScript: Boolean
        get() = this == SCRIPT_ELEMENT || this == SCRIPT_ATTRIBUTE || this == JAVASCRIPT_URL || this == EVAL
}

data class Decision(val verdict: Verdict, val directive: String?, val reason: ReasonCode) {
    val unknownReason: UnknownReason?
        get() = reason as? UnknownReason
}

sealed interface CspResource

data class InlineResource(
    val kind: ResourceKind,
    /** Exact rendered text only; null if not known. */
    val text: String? = null,
    /** Literal nonce only; null if absent or dynamically generated. */
    val nonce: String? = null,
    val hasNonce: Boolean = nonce != null,
    val dynamic: Boolean = false
) : CspResource

data class ExternalResource(
    val kind: ResourceKind,
    val url: String,
    val nonce: String? = null,
    val hasNonce: Boolean = nonce != null,
    val hasIntegrity: Boolean = false,
    val baseMayDiffer: Boolean = false,
    val dynamic: Boolean = false,
    /** A classic script in static markup parsed as an HTML document. */
    val parserInsertedClassic: Boolean = false
) : CspResource
