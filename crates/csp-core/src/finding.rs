use crate::Verdict;

/// Identifiers shared by editor, batch scan, and consumers of exported results.
#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum Rule {
    InlineScript,
    InlineEventHandler,
    JavaScriptUrl,
    EvalCall,
    FunctionConstructor,
    StringTimer,
    InlineStyle,
    StyleAttribute,
    ExternalScript,
    ExternalStylesheet,
    ImageUrl,
    FrameUrl,
    FetchUrl,
}

impl Rule {
    pub const ALL: [Self; 13] = [
        Self::InlineScript,
        Self::InlineEventHandler,
        Self::JavaScriptUrl,
        Self::EvalCall,
        Self::FunctionConstructor,
        Self::StringTimer,
        Self::InlineStyle,
        Self::StyleAttribute,
        Self::ExternalScript,
        Self::ExternalStylesheet,
        Self::ImageUrl,
        Self::FrameUrl,
        Self::FetchUrl,
    ];

    pub const fn id(self) -> &'static str {
        match self {
            Self::InlineScript => "CSP001",
            Self::InlineEventHandler => "CSP002",
            Self::JavaScriptUrl => "CSP003",
            Self::EvalCall => "CSP004",
            Self::FunctionConstructor => "CSP005",
            Self::StringTimer => "CSP006",
            Self::InlineStyle => "CSP007",
            Self::StyleAttribute => "CSP008",
            Self::ExternalScript => "CSP009",
            Self::ExternalStylesheet => "CSP010",
            Self::ImageUrl => "CSP011",
            Self::FrameUrl => "CSP013",
            Self::FetchUrl => "CSP014",
        }
    }
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum FindingDisposition {
    Blocked,
    Adoption,
    Unknown { hidden: bool },
}

/// Classifies a decision after the host has determined that the observation is in scope.
pub fn classify_finding(
    verdict: Verdict,
    adoption: bool,
    report_unknown: bool,
) -> Option<FindingDisposition> {
    match verdict {
        Verdict::Allowed => None,
        Verdict::Blocked if adoption => Some(FindingDisposition::Adoption),
        Verdict::Blocked => Some(FindingDisposition::Blocked),
        Verdict::Unknown => Some(FindingDisposition::Unknown {
            hidden: !report_unknown,
        }),
    }
}
