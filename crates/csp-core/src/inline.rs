use crate::{source::Source, Decision, HashAlgorithm, Policy, Reason, Verdict};

#[derive(Clone, Copy)]
pub enum InlineKind {
    ScriptElement,
    ScriptAttribute,
    StyleElement,
    StyleAttribute,
    JavaScriptUrl,
}

impl InlineKind {
    fn fallbacks(self) -> [&'static str; 3] {
        match self {
            Self::ScriptElement | Self::JavaScriptUrl => {
                ["script-src-elem", "script-src", "default-src"]
            }
            Self::ScriptAttribute => ["script-src-attr", "script-src", "default-src"],
            Self::StyleElement => ["style-src-elem", "style-src", "default-src"],
            Self::StyleAttribute => ["style-src-attr", "style-src", "default-src"],
        }
    }

    fn is_attribute(self) -> bool {
        matches!(
            self,
            Self::ScriptAttribute | Self::StyleAttribute | Self::JavaScriptUrl
        )
    }

    fn is_script(self) -> bool {
        matches!(
            self,
            Self::ScriptElement | Self::ScriptAttribute | Self::JavaScriptUrl
        )
    }
}

pub struct InlineObservation<'source> {
    pub kind: InlineKind,
    /// Exact rendered text when available.
    pub text: Option<&'source str>,
    /// A literal nonce when available. Set `has_nonce` for an unresolved nonce attribute.
    pub nonce: Option<&'source str>,
    pub has_nonce: bool,
    pub dynamic: bool,
}

/// Checks an inline resource using a local digest provider. The provider receives rendered UTF-8
/// text with LF line endings and the encoded policy digest. It returns `None` if unavailable.
pub fn evaluate_inline(
    policy: &Policy<'_>,
    observation: InlineObservation<'_>,
    mut hash_matches: impl FnMut(HashAlgorithm, &str, &str) -> Option<bool>,
) -> Decision {
    let Some((name, directive)) = policy.effective(&observation.kind.fallbacks()) else {
        return Decision::unrestricted();
    };
    let decision = |verdict, reason| Decision {
        verdict,
        directive: Some(name),
        reason,
    };
    let mut nonces = directive
        .entries
        .iter()
        .filter_map(|entry| match entry.expression {
            Source::Nonce(nonce) => Some(nonce),
            _ => None,
        })
        .peekable();
    let mut hashes = directive
        .entries
        .iter()
        .filter_map(|entry| match entry.expression {
            Source::Hash(algorithm, digest) => Some((algorithm, digest)),
            _ => None,
        })
        .peekable();
    let has_nonces = nonces.peek().is_some();
    let has_hashes = hashes.peek().is_some();
    let attribute = observation.kind.is_attribute();
    let strict_dynamic = observation.kind.is_script() && directive.has("'strict-dynamic'");
    if !attribute && nonces.any(|nonce| Some(nonce) == observation.nonce) {
        return decision(Verdict::Allowed, Reason::InlineNonce);
    }

    let mut unresolved_hash = false;
    if has_hashes && (!attribute || directive.has("'unsafe-hashes'")) {
        if let Some(text) = observation.text.filter(|_| !observation.dynamic) {
            let normalized = text
                .contains('\r')
                .then(|| text.replace("\r\n", "\n").replace('\r', "\n"));
            let rendered = normalized.as_deref().unwrap_or(text);
            for (algorithm, digest) in hashes {
                match hash_matches(algorithm, rendered, digest) {
                    Some(true) => return decision(Verdict::Allowed, Reason::InlineHash),
                    None => unresolved_hash = true,
                    Some(false) => {}
                }
            }
        } else {
            unresolved_hash = true;
        }
    }
    if directive.has("'unsafe-inline'") && !has_nonces && !has_hashes && !strict_dynamic {
        return decision(Verdict::Allowed, Reason::UnsafeInline);
    }
    if !attribute
        && has_nonces
        && observation.has_nonce
        && (observation.nonce.is_none() || observation.dynamic)
    {
        return decision(Verdict::Unknown, Reason::Nonce);
    }
    if unresolved_hash {
        return decision(Verdict::Unknown, Reason::Hash);
    }
    if observation.dynamic {
        return decision(Verdict::Unknown, Reason::RenderedMarkup);
    }
    if strict_dynamic {
        return decision(Verdict::Unknown, Reason::StrictDynamic);
    }
    if directive.has("'report-sample'")
        && observation.text.is_none()
        && directive.sources().len() == 1
    {
        return decision(Verdict::Blocked, Reason::NoInlineSource);
    }
    decision(Verdict::Blocked, Reason::InlineBlocked)
}
