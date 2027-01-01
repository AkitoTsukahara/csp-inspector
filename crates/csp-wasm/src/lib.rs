//! Private, synchronous Node/Wasm transport. Decisions and ranges come from core.
#![deny(unsafe_op_in_unsafe_fn)]

use csp_core::{
    evaluate_external, evaluate_inline, evaluate_string_compilation, inspect_policy, Decision,
    ExternalKind, ExternalObservation, HashAlgorithm, InlineKind, InlineObservation, Policy,
    PolicyFindingKind, UrlParts,
};
use std::cell::RefCell;
use std::fmt::Write;

const LIMIT: usize = 1024 * 1024;
thread_local! {
    static BUFFER: RefCell<Vec<u8>> = const { RefCell::new(Vec::new()) };
}

// The JS module owns a private instance. No imports, callbacks or overlapping requests.
// Read the memory view again after each call because the allocator can grow Wasm memory.
#[unsafe(no_mangle)]
pub extern "C" fn csp_prepare(size: usize) -> *mut u8 {
    if size > LIMIT {
        return std::ptr::null_mut();
    }
    BUFFER.with_borrow_mut(|data| {
        data.resize(size, 0);
        data.as_mut_ptr()
    })
}

#[unsafe(no_mangle)]
pub extern "C" fn csp_run() -> i32 {
    BUFFER.with_borrow_mut(|data| {
        let output = std::str::from_utf8(data).ok().and_then(request);
        data.fill(0);
        data.clear();
        match output {
            None => -1,
            Some(text) => {
                data.extend_from_slice(text.as_bytes());
                data.len() as i32
            }
        }
    })
}

#[unsafe(no_mangle)]
pub extern "C" fn csp_result() -> *const u8 {
    BUFFER.with_borrow(|data| data.as_ptr())
}

fn decision(value: Decision) -> String {
    format!(
        "{}\t{}\t{}",
        value.verdict.code(),
        value.directive.unwrap_or(""),
        value.reason.code()
    )
}

fn review(policy: &Policy<'_>) -> String {
    let mut output = String::new();
    for finding in inspect_policy(policy) {
        let kind = match finding.kind {
            PolicyFindingKind::Configuration => "CONFIGURATION",
            PolicyFindingKind::Review => "REVIEW",
            PolicyFindingKind::Unknown => "UNKNOWN",
        };
        let _ = write!(
            output,
            "{}\t{}\t{}",
            finding.rule.id(),
            kind,
            finding.directive
        );
        if let Some(range) = finding.range {
            let _ = write!(output, "\t{}\t{}", range.start, range.end);
        }
        output.push('\n');
    }
    output
}

fn optional(value: &str) -> Option<&str> {
    (!value.is_empty()).then_some(value)
}

fn url<'a>(fields: &[&'a str]) -> Option<UrlParts<'a>> {
    let [scheme, host, port, path, flags] = fields else {
        return None;
    };
    if flags.is_empty() {
        return None;
    }
    Some(UrlParts {
        scheme: optional(scheme),
        host: optional(host),
        port: optional(port).and_then(|s| s.parse().ok()),
        path,
        has_authority: flags.contains('a'),
        has_user_info: flags.contains('u'),
    })
}

// Strings are UTF-8, separated by NUL (rejected by the JS entry points).
fn request(input: &str) -> Option<String> {
    let (text, rest) = input.split_once('\0')?;
    let policy = Policy::parse(text).ok()?;
    let fields: Vec<_> = rest.split('\0').collect();
    let value = match fields.as_slice() {
        ["review"] => return Some(review(&policy)),
        ["compile", dynamic] => evaluate_string_compilation(&policy, *dynamic == "1"),
        ["inline", kind, nonce, has_nonce, dynamic, present, text, sha256, sha384, sha512] => {
            let kind = match *kind {
                "SCRIPT_ELEMENT" => InlineKind::ScriptElement,
                "SCRIPT_ATTRIBUTE" => InlineKind::ScriptAttribute,
                "STYLE_ELEMENT" => InlineKind::StyleElement,
                "STYLE_ATTRIBUTE" => InlineKind::StyleAttribute,
                "JAVASCRIPT_URL" => InlineKind::JavaScriptUrl,
                _ => return None,
            };
            let observation = InlineObservation {
                kind,
                nonce: optional(nonce),
                has_nonce: *has_nonce == "1",
                dynamic: *dynamic == "1",
                text: (*present == "1").then_some(*text),
            };
            evaluate_inline(&policy, observation, |algorithm, _, digest| {
                let actual = match algorithm {
                    HashAlgorithm::Sha256 => sha256,
                    HashAlgorithm::Sha384 => sha384,
                    HashAlgorithm::Sha512 => sha512,
                };
                optional(actual).map(|hash| hash == digest)
            })
        }
        ["external", kind, literal, nonce, has_nonce, integrity, base, dynamic, parser, urls @ ..]
            if urls.len() == 15 =>
        {
            let kind = match *kind {
                "SCRIPT" => ExternalKind::Script,
                "STYLE" => ExternalKind::Style,
                "IMAGE" => ExternalKind::Image,
                "FRAME" => ExternalKind::Frame,
                "CONNECT" => ExternalKind::Connect,
                _ => return None,
            };
            let observation = ExternalObservation {
                kind,
                literal,
                raw: url(&urls[5..10]),
                resolved: url(&urls[10..]),
                nonce: optional(nonce),
                has_nonce: *has_nonce == "1",
                has_integrity: *integrity == "1",
                base_may_differ: *base == "1",
                dynamic: *dynamic == "1",
                parser_inserted_classic: *parser == "1",
            };
            evaluate_external(&policy, url(&urls[..5]).as_ref(), &observation)
        }
        _ => return None,
    };
    Some(decision(value))
}
