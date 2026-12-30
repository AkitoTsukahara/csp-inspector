use crate::MAX_POLICY_BYTES;
use csp_core::{inspect_policy, Policy, PolicyFindingKind};
use std::fmt::Write;

const MAX_RESPONSE_BYTES: usize = 1024 * 1024;

/// Produces fixed rule IDs, finding kinds, known directive names and half-open UTF-16 ranges.
/// A zero output capacity queries the required length. A negative result is a fixed error code.
///
/// # Safety
///
/// The input must remain readable for the call. When the output capacity is nonzero, the output
/// must be a separate writable buffer of that size.
#[no_mangle]
pub unsafe extern "C" fn csp_bridge_review(
    data: *const u8,
    length: usize,
    output: *mut u8,
    output_capacity: usize,
) -> i32 {
    if data.is_null()
        || length == 0
        || length > MAX_POLICY_BYTES
        || (output.is_null() && output_capacity != 0)
    {
        return -1;
    }
    std::panic::catch_unwind(|| {
        // The shim owns the separate request and output buffers.
        let input = unsafe { std::slice::from_raw_parts(data, length) };
        let Ok(text) = std::str::from_utf8(input) else {
            return -1;
        };
        let Ok(policy) = Policy::parse(text) else {
            return -2;
        };
        let Some(response) = encode_review(&policy) else {
            return -3;
        };
        if output_capacity == 0 {
            return response.len() as i32;
        }
        if output_capacity < response.len() {
            return -3;
        }
        // The response is a distinct Rust allocation and the capacity was checked above.
        unsafe { std::ptr::copy_nonoverlapping(response.as_ptr(), output, response.len()) };
        response.len() as i32
    })
    .unwrap_or(-3)
}

fn encode_review(policy: &Policy<'_>) -> Option<String> {
    let mut output = String::new();
    for finding in inspect_policy(policy) {
        let kind = match finding.kind {
            PolicyFindingKind::Configuration => "CONFIGURATION",
            PolicyFindingKind::Review => "REVIEW",
            PolicyFindingKind::Unknown => "UNKNOWN",
        };
        let (start, end) = finding
            .range
            .map_or((-1, -1), |range| (range.start as i32, range.end as i32));
        writeln!(
            output,
            "{}\t{}\t{}\t{}\t{}",
            finding.rule.id(),
            kind,
            finding.directive,
            start,
            end
        )
        .ok()?;
        if output.len() > MAX_RESPONSE_BYTES {
            return None;
        }
    }
    Some(output)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn review_uses_utf16_ranges_and_fixed_codes() {
        let text = "default-src 😀;script-src 'unsafe-eval';script-src *";
        let size = unsafe { csp_bridge_review(text.as_ptr(), text.len(), std::ptr::null_mut(), 0) };
        assert!(size > 0);
        let mut buffer = vec![0; size as usize];
        let length = unsafe {
            csp_bridge_review(text.as_ptr(), text.len(), buffer.as_mut_ptr(), buffer.len())
        };
        assert_eq!(length, size);
        let result = String::from_utf8(buffer).unwrap();
        assert!(result.contains("CSPP003\tREVIEW\tscript-src\t15\t25\n"));
        assert!(result.contains("CSPP005\tREVIEW\tbase-uri\t-1\t-1\n"));
        assert!(!result.contains("unsafe-eval"));
    }

    #[test]
    fn a_short_response_buffer_is_left_intact() {
        let text = "script-src 'none'";
        let mut buffer = [0x55];
        let length = unsafe {
            csp_bridge_review(text.as_ptr(), text.len(), buffer.as_mut_ptr(), buffer.len())
        };
        assert_eq!(length, -3);
        assert_eq!(buffer, [0x55]);
    }
}
