pub(crate) const KNOWN_KEYWORDS: [&str; 16] = [
    "self",
    "none",
    "unsafe-inline",
    "unsafe-eval",
    "wasm-unsafe-eval",
    "unsafe-hashes",
    "report-sample",
    "strict-dynamic",
    "inline-speculation-rules",
    "trusted-types-eval",
    "unsafe-allow-redirects",
    "report-sha256",
    "report-sha384",
    "report-sha512",
    "unsafe-webtransport-hashes",
    "script",
];

#[derive(Debug, Eq, PartialEq)]
pub(crate) enum Source<'policy> {
    Wildcard,
    Keyword(&'static str),
    Nonce(&'policy str),
    Hash(HashAlgorithm, &'policy str),
    Scheme(String),
    Host {
        scheme: Option<String>,
        name: &'policy str,
        port: Port,
        path: &'policy str,
    },
    Unsupported,
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum HashAlgorithm {
    Sha256,
    Sha384,
    Sha512,
}

#[derive(Debug, Eq, PartialEq)]
pub(crate) enum Port {
    Default,
    Any,
    Exact(i32),
    Unsupported,
}

#[derive(Debug, Eq, PartialEq)]
pub(crate) struct SourceEntry<'policy> {
    pub text: &'policy str,
    pub expression: Source<'policy>,
    pub possibly_unquoted: bool,
    pub looks_like_authorization: bool,
}

impl<'policy> SourceEntry<'policy> {
    pub fn parse(text: &'policy str) -> Self {
        let lower = text.to_ascii_lowercase();
        let unquoted = !text.starts_with('\'') && !text.ends_with('\'');
        Self {
            text,
            expression: expression(text, &lower),
            possibly_unquoted: unquoted
                && ((lower != "script" && KNOWN_KEYWORDS.contains(&lower.as_str()))
                    || authorization(text).is_some()),
            looks_like_authorization: ["'nonce-", "'sha256-", "'sha384-", "'sha512-"]
                .into_iter()
                .any(|prefix| lower.starts_with(prefix)),
        }
    }
}

fn expression<'policy>(text: &'policy str, lower: &str) -> Source<'policy> {
    if text == "*" {
        return Source::Wildcard;
    }
    if let Some(inner) = text
        .strip_prefix('\'')
        .and_then(|value| value.strip_suffix('\''))
    {
        let word = &lower[1..lower.len() - 1];
        if let Some(keyword) = KNOWN_KEYWORDS
            .into_iter()
            .find(|candidate| *candidate == word)
        {
            return Source::Keyword(keyword);
        }
        if let Some(source) = authorization(inner) {
            return source;
        }
    }
    if let Some(protocol) = lower.strip_suffix(':') {
        if valid_scheme(protocol) {
            return Source::Scheme(protocol.to_owned());
        }
    }
    host_source(text, lower).unwrap_or(Source::Unsupported)
}

fn authorization(text: &str) -> Option<Source<'_>> {
    let (kind, digest) = text.split_once('-')?;
    if !valid_base64_value(digest) {
        return None;
    }
    match kind.to_ascii_lowercase().as_str() {
        "nonce" => Some(Source::Nonce(digest)),
        "sha256" => Some(Source::Hash(HashAlgorithm::Sha256, digest)),
        "sha384" => Some(Source::Hash(HashAlgorithm::Sha384, digest)),
        "sha512" => Some(Source::Hash(HashAlgorithm::Sha512, digest)),
        _ => None,
    }
}

fn valid_base64_value(value: &str) -> bool {
    let core = value.trim_end_matches('=');
    !core.is_empty()
        && value.len() - core.len() <= 2
        && core
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || matches!(b, b'+' | b'/' | b'_' | b'-'))
}

fn valid_scheme(scheme: &str) -> bool {
    let mut bytes = scheme.bytes();
    matches!(bytes.next(), Some(first) if first.is_ascii_alphabetic())
        && bytes.all(|b| b.is_ascii_alphanumeric() || matches!(b, b'+' | b'-' | b'.'))
}

fn host_source<'policy>(text: &'policy str, lower: &str) -> Option<Source<'policy>> {
    let protocol = ["http", "https"].into_iter().find(|protocol| {
        lower
            .strip_prefix(protocol)
            .is_some_and(|tail| tail.starts_with("://"))
    });
    let suffix = protocol.map_or(text, |scheme| &text[scheme.len() + 3..]);
    let boundary = suffix.find('/').unwrap_or(suffix.len());
    let (authority, path) = suffix.split_at(boundary);
    let (name, port) = match authority.rsplit_once(':') {
        None => (authority, Port::Default),
        Some((name, "*")) => (name, Port::Any),
        Some((name, value)) if !value.is_empty() && value.bytes().all(|b| b.is_ascii_digit()) => {
            (name, value.parse().map_or(Port::Unsupported, Port::Exact))
        }
        _ => return None,
    };
    if !valid_host(name) || !valid_path(path) {
        return None;
    }
    Some(Source::Host {
        scheme: protocol.map(str::to_owned),
        name,
        port,
        path,
    })
}

fn valid_host(host: &str) -> bool {
    if host == "*" {
        return true;
    }
    let base = host.strip_prefix("*.").unwrap_or(host);
    base.strip_suffix('.')
        .unwrap_or(base)
        .split('.')
        .all(|label| {
            !label.is_empty()
                && label
                    .bytes()
                    .all(|b| b.is_ascii_alphanumeric() || b == b'-')
        })
}

fn valid_path(path: &str) -> bool {
    if path.starts_with("//") {
        return false;
    }
    let mut bytes = path.bytes();
    while let Some(b) = bytes.next() {
        if b == b'%' {
            if !(0..2).all(|_| bytes.next().is_some_and(|value| value.is_ascii_hexdigit())) {
                return false;
            }
        } else if !b.is_ascii_alphanumeric() && !b"/._~!$&'()*+=:@-".contains(&b) {
            return false;
        }
    }
    true
}
