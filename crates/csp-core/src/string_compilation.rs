use crate::Policy;

pub(crate) const EVAL_FALLBACK: [&str; 2] = ["script-src", "default-src"];

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum Verdict {
    Allowed,
    Blocked,
    Unknown,
}

impl Verdict {
    pub fn code(self) -> &'static str {
        match self {
            Self::Allowed => "ALLOWED",
            Self::Blocked => "BLOCKED",
            Self::Unknown => "UNKNOWN",
        }
    }
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum Reason {
    NoDirective,
    StringEvaluationAllowed,
    StringEvaluationBlocked,
    StringEvaluation,
    TrustedTypes,
    InlineNonce,
    InlineHash,
    UnsafeInline,
    Nonce,
    Hash,
    RenderedMarkup,
    StrictDynamic,
    NoInlineSource,
    InlineBlocked,
    MissingOrigin,
    DocumentBase,
    DynamicUrl,
    Integrity,
    BrowserUrl,
    FetchUrl,
    JavaScriptUrl,
    ObjectUrl,
    SourceExpression,
    ScriptNonce,
    StyleNonce,
    ParserInsertedScriptBlocked,
    UrlAllowed,
    UrlBlocked,
}

impl Reason {
    pub fn code(self) -> &'static str {
        match self {
            Self::NoDirective => "NO_DIRECTIVE",
            Self::StringEvaluationAllowed => "STRING_EVALUATION_ALLOWED",
            Self::StringEvaluationBlocked => "STRING_EVALUATION_BLOCKED",
            Self::StringEvaluation => "STRING_EVALUATION",
            Self::TrustedTypes => "TRUSTED_TYPES",
            Self::InlineNonce => "INLINE_NONCE",
            Self::InlineHash => "INLINE_HASH",
            Self::UnsafeInline => "UNSAFE_INLINE",
            Self::Nonce => "NONCE",
            Self::Hash => "HASH",
            Self::RenderedMarkup => "RENDERED_MARKUP",
            Self::StrictDynamic => "STRICT_DYNAMIC",
            Self::NoInlineSource => "NO_INLINE_SOURCE",
            Self::InlineBlocked => "INLINE_BLOCKED",
            Self::MissingOrigin => "MISSING_ORIGIN",
            Self::DocumentBase => "DOCUMENT_BASE",
            Self::DynamicUrl => "DYNAMIC_URL",
            Self::Integrity => "INTEGRITY",
            Self::BrowserUrl => "BROWSER_URL",
            Self::FetchUrl => "FETCH_URL",
            Self::JavaScriptUrl => "JAVASCRIPT_URL",
            Self::ObjectUrl => "OBJECT_URL",
            Self::SourceExpression => "SOURCE_EXPRESSION",
            Self::ScriptNonce => "SCRIPT_NONCE",
            Self::StyleNonce => "STYLE_NONCE",
            Self::ParserInsertedScriptBlocked => "PARSER_INSERTED_SCRIPT_BLOCKED",
            Self::UrlAllowed => "URL_ALLOWED",
            Self::UrlBlocked => "URL_BLOCKED",
        }
    }
}

#[derive(Debug, Eq, PartialEq)]
pub struct Decision {
    pub verdict: Verdict,
    pub directive: Option<&'static str>,
    pub reason: Reason,
}

impl Decision {
    pub(crate) fn unrestricted() -> Self {
        Self {
            verdict: Verdict::Allowed,
            directive: None,
            reason: Reason::NoDirective,
        }
    }
}

/// Evaluates a direct string-compilation observation. The adapter determines whether the call
/// refers to a supported built-in and whether the value may be dynamic.
pub fn evaluate_string_compilation(policy: &Policy<'_>, dynamic: bool) -> Decision {
    let Some((name, directive)) = policy.effective(&EVAL_FALLBACK) else {
        return Decision::unrestricted();
    };

    let (verdict, reason) = if directive.has("'unsafe-eval'") {
        (Verdict::Allowed, Reason::StringEvaluationAllowed)
    } else if dynamic {
        (Verdict::Unknown, Reason::StringEvaluation)
    } else if directive.has("'trusted-types-eval'")
        && policy
            .directive("require-trusted-types-for")
            .is_some_and(|d| d.has("'script'"))
    {
        (Verdict::Unknown, Reason::TrustedTypes)
    } else {
        (Verdict::Blocked, Reason::StringEvaluationBlocked)
    };

    Decision {
        verdict,
        directive: Some(name),
        reason,
    }
}
