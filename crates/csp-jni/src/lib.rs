//! Native bridge for JVM adapters. Policy evaluation remains in csp-core.

#![deny(unsafe_op_in_unsafe_fn)]

use csp_core::{evaluate_string_compilation, Policy, Verdict};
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
        let directive = match decision.directive {
            None => 0,
            Some("script-src") => 1,
            Some("default-src") => 2,
            _ => return -3,
        };
        let result = match decision.verdict {
            Verdict::Allowed => 0,
            Verdict::Blocked => 1,
            Verdict::Unknown => 2,
        };
        use csp_core::Reason;
        let reason = match decision.reason {
            Reason::NoDirective => 0,
            Reason::StringEvaluationAllowed => 1,
            Reason::StringEvaluationBlocked => 2,
            Reason::StringEvaluation => 3,
            Reason::TrustedTypes => 4,
            _ => return -3,
        };
        directive << 16 | result << 8 | reason
    })
    .unwrap_or(-3)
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
}
