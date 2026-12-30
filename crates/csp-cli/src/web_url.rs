use csp_core::UrlParts;

pub(crate) fn parse_origin(value: &str) -> Option<UrlParts<'_>> {
    let url = parse_url(value)?;
    if !matches!(url.scheme, Some("http" | "https"))
        || url.host.is_none()
        || url.has_user_info
        || (!url.path.is_empty() && url.path != "/")
        || value.contains(['?', '#'])
        || url.port.is_some_and(|port| !(1..=65535).contains(&port))
    {
        return None;
    }
    Some(url)
}

/// Supports ASCII HTTP(S) authorities and straightforward paths. Browser-dependent
/// spellings are left unresolved so the core can report an unknown decision.
pub(crate) fn parse_url(value: &str) -> Option<UrlParts<'_>> {
    if !value.is_ascii()
        || value.bytes().any(|byte| {
            byte <= b' ' || matches!(byte, b'\\' | b'<' | b'>' | b'"' | b'`' | b'{' | b'}')
        })
    {
        return None;
    }
    let scheme = value
        .split(['/', '?', '#'])
        .next()?
        .split_once(':')
        .map(|(scheme, _)| scheme);
    if scheme.is_some_and(|scheme| {
        !scheme
            .as_bytes()
            .first()
            .is_some_and(u8::is_ascii_alphabetic)
            || !scheme
                .bytes()
                .all(|byte| byte.is_ascii_alphanumeric() || b"-+.".contains(&byte))
    }) {
        return None;
    }
    let remainder = scheme.map_or(value, |scheme| &value[scheme.len() + 1..]);
    let resource = remainder.split(['?', '#']).next()?;
    if resource.starts_with("///") {
        return None;
    }
    let authority = resource.strip_prefix("//");
    let (host, port, path) = if let Some(authority) = authority {
        let delimiter = authority.find('/').unwrap_or(authority.len());
        let (authority, path) = authority.split_at(delimiter);
        let (host, port) = match authority.rsplit_once(':') {
            Some((host, port)) if !port.is_empty() => (host, Some(port.parse::<i32>().ok()?)),
            Some(_) => return None,
            None => (authority, None),
        };
        if host.is_empty()
            || host.split('.').any(|label| {
                label.is_empty()
                    || label.starts_with('-')
                    || label.ends_with('-')
                    || !label
                        .bytes()
                        .all(|byte| byte.is_ascii_alphanumeric() || byte == b'-')
            })
        {
            return None;
        }
        if port.is_some_and(|port| !(1..=65535).contains(&port)) || !unambiguous_host(host) {
            return None;
        }
        (Some(host), port, path)
    } else {
        (None, None, resource)
    };
    if !valid_percent_escapes(path) {
        return None;
    }
    Some(UrlParts {
        scheme,
        host,
        port,
        path,
        has_authority: authority.is_some(),
        has_user_info: false,
    })
}

pub(crate) fn resolve_relative<'path>(
    raw: &UrlParts<'path>,
    origin: Option<&UrlParts<'path>>,
    resolved_path: &'path str,
) -> Option<UrlParts<'path>> {
    let origin = origin?;
    if raw.scheme.is_some()
        || raw.path.split('/').any(|part| {
            matches!(
                part.to_ascii_lowercase().as_str(),
                "." | ".." | "%2e" | "%2e%2e" | ".%2e" | "%2e."
            )
        })
        || resolved_path.contains("//")
    {
        return None;
    }
    Some(UrlParts {
        scheme: origin.scheme,
        host: raw.host.or(origin.host),
        port: if raw.has_authority {
            raw.port
        } else {
            origin.port
        },
        path: resolved_path,
        has_authority: true,
        has_user_info: raw.has_user_info,
    })
}

fn valid_percent_escapes(value: &str) -> bool {
    let mut bytes = value.bytes();
    while let Some(byte) = bytes.next() {
        if byte == b'%'
            && !(0..2).all(|_| bytes.next().is_some_and(|digit| digit.is_ascii_hexdigit()))
        {
            return false;
        }
    }
    true
}

fn unambiguous_host(host: &str) -> bool {
    let suffix = host.rsplit('.').next().unwrap_or_default();
    if !suffix.bytes().all(|byte| byte.is_ascii_digit())
        && !suffix
            .get(..2)
            .is_some_and(|prefix| prefix.eq_ignore_ascii_case("0x"))
    {
        return true;
    }
    let Ok(address) = host.parse::<std::net::Ipv4Addr>() else {
        return false;
    };
    address.to_string() == host
}
