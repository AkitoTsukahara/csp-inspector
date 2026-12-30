use crate::source::Source;
use crate::string_compilation::EVAL_FALLBACK;
use crate::Policy;
use std::{collections::HashSet, ops::Range};

const SOURCE_LISTS: &[&str] = &[
    "base-uri",
    "child-src",
    "connect-src",
    "default-src",
    "font-src",
    "form-action",
    "frame-ancestors",
    "frame-src",
    "img-src",
    "manifest-src",
    "media-src",
    "object-src",
    "script-src",
    "script-src-attr",
    "script-src-elem",
    "style-src",
    "style-src-attr",
    "style-src-elem",
    "worker-src",
];
const OTHER_DIRECTIVES: &[&str] = &[
    "report-to",
    "report-uri",
    "require-trusted-types-for",
    "sandbox",
    "trusted-types",
    "upgrade-insecure-requests",
];
const INLINE_FALLBACKS: [[&str; 3]; 2] = [
    ["script-src-elem", "script-src", "default-src"],
    ["script-src-attr", "script-src", "default-src"],
];

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum PolicyFindingKind {
    Configuration,
    Review,
    Unknown,
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum PolicyRule {
    Duplicate,
    MixedNone,
    UnsafeEval,
    UnsafeInline,
    MissingBaseUri,
    MissingFrameAncestors,
    PossibleDirectiveTypo,
    PossibleUnquotedSource,
}

impl PolicyRule {
    pub fn id(self) -> &'static str {
        match self {
            Self::Duplicate => "CSPP001",
            Self::MixedNone => "CSPP002",
            Self::UnsafeEval => "CSPP003",
            Self::UnsafeInline => "CSPP004",
            Self::MissingBaseUri => "CSPP005",
            Self::MissingFrameAncestors => "CSPP006",
            Self::PossibleDirectiveTypo => "CSPP007",
            Self::PossibleUnquotedSource => "CSPP008",
        }
    }
}

#[derive(Debug, Eq, PartialEq)]
pub struct PolicyFinding {
    pub rule: PolicyRule,
    pub kind: PolicyFindingKind,
    pub directive: &'static str,
    pub range: Option<Range<usize>>,
}

pub fn inspect_policy(policy: &Policy<'_>) -> Vec<PolicyFinding> {
    use PolicyFindingKind::{Configuration, Review, Unknown};
    use PolicyRule::*;

    let eval = effective(policy, EVAL_FALLBACK);
    let inline: Vec<_> = INLINE_FALLBACKS
        .into_iter()
        .filter_map(|list| effective(policy, list))
        .collect();
    let known = SOURCE_LISTS.iter().chain(OTHER_DIRECTIVES).copied();
    let mut findings = Vec::new();
    let mut seen = HashSet::new();
    for location in policy.locations() {
        let configured = location.name.as_str();
        let Some(name) = known.clone().find(|known_name| *known_name == configured) else {
            let mut matches = known
                .clone()
                .filter(|candidate| one_edit_away(configured, candidate));
            if let (Some(suggestion), None) = (matches.next(), matches.next()) {
                findings.push(finding(
                    PossibleDirectiveTypo,
                    Review,
                    suggestion,
                    &location.name_range,
                ));
            }
            continue;
        };
        if !seen.insert(name) {
            findings.push(finding(
                Duplicate,
                Configuration,
                name,
                &location.name_range,
            ));
            continue;
        }

        let directive = policy
            .directive(name)
            .expect("recognized directive occurrence");
        if SOURCE_LISTS.contains(&name) {
            for (entry, range) in directive.entries.iter().zip(&location.source_ranges) {
                if entry.possibly_unquoted {
                    findings.push(finding(PossibleUnquotedSource, Review, name, range));
                }
            }
            if directive.has("'none'")
                && directive
                    .sources()
                    .iter()
                    .any(|src| !src.eq_ignore_ascii_case("'none'"))
            {
                findings.push(finding(
                    MixedNone,
                    Configuration,
                    name,
                    &location.name_range,
                ));
            }
        }
        if Some(name) == eval && directive.has("'unsafe-eval'") {
            findings.push(finding(UnsafeEval, Review, name, &location.name_range));
        }
        if inline.contains(&name)
            && directive.has("'unsafe-inline'")
            && !directive.has("'strict-dynamic'")
            && !directive
                .entries
                .iter()
                .any(|entry| matches!(entry.expression, Source::Nonce(_) | Source::Hash(_, _)))
        {
            let kind = if directive
                .entries
                .iter()
                .any(|entry| entry.looks_like_authorization)
            {
                Unknown
            } else {
                Review
            };
            findings.push(finding(UnsafeInline, kind, name, &location.name_range));
        }
    }

    for (name, rule) in [
        ("base-uri", MissingBaseUri),
        ("frame-ancestors", MissingFrameAncestors),
    ] {
        if policy.directive(name).is_none() {
            findings.push(PolicyFinding {
                rule,
                kind: Review,
                directive: name,
                range: None,
            });
        }
    }
    findings
}

fn effective<const N: usize>(
    policy: &Policy<'_>,
    names: [&'static str; N],
) -> Option<&'static str> {
    names
        .into_iter()
        .find(|name| policy.directive(name).is_some())
}

fn finding(
    rule: PolicyRule,
    kind: PolicyFindingKind,
    directive: &'static str,
    range: &Range<usize>,
) -> PolicyFinding {
    PolicyFinding {
        rule,
        kind,
        directive,
        range: Some(range.clone()),
    }
}

fn one_edit_away(a: &str, b: &str) -> bool {
    let (short, long) = if a.len() <= b.len() {
        (a.as_bytes(), b.as_bytes())
    } else {
        (b.as_bytes(), a.as_bytes())
    };
    let common = short
        .iter()
        .zip(long)
        .take_while(|(left, right)| left == right)
        .count();
    match long.len() - short.len() {
        1 => short[common..] == long[common + 1..],
        0 if common < short.len() => {
            short[common + 1..] == long[common + 1..]
                || (common + 1 < short.len()
                    && short[common] == long[common + 1]
                    && short[common + 1] == long[common]
                    && short[common + 2..] == long[common + 2..])
        }
        _ => false,
    }
}
