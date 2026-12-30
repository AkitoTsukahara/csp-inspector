//! CSP Inspector policy logic without IDE APIs or I/O.

#![forbid(unsafe_code)]

mod inline;
mod policy;
mod review;
mod source;
mod string_compilation;

pub use inline::{evaluate_inline, InlineKind, InlineObservation};
pub use policy::{Directive, DirectiveLocation, Policy, PolicyParseError};
pub use review::{inspect_policy, PolicyFinding, PolicyFindingKind, PolicyRule};
pub use source::HashAlgorithm;
pub use string_compilation::{evaluate_string_compilation, Decision, Reason, Verdict};
