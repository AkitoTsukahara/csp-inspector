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
