use crate::{encode_decision, MAX_POLICY_BYTES};
use csp_core::{evaluate_external, ExternalKind, ExternalObservation, Policy, UrlParts};
use std::str::Split;

/// The input contains NUL-separated policy, URL literal, nonce, origin, raw URL and resolved URL.
/// Each present URL has a marker and five fields: scheme, host, port, path and authority flags.
///
/// # Safety
///
/// The caller must supply a readable buffer of `length` bytes for the duration of the call.
#[no_mangle]
pub unsafe extern "C" fn csp_bridge_external(data: *const u8, length: usize, flags: u32) -> i32 {
    if data.is_null() || length == 0 || length > MAX_POLICY_BYTES || flags > 255 {
        return -1;
    }
    std::panic::catch_unwind(|| {
        // The JNI shim owns the immutable buffer for this call.
        let input = unsafe { std::slice::from_raw_parts(data, length) };
        let Ok(input) = std::str::from_utf8(input) else {
            return -1;
        };
        evaluate_packet(input, flags).unwrap_or(-1)
    })
    .unwrap_or(-3)
}

fn evaluate_packet(input: &str, flags: u32) -> Option<i32> {
    let kind = match flags & 7 {
        0 => ExternalKind::Script,
        1 => ExternalKind::Style,
        2 => ExternalKind::Image,
        3 => ExternalKind::Frame,
        4 => ExternalKind::Connect,
        _ => return None,
    };
    let mut fields = input.split('\0');
    let policy = fields.next()?;
    let literal = fields.next()?;
    let nonce = nonempty(fields.next()?);
    let origin = parse_url(&mut fields)?;
    let raw = parse_url(&mut fields)?;
    let resolved = parse_url(&mut fields)?;
    if fields.next().is_some() {
        return None;
    }
    let Ok(policy) = Policy::parse(policy) else {
        return Some(-2);
    };
    let observation = ExternalObservation {
        kind,
        literal,
        raw,
        resolved,
        nonce,
        has_nonce: flags & 8 != 0,
        has_integrity: flags & 16 != 0,
        base_may_differ: flags & 32 != 0,
        dynamic: flags & 64 != 0,
        parser_inserted_classic: flags & 128 != 0,
    };
    Some(encode_decision(evaluate_external(
        &policy,
        origin.as_ref(),
        &observation,
    )))
}

fn parse_url<'packet>(fields: &mut Split<'packet, char>) -> Option<Option<UrlParts<'packet>>> {
    match fields.next()? {
        "-" => return Some(None),
        "+" => {}
        _ => return None,
    }
    let scheme = nonempty(fields.next()?);
    let host = nonempty(fields.next()?);
    let port = fields.next()?;
    let port = if port.is_empty() {
        None
    } else {
        Some(port.parse().ok()?)
    };
    let path = fields.next()?;
    let flags = fields.next()?.parse::<u8>().ok()?;
    if flags > 3 {
        return None;
    }
    Some(Some(UrlParts {
        scheme,
        host,
        port,
        path,
        has_authority: flags & 1 != 0,
        has_user_info: flags & 2 != 0,
    }))
}

fn nonempty(value: &str) -> Option<&str> {
    (!value.is_empty()).then_some(value)
}

#[cfg(test)]
mod tests {
    use super::evaluate_packet;

    #[test]
    fn validates_external_packets_and_evaluates_static_observations() {
        let valid = [
            "img-src https:",
            "https://example.test/logo",
            "",
            "-",
            "+",
            "https",
            "example.test",
            "",
            "/logo",
            "1",
            "-",
        ]
        .join("\0");
        assert_eq!(evaluate_packet(&valid, 2), Some(0x08001a));
        assert_eq!(evaluate_packet(&valid, 5), None);
        assert_eq!(evaluate_packet(&valid[..valid.len() - 2], 2), None);
        assert_eq!(evaluate_packet(&format!("{valid}\0"), 2), None);
    }
}
