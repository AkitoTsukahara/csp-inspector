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
}

impl Reason {
    pub fn code(self) -> &'static str {
        match self {
            Self::NoDirective => "NO_DIRECTIVE",
            Self::StringEvaluationAllowed => "STRING_EVALUATION_ALLOWED",
            Self::StringEvaluationBlocked => "STRING_EVALUATION_BLOCKED",
            Self::StringEvaluation => "STRING_EVALUATION",
            Self::TrustedTypes => "TRUSTED_TYPES",
        }
    }
}

#[derive(Debug, Eq, PartialEq)]
pub struct Decision {
    pub verdict: Verdict,
    pub directive: Option<&'static str>,
    pub reason: Reason,
}

/// Evaluates a direct string-compilation observation. The adapter determines whether the call
/// refers to a supported built-in and whether the value may be dynamic.
pub fn evaluate_string_compilation(policy: &Policy<'_>, dynamic: bool) -> Decision {
    let Some((name, directive)) = EVAL_FALLBACK
        .into_iter()
        .find_map(|name| policy.directive(name).map(|directive| (name, directive)))
    else {
        return Decision {
            verdict: Verdict::Allowed,
            directive: None,
            reason: Reason::NoDirective,
        };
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
