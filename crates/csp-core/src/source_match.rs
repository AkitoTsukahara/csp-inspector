use crate::{
    source::{Port, Source},
    Policy, Verdict,
};

/// Structured URL facts produced by a host's URL parser. Ports are explicit when present.
pub struct UrlParts<'source> {
    pub scheme: Option<&'source str>,
    pub host: Option<&'source str>,
    pub port: Option<i32>,
    pub path: &'source str,
    pub has_authority: bool,
    pub has_user_info: bool,
}

impl UrlParts<'_> {
    pub(crate) fn effective_port(&self) -> i32 {
        self.port
            .unwrap_or_else(|| default_port(self.scheme.unwrap_or_default()))
    }
}

pub(crate) fn supported_connection(policy: &Policy<'_>, url: &UrlParts<'_>) -> bool {
    let Some((scheme, host)) = url.scheme.zip(url.host) else {
        return false;
    };
    (scheme.eq_ignore_ascii_case("https")
        || (scheme.eq_ignore_ascii_case("http")
            && policy.directive("upgrade-insecure-requests").is_none()))
        && !url.has_user_info
        && url.port.is_none_or(|port| (1..=65535).contains(&port))
        && supported_connection_host(host)
}

fn ipv4_number(host: &str) -> bool {
    let part = host.rsplit('.').next().unwrap_or_default();
    let hex = part
        .get(..2)
        .is_some_and(|prefix| prefix.eq_ignore_ascii_case("0x"));
    if hex {
        part[2..].bytes().all(|byte| byte.is_ascii_hexdigit())
    } else {
        !part.is_empty() && part.bytes().all(|byte| byte.is_ascii_digit())
    }
}

fn supported_connection_host(host: &str) -> bool {
    if host.contains(':') || host.ends_with('.') {
        return false;
    }
    if !ipv4_number(host) {
        return true;
    }
    let mut parts = host.split('.');
    parts.clone().count() == 4
        && parts.all(|part| {
            part.parse::<u8>()
                .is_ok_and(|number| part == number.to_string())
        })
}

pub(crate) fn match_source(
    source: &Source<'_>,
    policy: &Policy<'_>,
    origin: Option<&UrlParts<'_>>,
    url: &UrlParts<'_>,
    raw: &UrlParts<'_>,
    connection: bool,
) -> Verdict {
    let Some(scheme) = url.scheme else {
        return Verdict::Unknown;
    };
    let scheme = scheme.to_ascii_lowercase();
    match source {
        Source::Wildcard
            if scheme == "http"
                || scheme == "https"
                || origin
                    .and_then(|base| base.scheme)
                    .is_some_and(|base| base.eq_ignore_ascii_case(&scheme)) =>
        {
            Verdict::Allowed
        }
        Source::Wildcard if scheme == "data" && origin.is_some() => Verdict::Blocked,
        Source::Keyword("self") => match_self(origin, url, &scheme, connection),
        Source::Keyword(
            "none"
            | "unsafe-inline"
            | "unsafe-eval"
            | "wasm-unsafe-eval"
            | "unsafe-hashes"
            | "report-sample"
            | "strict-dynamic"
            | "inline-speculation-rules",
        )
        | Source::Nonce(..)
        | Source::Hash(..) => Verdict::Blocked,
        Source::Scheme(expected) => match_scheme(expected, &scheme),
        Source::Host {
            scheme: expected,
            name,
            port,
            path,
        } => {
            let host = HostSource {
                scheme: expected.as_deref(),
                name,
                port,
                path,
            };
            match_host(host, policy, origin, url, raw, &scheme, connection)
        }
        _ => Verdict::Unknown,
    }
}

fn match_self(
    origin: Option<&UrlParts<'_>>,
    url: &UrlParts<'_>,
    scheme: &str,
    connection: bool,
) -> Verdict {
    let Some(base) = origin else {
        return Verdict::Unknown;
    };
    let Some((base_host, url_host)) = base.host.zip(url.host) else {
        return Verdict::Blocked;
    };
    if connection && !supported_connection_host(base_host) {
        return Verdict::Unknown;
    }
    if !base_host.eq_ignore_ascii_case(url_host) {
        return Verdict::Blocked;
    }
    if base
        .scheme
        .is_some_and(|base_scheme| base_scheme.eq_ignore_ascii_case(scheme))
        && base.effective_port() == url.effective_port()
    {
        return Verdict::Allowed;
    }
    Verdict::Unknown
}

fn match_scheme(expected: &str, actual: &str) -> Verdict {
    match (expected, actual) {
        (expected, actual) if expected == actual => Verdict::Allowed,
        ("http", "https") | ("ws", "wss") => Verdict::Allowed,
        ("ws" | "wss", _) => Verdict::Unknown,
        _ => Verdict::Blocked,
    }
}

struct HostSource<'source> {
    scheme: Option<&'source str>,
    name: &'source str,
    port: &'source Port,
    path: &'source str,
}

fn match_host(
    source: HostSource<'_>,
    policy: &Policy<'_>,
    origin: Option<&UrlParts<'_>>,
    url: &UrlParts<'_>,
    raw: &UrlParts<'_>,
    scheme: &str,
    connection: bool,
) -> Verdict {
    let Some(host) = url.host else {
        return Verdict::Blocked;
    };
    let wildcard = source.name.starts_with('*');
    if wildcard && host.ends_with('.') {
        return Verdict::Unknown;
    }
    let host_matches = if source.name == "*" {
        true
    } else if let Some(suffix) = source.name.strip_prefix('*') {
        host.to_ascii_lowercase()
            .ends_with(&suffix.to_ascii_lowercase())
    } else {
        host.eq_ignore_ascii_case(source.name)
    };
    if !host_matches {
        return Verdict::Blocked;
    }
    if (scheme == "http" && policy.directive("upgrade-insecure-requests").is_some())
        || (wildcard && (!supported_connection_host(host) || ipv4_number(host)))
        || (connection && ipv4_number(source.name))
    {
        return Verdict::Unknown;
    }
    let Some(expected_scheme) = source
        .scheme
        .or_else(|| origin.and_then(|base| base.scheme))
    else {
        return Verdict::Unknown;
    };
    if !expected_scheme.eq_ignore_ascii_case(scheme) {
        return if expected_scheme.eq_ignore_ascii_case("http") && scheme == "https" {
            Verdict::Unknown
        } else {
            Verdict::Blocked
        };
    }
    let url_port = url.effective_port();
    let expected_port = match *source.port {
        Port::Default => default_port(scheme),
        Port::Any => url_port,
        Port::Exact(port) => port,
        Port::Unsupported => return Verdict::Unknown,
    };
    if expected_port != url_port {
        return Verdict::Blocked;
    }
    if source.path.is_empty() || source.path == "/" {
        return Verdict::Allowed;
    }
    // An origin supplies the host but not the document directory.
    if raw.scheme.is_none() && !raw.has_authority && !raw.path.starts_with('/') {
        return Verdict::Unknown;
    }
    match_path(source.path, url.path, raw)
}

fn match_path(expected: &str, actual: &str, raw: &UrlParts<'_>) -> Verdict {
    if !raw.path.is_ascii()
        || (raw.scheme.is_none() && raw.path.contains("//"))
        || raw
            .path
            .split('/')
            .any(|segment| matches!(decode_segment(segment).as_deref(), Some(b"." | b"..")))
    {
        return Verdict::Unknown;
    }
    let Some(expected_parts) = path_segments(expected) else {
        return Verdict::Unknown;
    };
    let actual = if actual.is_empty() { "/" } else { actual };
    let Some(actual_parts) = path_segments(actual) else {
        return Verdict::Unknown;
    };
    let matches = if expected.ends_with('/') {
        actual_parts.len() >= expected_parts.len()
            && actual_parts.starts_with(&expected_parts[..expected_parts.len() - 1])
    } else {
        actual_parts == expected_parts
    };
    if matches {
        Verdict::Allowed
    } else {
        Verdict::Blocked
    }
}

fn path_segments(path: &str) -> Option<Vec<Vec<u8>>> {
    path.split('/')
        .map(|segment| {
            if segment.as_bytes().windows(3).any(|escape| {
                escape[0] == b'%'
                    && escape_byte(&escape[1..])
                        .is_some_and(|byte| byte >= 0x80 || matches!(byte, b'/' | b'\\'))
            }) {
                return None;
            }
            decode_segment(segment)
        })
        .collect()
}

fn decode_segment(segment: &str) -> Option<Vec<u8>> {
    let mut source = segment.as_bytes();
    let mut output = Vec::with_capacity(source.len());
    while let Some((&head, rest)) = source.split_first() {
        source = rest;
        if head == b'%' {
            output.push(escape_byte(rest.get(..2)?)?);
            source = &rest[2..];
        } else {
            output.push(head);
        }
    }
    Some(output)
}

fn escape_byte(value: &[u8]) -> Option<u8> {
    let [high, low] = value else { return None };
    Some((char::from(*high).to_digit(16)? * 16 + char::from(*low).to_digit(16)?) as u8)
}

fn default_port(scheme: &str) -> i32 {
    if scheme.eq_ignore_ascii_case("http") || scheme.eq_ignore_ascii_case("ws") {
        80
    } else if scheme.eq_ignore_ascii_case("https") || scheme.eq_ignore_ascii_case("wss") {
        443
    } else {
        -1
    }
}
