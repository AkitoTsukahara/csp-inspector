use crate::{
    source::Source,
    source_match::{match_source, supported_connection},
    Decision, Policy, Reason, UrlParts, Verdict,
};

#[derive(Clone, Copy, PartialEq, Eq)]
pub enum ExternalKind {
    Script,
    Style,
    Image,
    Frame,
    Connect,
}

impl ExternalKind {
    fn fallbacks(self) -> &'static [&'static str] {
        match self {
            Self::Script => &["script-src-elem", "script-src", "default-src"],
            Self::Style => &["style-src-elem", "style-src", "default-src"],
            Self::Image => &["img-src", "default-src"],
            Self::Frame => &["frame-src", "child-src", "default-src"],
            Self::Connect => &["connect-src", "default-src"],
        }
    }
}

/// Raw and resolved URL facts must describe the same literal. The host parses and resolves them
/// against the configured origin. An absent raw URL represents a parse failure.
pub struct ExternalObservation<'source> {
    pub kind: ExternalKind,
    pub literal: &'source str,
    pub raw: Option<UrlParts<'source>>,
    pub resolved: Option<UrlParts<'source>>,
    pub nonce: Option<&'source str>,
    pub has_nonce: bool,
    pub has_integrity: bool,
    pub base_may_differ: bool,
    pub dynamic: bool,
    pub parser_inserted_classic: bool,
}

pub fn evaluate_external(
    policy: &Policy<'_>,
    origin: Option<&UrlParts<'_>>,
    observation: &ExternalObservation<'_>,
) -> Decision {
    let Some((name, directive)) = policy.effective(observation.kind.fallbacks()) else {
        return Decision::unrestricted();
    };
    let decision = |verdict, reason| Decision {
        verdict,
        directive: Some(name),
        reason,
    };
    let unknown = |reason| decision(Verdict::Unknown, reason);

    let connection = observation.kind == ExternalKind::Connect;
    if observation.dynamic {
        return unknown(if connection {
            Reason::FetchUrl
        } else {
            Reason::DynamicUrl
        });
    }
    let script = observation.kind == ExternalKind::Script;
    let strict_dynamic = script && directive.has("'strict-dynamic'");
    let mut nonces = directive
        .entries
        .iter()
        .filter_map(|entry| match entry.expression {
            Source::Nonce(nonce) => Some(nonce),
            _ => None,
        })
        .peekable();
    let has_nonces = nonces.peek().is_some();
    let style = observation.kind == ExternalKind::Style;
    if (script || style) && nonces.any(|nonce| Some(nonce) == observation.nonce) {
        let reason = if script {
            Reason::ScriptNonce
        } else {
            Reason::StyleNonce
        };
        return decision(Verdict::Allowed, reason);
    }
    if (script || style)
        && observation.has_nonce
        && has_nonces
        && (observation.nonce.is_none()
            || (script && (!strict_dynamic || !observation.parser_inserted_classic)))
    {
        return unknown(Reason::Nonce);
    }
    if script
        && observation.has_integrity
        && directive
            .entries
            .iter()
            .any(|entry| matches!(entry.expression, Source::Hash(..)))
    {
        return unknown(Reason::Integrity);
    }
    if strict_dynamic && !observation.parser_inserted_classic {
        return unknown(Reason::StrictDynamic);
    }
    let Some(raw) = &observation.raw else {
        return unknown(Reason::BrowserUrl);
    };
    if connection && !supported_connection(policy, raw) {
        return unknown(Reason::FetchUrl);
    }
    if raw.scheme.is_none() && observation.base_may_differ {
        return unknown(Reason::DocumentBase);
    }
    if strict_dynamic {
        if !supported_parser_inserted_url(observation.literal.trim(), raw) {
            return unknown(Reason::BrowserUrl);
        }
        return decision(Verdict::Blocked, Reason::ParserInsertedScriptBlocked);
    }
    let url = if raw.scheme.is_some() {
        raw
    } else {
        if origin.is_none() {
            return unknown(Reason::MissingOrigin);
        }
        let Some(resolved) = &observation.resolved else {
            return unknown(Reason::BrowserUrl);
        };
        resolved
    };
    let Some(scheme) = url.scheme.map(str::to_ascii_lowercase) else {
        return unknown(Reason::BrowserUrl);
    };
    match scheme.as_str() {
        "http" | "https" | "ws" | "wss" if url.host.is_none() => {
            return unknown(Reason::BrowserUrl)
        }
        "javascript" => return unknown(Reason::JavaScriptUrl),
        "blob" | "filesystem" => return unknown(Reason::ObjectUrl),
        _ => {}
    }

    let mut unknown_self = false;
    let mut unknown_other = false;
    for entry in &directive.entries {
        match match_source(&entry.expression, policy, origin, url, raw, connection) {
            Verdict::Allowed => return decision(Verdict::Allowed, Reason::UrlAllowed),
            Verdict::Unknown if entry.text.eq_ignore_ascii_case("'self'") => unknown_self = true,
            Verdict::Unknown => unknown_other = true,
            Verdict::Blocked => {}
        }
    }
    if unknown_other || unknown_self {
        return unknown(if unknown_other || origin.is_some() {
            Reason::SourceExpression
        } else {
            Reason::MissingOrigin
        });
    }
    decision(Verdict::Blocked, Reason::UrlBlocked)
}

fn supported_parser_inserted_url(text: &str, raw: &UrlParts<'_>) -> bool {
    !text.is_empty()
        && !text.starts_with("///")
        && !text.contains('\\')
        && raw.scheme.is_none_or(|scheme| {
            (scheme.eq_ignore_ascii_case("http") || scheme.eq_ignore_ascii_case("https"))
                && raw.host.is_some()
        })
        && (!raw.has_authority
            || (raw.host.is_some()
                && !raw.has_user_info
                && raw.port.is_none_or(|port| (1..=65535).contains(&port))))
}
