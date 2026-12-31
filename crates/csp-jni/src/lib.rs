//! Native bridge for JVM adapters. Policy evaluation remains in csp-core.

#![deny(unsafe_op_in_unsafe_fn)]

mod external;
mod review;

pub use external::csp_bridge_external;
pub use review::csp_bridge_review;

use csp_core::{
    evaluate_inline, evaluate_string_compilation, Decision, InlineKind, InlineObservation, Policy,
    Reason, Verdict,
};
#[cfg(feature = "probe")]
use std::sync::OnceLock;

#[cfg(feature = "probe")]
static POLICY: OnceLock<Policy<'static>> = OnceLock::new();

#[cfg(feature = "probe")]
pub fn probe(dynamic: u32) -> u32 {
    let policy = POLICY.get_or_init(|| Policy::parse("default-src 'self'").unwrap());
    match evaluate_string_compilation(policy, dynamic != 0).verdict {
        Verdict::Allowed => 0,
        Verdict::Blocked => 1,
        Verdict::Unknown => 2,
    }
}

#[cfg(feature = "probe")]
#[no_mangle]
pub extern "C" fn csp_bridge_probe(dynamic: u32) -> u32 {
    probe(dynamic)
}

const MAX_POLICY_BYTES: usize = 64 * 1024;

/// # Safety
///
/// The caller must supply a readable buffer of `length` bytes that remains valid for this call.
/// The ABI returns the effective directive, verdict, and reason as three bytes in an integer.
/// Negative values are fixed errors: invalid input (-1), invalid policy (-2), bridge failure (-3).
#[no_mangle]
pub unsafe extern "C" fn csp_bridge_evaluate(data: *const u8, length: usize, dynamic: u32) -> i32 {
    if data.is_null() || length == 0 || length > MAX_POLICY_BYTES || dynamic > 1 {
        return -1;
    }
    std::panic::catch_unwind(|| {
        // The JNI shim owns the buffer and passes its checked length.
        let input = unsafe { std::slice::from_raw_parts(data, length) };
        let Ok(text) = std::str::from_utf8(input) else {
            return -1;
        };
        let Ok(policy) = Policy::parse(text) else {
            return -2;
        };
        let decision = evaluate_string_compilation(&policy, dynamic != 0);
        encode_decision(decision)
    })
    .unwrap_or(-3)
}

/// Evaluates the inline observations currently supplied by the IDE. A NUL separates the
/// UTF-8 policy and optional literal nonce. The low three bits select the inline kind, bit 3
/// indicates a nonce attribute, and bit 4 indicates dynamic markup.
///
/// # Safety
///
/// The caller must supply a readable buffer of `length` bytes for the duration of the call.
#[no_mangle]
pub unsafe extern "C" fn csp_bridge_inline(data: *const u8, length: usize, flags: u32) -> i32 {
    if data.is_null() || length == 0 || length > MAX_POLICY_BYTES || flags > 31 {
        return -1;
    }
    let kind = match flags & 7 {
        0 => InlineKind::ScriptElement,
        1 => InlineKind::ScriptAttribute,
        2 => InlineKind::StyleElement,
        3 => InlineKind::StyleAttribute,
        4 => InlineKind::JavaScriptUrl,
        _ => return -1,
    };
    std::panic::catch_unwind(|| {
        // The JNI shim owns the buffer and passes its checked length.
        let input = unsafe { std::slice::from_raw_parts(data, length) };
        let Ok(input) = std::str::from_utf8(input) else {
            return -1;
        };
        let Some((policy_text, nonce)) = input.split_once('\0') else {
            return -1;
        };
        if nonce.contains('\0') {
            return -1;
        }
        let Ok(policy) = Policy::parse(policy_text) else {
            return -2;
        };
        let observation = InlineObservation {
            kind,
            text: None,
            nonce: (!nonce.is_empty()).then_some(nonce),
            has_nonce: flags & 8 != 0,
            dynamic: flags & 16 != 0,
        };
        encode_decision(evaluate_inline(&policy, observation, |_, _, _| None))
    })
    .unwrap_or(-3)
}

fn encode_decision(decision: Decision) -> i32 {
    let directive = match decision.directive {
        None => 0,
        Some("script-src") => 1,
        Some("default-src") => 2,
        Some("script-src-elem") => 3,
        Some("script-src-attr") => 4,
        Some("style-src") => 5,
        Some("style-src-elem") => 6,
        Some("style-src-attr") => 7,
        Some("img-src") => 8,
        Some("frame-src") => 9,
        Some("child-src") => 10,
        Some("connect-src") => 11,
        _ => return -3,
    };
    let result = match decision.verdict {
        Verdict::Allowed => 0,
        Verdict::Blocked => 1,
        Verdict::Unknown => 2,
    };
    let reason = match decision.reason {
        Reason::NoDirective => 0,
        Reason::StringEvaluationAllowed => 1,
        Reason::StringEvaluationBlocked => 2,
        Reason::StringEvaluation => 3,
        Reason::TrustedTypes => 4,
        Reason::InlineNonce => 5,
        Reason::InlineHash => 6,
        Reason::UnsafeInline => 7,
        Reason::Nonce => 8,
        Reason::Hash => 9,
        Reason::RenderedMarkup => 10,
        Reason::StrictDynamic => 11,
        Reason::NoInlineSource => 12,
        Reason::InlineBlocked => 13,
        Reason::ScriptNonce => 14,
        Reason::ParserInsertedScriptBlocked => 15,
        Reason::MissingOrigin => 16,
        Reason::DocumentBase => 17,
        Reason::DynamicUrl => 18,
        Reason::Integrity => 19,
        Reason::BrowserUrl => 20,
        Reason::FetchUrl => 21,
        Reason::JavaScriptUrl => 22,
        Reason::ObjectUrl => 23,
        Reason::SourceExpression => 24,
        Reason::UrlBlocked => 25,
        Reason::UrlAllowed => 26,
        Reason::StyleNonce => 27,
    };
    directive << 16 | result << 8 | reason
}

#[cfg(test)]
mod tests {
    use super::*;

    fn evaluate(policy: &[u8], dynamic: u32) -> i32 {
        // The slice stays live for the entire call.
        unsafe { csp_bridge_evaluate(policy.as_ptr(), policy.len(), dynamic) }
    }

    #[test]
    fn encodes_directive_verdict_and_reason() {
        assert_eq!(evaluate(b"script-src 'none'", 0), 0x010102);
        assert_eq!(evaluate(b"default-src 'none'", 1), 0x020203);
        assert_eq!(evaluate(b"img-src 'self'", 0), 0);
    }

    #[test]
    fn input_errors_have_fixed_codes() {
        assert_eq!(evaluate(&[0xff], 0), -1);
        assert_eq!(evaluate(b"script-src *", 2), -1);
        assert_eq!(evaluate(b"", 0), -1);
        assert_eq!(evaluate(&vec![b' '; MAX_POLICY_BYTES + 1], 0), -1);
        assert_eq!(evaluate(b"script-src *, default-src *", 0), -2);
    }

    #[test]
    fn evaluates_inline_and_bounds_the_request() {
        let inline = |input: &[u8], flags| {
            // The unit test retains the slice across the call.
            unsafe { csp_bridge_inline(input.as_ptr(), input.len(), flags) }
        };
        assert_eq!(inline(b"script-src-attr 'none'\0", 1), 0x04010d);
        assert_eq!(
            inline(b"script-src 'nonce-YWJjZA=='\0YWJjZA==", 8),
            0x010005
        );
        assert_eq!(inline(b"style-src 'sha256-YWJjZA=='\0", 2), 0x050209);
        assert_eq!(inline(b"style-src *", 2), -1);
        assert_eq!(inline(b"style-src *\0\0", 2), -1);
        assert_eq!(inline(b"style-src *\0", 7), -1);
    }
}
