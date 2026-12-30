use csp_core::{evaluate_string_compilation, Policy, Verdict};
use std::sync::OnceLock;

static POLICY: OnceLock<Policy<'static>> = OnceLock::new();

#[no_mangle]
pub extern "C" fn csp_bridge_probe(dynamic: u32) -> u32 {
    let policy = POLICY.get_or_init(|| Policy::parse("default-src 'self'").unwrap());
    match evaluate_string_compilation(policy, dynamic != 0).verdict {
        Verdict::Allowed => 0,
        Verdict::Blocked => 1,
        Verdict::Unknown => 2,
    }
}

const MAX_POLICY_BYTES: usize = 64 * 1024;

/// # Safety
///
/// The caller must supply a readable buffer of `length` bytes that remains valid for this call.
/// This is a fixed probe protocol used only by the JNI experiment.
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
